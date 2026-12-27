package dev.taskgraph

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GraphAnalyzerTest {

    private data class CliOutput(val exitCode: Int, val stdout: String, val stderr: String)

    private fun runCli(vararg args: String): CliOutput {
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        val code = Cli.execute(
            args = arrayOf(*args),
            out = PrintStream(outBuf, true, StandardCharsets.UTF_8),
            err = PrintStream(errBuf, true, StandardCharsets.UTF_8)
        )
        return CliOutput(
            exitCode = code,
            stdout = outBuf.toString(StandardCharsets.UTF_8),
            stderr = errBuf.toString(StandardCharsets.UTF_8)
        )
    }

    @Test
    fun analyzesDiamondDagWavesCriticalPathAndSpeedup() {
        val graph = TaskGraph(
            name = "diamond-ci",
            tasks = listOf(
                TaskSpec(id = "install", cmd = "echo install", estimatedSeconds = 10.0, group = "setup"),
                TaskSpec(id = "lint", cmd = "echo lint", deps = listOf("install"), estimatedSeconds = 5.0, group = "verify"),
                TaskSpec(id = "test", cmd = "echo test", deps = listOf("install"), estimatedSeconds = 25.0, group = "verify"),
                TaskSpec(id = "package", cmd = "echo pkg", deps = listOf("lint", "test"), estimatedSeconds = 5.0, group = "release")
            )
        )

        val result = GraphAnalyzer.analyze(graph)
        assertTrue(result.valid)
        assertEquals(4, result.taskCount)
        assertEquals(4, result.edgeCount)
        assertEquals(3, result.waves.size)
        assertEquals(listOf("install"), result.waves[0].taskIds)
        assertEquals(listOf("lint", "test"), result.waves[1].taskIds)
        assertEquals(25.0, result.waves[1].maxEstimatedSeconds, 1e-6)
        assertEquals(listOf("package"), result.waves[2].taskIds)
        assertEquals(listOf("install", "test", "package"), result.criticalPath)
        assertEquals(45.0, result.totalEstimatedSeconds, 1e-6)
        assertEquals(40.0, result.criticalPathSeconds, 1e-6)
        assertEquals(45.0 / 40.0, result.speedupRatio, 1e-6)
    }

    @Test
    fun detectsCycleAndReportsExactCyclePath() {
        val graph = TaskGraph(
            name = "cyclic",
            tasks = listOf(
                TaskSpec(id = "a", cmd = "echo a"),
                TaskSpec(id = "b", cmd = "echo b", deps = listOf("a", "d")),
                TaskSpec(id = "c", cmd = "echo c", deps = listOf("b")),
                TaskSpec(id = "d", cmd = "echo d", deps = listOf("c"))
            )
        )

        val result = GraphAnalyzer.analyze(graph)
        assertFalse(result.valid)
        val cycleError = result.errors.firstOrNull { it.code == "TG005" }
        assertNotNull(cycleError, "Expected TG005 cycle error, got: ${result.errors}")
        assertEquals(cycleError.path.first(), cycleError.path.last())
        assertTrue(cycleError.message.contains("->"))
        assertTrue(cycleError.path.containsAll(listOf("b", "c", "d")))
    }

    @Test
    fun detectsSelfCycleMissingDepAndDuplicateId() {
        val selfCycle = TaskGraph(
            name = "self",
            tasks = listOf(TaskSpec(id = "x", cmd = "echo x", deps = listOf("x")))
        )
        assertTrue(GraphAnalyzer.analyze(selfCycle).errors.any { it.code == "TG004" })

        val missing = TaskGraph(
            name = "missing",
            tasks = listOf(TaskSpec(id = "deploy", cmd = "echo deploy", deps = listOf("nonexistent")))
        )
        val missingRes = GraphAnalyzer.analyze(missing)
        assertFalse(missingRes.valid)
        assertTrue(missingRes.errors.any { it.code == "TG003" && it.message.contains("nonexistent") })

        val dup = TaskGraph(
            name = "dup",
            tasks = listOf(
                TaskSpec(id = "build", cmd = "echo 1"),
                TaskSpec(id = "build", cmd = "echo 2")
            )
        )
        assertTrue(GraphAnalyzer.analyze(dup).errors.any { it.code == "TG002" })
    }

    @Test
    fun handlesZeroDurationGraphWithoutNaN() {
        val graph = TaskGraph(
            name = "zero-time",
            tasks = listOf(
                TaskSpec(id = "a", cmd = "echo a"),
                TaskSpec(id = "b", cmd = "echo b", deps = listOf("a"))
            )
        )
        val result = GraphAnalyzer.analyze(graph)
        assertTrue(result.valid)
        assertEquals(0.0, result.totalEstimatedSeconds, 1e-6)
        assertEquals(0.0, result.criticalPathSeconds, 1e-6)
        assertEquals(1.0, result.speedupRatio, 1e-6)
        assertTrue(result.speedupRatio.isFinite())
    }

    @Test
    fun parsesJsonAndTextSpecsAndRejectsMalformedInput() {
        val json = """
            {
              "name": "sample",
              "tasks": [
                { "id": "compile", "cmd": "kotlinc src", "deps": [], "estimatedSeconds": 12.5, "group": "build", "tags": ["ci"] },
                { "id": "test", "cmd": "junit", "deps": ["compile"], "estimatedSeconds": 7.5, "group": "verify" }
              ]
            }
        """.trimIndent()
        val parsedJson = Parser.parseJson(json)
        assertEquals("sample", parsedJson.name)
        assertEquals(2, parsedJson.tasks.size)
        assertEquals(12.5, parsedJson.tasks[0].estimatedSeconds, 1e-6)

        val text = """
            # Sample declarative pipeline
            name: text-pipe
            compile est=12.5 group=build tags=ci,fast : kotlinc src
            test deps=compile est=7.5 group=verify : junit
        """.trimIndent()
        val parsedText = Parser.parseText(text)
        assertEquals("text-pipe", parsedText.name)
        assertEquals(listOf("compile"), parsedText.tasks[1].deps)
        assertEquals(listOf("ci", "fast"), parsedText.tasks[0].tags)

        assertFailsWith<IllegalArgumentException> {
            Parser.parseJson("{not valid json}")
        }
        assertFailsWith<IllegalArgumentException> {
            Parser.parseJson("""{"name":"bad","tasks":[{"id":"a","cmd":"echo","estimatedSeconds":-1}]}""")
        }
    }

    @Test
    fun exportsEscapedDotMermaidJsonAndMarkdown() {
        val graph = TaskGraph(
            name = "escape \"demo\" & <check>",
            tasks = listOf(
                TaskSpec(id = "build:api-v1", cmd = "echo \"hi\"", estimatedSeconds = 4.0, group = "stage \"A\""),
                TaskSpec(id = "test<unit>", cmd = "echo ok", deps = listOf("build:api-v1"), estimatedSeconds = 8.0, group = "stage \"A\"")
            )
        )
        val analysis = GraphAnalyzer.analyze(graph)
        assertTrue(analysis.valid)

        val dot = Exporter.toDot(analysis)
        assertTrue(dot.startsWith("digraph \"escape \\\"demo\\\" & <check>\""))
        assertTrue(dot.contains("subgraph cluster_0"))
        assertTrue(dot.contains("label=\"stage \\\"A\\\"\""))
        assertTrue(dot.contains("penwidth=2.5"))

        val mermaid = Exporter.toMermaid(analysis)
        assertTrue(mermaid.startsWith("flowchart LR"))
        assertTrue(mermaid.contains("n0[\"build:api-v1 (4.00s)\"]"))
        assertTrue(mermaid.contains("test&lt;unit&gt;"))
        assertTrue(mermaid.contains("n0 --> n1"))
        assertTrue(mermaid.contains("classDef critical"))

        val json = Exporter.toJson(analysis)
        val roundTripped = MiniJsonParser.parseObject(json)
        assertEquals(true, roundTripped["valid"])
        assertEquals(2L, roundTripped["taskCount"])

        val md = Exporter.toMarkdown(analysis)
        assertTrue(md.contains("# taskgraph Report:"))
        assertTrue(md.contains("```mermaid"))
        assertTrue(md.contains("Parallel Speedup"))
    }

    @Test
    fun cliHandlesValidInvalidMissingAndDryRunExitCodes(@TempDir tempDir: Path) {
        val validFile = tempDir.resolve("valid.json")
        Files.writeString(
            validFile,
            """
            {
              "name": "cli-test",
              "tasks": [
                { "id": "a", "cmd": "echo a", "estimatedSeconds": 3 },
                { "id": "b", "cmd": "echo b", "deps": ["a"], "estimatedSeconds": 5 }
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8
        )

        val cyclicFile = tempDir.resolve("cyclic.json")
        Files.writeString(
            cyclicFile,
            """
            {
              "name": "cyclic-test",
              "tasks": [
                { "id": "a", "cmd": "echo a", "deps": ["b"] },
                { "id": "b", "cmd": "echo b", "deps": ["a"] }
              ]
            }
            """.trimIndent(),
            StandardCharsets.UTF_8
        )

        assertEquals(0, runCli("--version").exitCode)
        assertEquals(0, runCli("--help").exitCode)

        val analyzeOk = runCli("analyze", validFile.toString(), "--format", "json")
        assertEquals(0, analyzeOk.exitCode, analyzeOk.stderr)
        assertTrue(analyzeOk.stdout.contains("\"valid\": true"))

        val exportPath = tempDir.resolve("graph.mmd")
        val exportOk = runCli("export", validFile.toString(), "--format", "mermaid", "--out", exportPath.toString())
        assertEquals(0, exportOk.exitCode, exportOk.stderr)
        assertTrue(Files.exists(exportPath))
        assertTrue(Files.readString(exportPath, StandardCharsets.UTF_8).startsWith("flowchart LR"))

        val dryRun = runCli("run", validFile.toString(), "--format", "text")
        assertEquals(0, dryRun.exitCode, dryRun.stderr)
        assertTrue(dryRun.stdout.contains("DRY-RUN"))

        val validateBad = runCli("validate", cyclicFile.toString())
        assertEquals(1, validateBad.exitCode)
        assertTrue(validateBad.stdout.contains("TG005"))

        val missing = runCli("validate", tempDir.resolve("missing.json").toString())
        assertEquals(2, missing.exitCode)

        val unknownCmd = runCli("nope", validFile.toString())
        assertEquals(2, unknownCmd.exitCode)
    }
}
