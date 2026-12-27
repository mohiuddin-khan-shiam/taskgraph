package dev.taskgraph

import java.io.IOException
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * Command-line interface for taskgraph.
 *
 * Exit codes:
 * - 0: valid graph / successful run
 * - 1: graph validation error (cycle, missing dep, duplicate id) or task failure
 * - 2: CLI usage, parsing, or I/O error
 */
object Cli {

    fun execute(args: Array<String>, out: PrintStream, err: PrintStream): Int {
        if (args.isEmpty()) {
            out.print(usageText())
            return 0
        }

        val command = args[0]
        if (command == "--help" || command == "-h" || command == "help") {
            out.print(usageText())
            return 0
        }
        if (command == "--version" || command == "-v" || command == "version") {
            out.println("${Exporter.TOOL_NAME} ${Exporter.TOOL_VERSION}")
            return 0
        }

        var format = "text"
        var outPath: Path? = null
        var executeLive = false
        var timeoutSeconds = 60L
        var inputPath: Path? = null

        var i = 1
        while (i < args.size) {
            when (val arg = args[i]) {
                "--format", "-f" -> {
                    if (i + 1 >= args.size) {
                        err.println("error: missing value for $arg")
                        return 2
                    }
                    format = args[++i]
                }
                "--out", "-o" -> {
                    if (i + 1 >= args.size) {
                        err.println("error: missing value for $arg")
                        return 2
                    }
                    outPath = Path.of(args[++i])
                }
                "--timeout-sec" -> {
                    if (i + 1 >= args.size) {
                        err.println("error: missing value for $arg")
                        return 2
                    }
                    val parsed = args[++i].toLongOrNull()
                    if (parsed == null || parsed <= 0L) {
                        err.println("error: --timeout-sec must be a positive integer")
                        return 2
                    }
                    timeoutSeconds = parsed
                }
                "--execute" -> executeLive = true
                "--dry-run" -> executeLive = false
                "--help", "-h" -> {
                    out.print(usageText())
                    return 0
                }
                else -> {
                    if (arg.startsWith("-")) {
                        err.println("error: unknown option '$arg'")
                        return 2
                    }
                    if (inputPath != null) {
                        err.println("error: unexpected extra argument '$arg'")
                        return 2
                    }
                    inputPath = Path.of(arg)
                }
            }
            i++
        }

        val resolvedInput = inputPath
        if (resolvedInput == null) {
            err.println("error: missing path to task graph specification file.")
            return 2
        }

        return try {
            val graph = Parser.parseFile(resolvedInput)
            val analysis = GraphAnalyzer.analyze(graph)

            when (command) {
                "validate", "analyze", "plan", "export" -> {
                    val rendered = Exporter.format(analysis, format)
                    emit(rendered, outPath, out)
                    if (analysis.valid) 0 else 1
                }
                "run" -> {
                    if (!analysis.valid) {
                        emit(Exporter.format(analysis, format), outPath, out)
                        return 1
                    }
                    val report = TaskExecutor.run(
                        analysis = analysis,
                        dryRun = !executeLive,
                        timeoutSeconds = timeoutSeconds
                    )
                    val rendered = Exporter.formatExecution(report, format)
                    emit(rendered, outPath, out)
                    if (report.succeeded) 0 else 1
                }
                else -> {
                    err.println("error: unknown command '$command'. Run with --help for usage.")
                    2
                }
            }
        } catch (ex: IllegalArgumentException) {
            err.println("error: ${ex.message}")
            2
        } catch (ex: IOException) {
            err.println("error: ${ex.message}")
            2
        }
    }

    private fun emit(content: String, outPath: Path?, out: PrintStream) {
        if (outPath != null) {
            outPath.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            Files.writeString(outPath, content, StandardCharsets.UTF_8)
        } else {
            out.print(content)
        }
    }

    fun usageText(): String {
        return """
            ${Exporter.TOOL_NAME} ${Exporter.TOOL_VERSION} — DAG task-runner & build-graph analyzer

            Usage:
              taskgraph <command> <graph-file> [options]

            Commands:
              validate   Validate references, duplicates, and cycles (prints exact cycle path)
              analyze    Analyze DAG waves, critical path, and parallel speedup ratio
              plan       Display topological execution waves
              export     Export graph as DOT, Mermaid, JSON, or Markdown
              run        Dry-run plan by default; pass --execute for live subprocess runs

            Options:
              --format, -f <fmt>     text | json | markdown | dot | mermaid (default: text)
              --out, -o <file>       Write output to file
              --execute              Opt in to executing task shell commands
              --dry-run              Simulate execution without running commands (default)
              --timeout-sec <n>      Per-task timeout for --execute (default: 60)
              --version, -v          Print version
              --help, -h             Show this help text

            Exit codes:
              0  Valid graph / successful run
              1  Graph validation error or failed task execution
              2  CLI usage, parsing, or I/O error
        """.trimIndent() + "\n"
    }
}
