package dev.taskgraph

import java.util.Locale

/**
 * Exports task graph analysis and execution reports as text, Graphviz DOT, Mermaid, JSON, or Markdown.
 */
object Exporter {

    const val TOOL_NAME = "taskgraph"
    const val TOOL_VERSION = "0.1.0"

    fun format(analysis: AnalysisResult, formatName: String): String {
        return when (formatName.trim().lowercase(Locale.ROOT)) {
            "text" -> toText(analysis)
            "dot", "graphviz" -> toDot(analysis)
            "mermaid", "mmd" -> toMermaid(analysis)
            "json" -> toJson(analysis)
            "markdown", "md" -> toMarkdown(analysis)
            else -> throw IllegalArgumentException(
                "Unsupported format '$formatName' (expected text|json|markdown|dot|mermaid)."
            )
        }
    }

    fun toText(analysis: AnalysisResult): String {
        val sb = StringBuilder()
        val status = if (analysis.valid) "VALID" else "INVALID"
        sb.append("$TOOL_NAME analysis: ${analysis.name} [$status]\n")
        sb.append("Tasks         : ${analysis.taskCount}\n")
        sb.append("Dependencies  : ${analysis.edgeCount}\n")

        if (!analysis.valid) {
            sb.append("\nErrors:\n")
            for (err in analysis.errors) {
                sb.append("  [${err.code}] ${err.message}\n")
            }
            return sb.toString()
        }

        sb.append("Total work    : ${fmtNum(analysis.totalEstimatedSeconds)}s\n")
        sb.append("Critical path : ${fmtNum(analysis.criticalPathSeconds)}s (${analysis.criticalPath.joinToString(" -> ")})\n")
        sb.append("Speedup ratio : ${fmtNum(analysis.speedupRatio)}x\n")
        sb.append("\nExecution Waves:\n")
        for (wave in analysis.waves) {
            sb.append("  Wave ${wave.index} (max ${fmtNum(wave.maxEstimatedSeconds)}s): ${wave.taskIds.joinToString(", ")}\n")
        }
        return sb.toString()
    }

    fun toDot(analysis: AnalysisResult): String {
        val criticalNodes = analysis.criticalPath.toSet()
        val criticalEdges = buildCriticalEdges(analysis.criticalPath)
        val sb = StringBuilder()
        sb.append("digraph \"${escapeDot(analysis.name)}\" {\n")
        sb.append("  rankdir=LR;\n")
        sb.append("  node [shape=box, style=\"rounded,filled\", fillcolor=\"#f8fafc\", fontname=\"sans-serif\"];\n")
        sb.append("  edge [color=\"#64748b\"];\n")

        val grouped = LinkedHashMap<String?, MutableList<TaskSpec>>()
        for (task in analysis.tasksById.values.sortedBy { it.id }) {
            grouped.getOrPut(task.group) { mutableListOf() }.add(task)
        }

        var clusterIdx = 0
        for ((group, tasks) in grouped) {
            if (group != null) {
                sb.append("  subgraph cluster_${clusterIdx++} {\n")
                sb.append("    label=\"${escapeDot(group)}\";\n")
                sb.append("    style=dashed;\n")
                for (task in tasks) {
                    appendDotNode(sb, task, task.id in criticalNodes, indent = "    ")
                }
                sb.append("  }\n")
            } else {
                for (task in tasks) {
                    appendDotNode(sb, task, task.id in criticalNodes, indent = "  ")
                }
            }
        }

        for (task in analysis.tasksById.values.sortedBy { it.id }) {
            for (dep in task.deps.distinct().sorted()) {
                if (!analysis.tasksById.containsKey(dep)) continue
                val isCritical = (dep to task.id) in criticalEdges
                val attrs = if (isCritical) " [color=\"#dc2626\", penwidth=2.5]" else ""
                sb.append("  \"${escapeDot(dep)}\" -> \"${escapeDot(task.id)}\"$attrs;\n")
            }
        }

        sb.append("}\n")
        return sb.toString()
    }

    private fun appendDotNode(sb: StringBuilder, task: TaskSpec, isCritical: Boolean, indent: String) {
        val label = "${escapeDot(task.id)}\\n(${fmtNum(task.estimatedSeconds)}s)"
        val styleAttrs = if (isCritical) {
            "fillcolor=\"#fee2e2\", color=\"#dc2626\", penwidth=2.0"
        } else {
            "fillcolor=\"#f8fafc\", color=\"#334155\""
        }
        sb.append("${indent}\"${escapeDot(task.id)}\" [label=\"$label\", $styleAttrs];\n")
    }

    fun toMermaid(analysis: AnalysisResult): String {
        val sortedIds = analysis.tasksById.keys.sorted()
        val nodeKeyById = LinkedHashMap<String, String>()
        for ((idx, id) in sortedIds.withIndex()) {
            nodeKeyById[id] = "n$idx"
        }

        val criticalNodes = analysis.criticalPath.toSet()
        val sb = StringBuilder()
        sb.append("flowchart LR\n")

        val grouped = LinkedHashMap<String?, MutableList<TaskSpec>>()
        for (id in sortedIds) {
            val task = analysis.tasksById.getValue(id)
            grouped.getOrPut(task.group) { mutableListOf() }.add(task)
        }

        var sgIdx = 0
        for ((group, tasks) in grouped) {
            if (group != null) {
                sb.append("  subgraph g${sgIdx++}[\"${escapeMermaid(group)}\"]\n")
                for (task in tasks) {
                    val key = nodeKeyById.getValue(task.id)
                    val label = "${task.id} (${fmtNum(task.estimatedSeconds)}s)"
                    sb.append("    $key[\"${escapeMermaid(label)}\"]\n")
                }
                sb.append("  end\n")
            } else {
                for (task in tasks) {
                    val key = nodeKeyById.getValue(task.id)
                    val label = "${task.id} (${fmtNum(task.estimatedSeconds)}s)"
                    sb.append("  $key[\"${escapeMermaid(label)}\"]\n")
                }
            }
        }

        for (id in sortedIds) {
            val task = analysis.tasksById.getValue(id)
            val toKey = nodeKeyById.getValue(id)
            for (dep in task.deps.distinct().sorted()) {
                val fromKey = nodeKeyById[dep] ?: continue
                sb.append("  $fromKey --> $toKey\n")
            }
        }

        if (criticalNodes.isNotEmpty()) {
            sb.append("  classDef critical fill:#fee2e2,stroke:#dc2626,stroke-width:2px;\n")
            val critKeys = sortedIds.filter { it in criticalNodes }.map { nodeKeyById.getValue(it) }
            if (critKeys.isNotEmpty()) {
                sb.append("  class ${critKeys.joinToString(",")} critical;\n")
            }
        }

        return sb.toString()
    }

    fun toJson(analysis: AnalysisResult): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"tool\": ${quoteJson(TOOL_NAME)},\n")
        sb.append("  \"version\": ${quoteJson(TOOL_VERSION)},\n")
        sb.append("  \"name\": ${quoteJson(analysis.name)},\n")
        sb.append("  \"valid\": ${analysis.valid},\n")
        sb.append("  \"taskCount\": ${analysis.taskCount},\n")
        sb.append("  \"edgeCount\": ${analysis.edgeCount},\n")
        sb.append("  \"totalEstimatedSeconds\": ${fmtNum(analysis.totalEstimatedSeconds)},\n")
        sb.append("  \"criticalPathSeconds\": ${fmtNum(analysis.criticalPathSeconds)},\n")
        sb.append("  \"speedupRatio\": ${fmtNum(analysis.speedupRatio)},\n")
        sb.append("  \"topologicalOrder\": ${jsonStringArray(analysis.topologicalOrder)},\n")
        sb.append("  \"criticalPath\": ${jsonStringArray(analysis.criticalPath)},\n")

        sb.append("  \"waves\": [")
        if (analysis.waves.isNotEmpty()) {
            sb.append('\n')
            analysis.waves.forEachIndexed { i, wave ->
                sb.append("    {\n")
                sb.append("      \"index\": ${wave.index},\n")
                sb.append("      \"maxEstimatedSeconds\": ${fmtNum(wave.maxEstimatedSeconds)},\n")
                sb.append("      \"taskIds\": ${jsonStringArray(wave.taskIds)}\n")
                sb.append("    }")
                if (i + 1 < analysis.waves.size) sb.append(',')
                sb.append('\n')
            }
            sb.append("  ")
        }
        sb.append("],\n")

        sb.append("  \"errors\": [")
        if (analysis.errors.isNotEmpty()) {
            sb.append('\n')
            analysis.errors.forEachIndexed { i, err ->
                sb.append("    {\n")
                sb.append("      \"code\": ${quoteJson(err.code)},\n")
                sb.append("      \"message\": ${quoteJson(err.message)},\n")
                sb.append("      \"path\": ${jsonStringArray(err.path)}\n")
                sb.append("    }")
                if (i + 1 < analysis.errors.size) sb.append(',')
                sb.append('\n')
            }
            sb.append("  ")
        }
        sb.append("]\n")
        sb.append("}\n")
        return sb.toString()
    }

    fun toMarkdown(analysis: AnalysisResult): String {
        val sb = StringBuilder()
        val status = if (analysis.valid) "VALID" else "INVALID"
        sb.append("# taskgraph Report: `${escapeMd(analysis.name)}` ($status)\n\n")
        sb.append("| Metric | Value |\n")
        sb.append("| --- | --- |\n")
        sb.append("| Tasks | ${analysis.taskCount} |\n")
        sb.append("| Dependencies | ${analysis.edgeCount} |\n")
        sb.append("| Total Work | ${fmtNum(analysis.totalEstimatedSeconds)}s |\n")
        sb.append("| Critical Path Time | ${fmtNum(analysis.criticalPathSeconds)}s |\n")
        sb.append("| Parallel Speedup | ${fmtNum(analysis.speedupRatio)}x |\n\n")

        if (!analysis.valid) {
            sb.append("## Validation Errors\n\n")
            for (err in analysis.errors) {
                sb.append("- **`${err.code}`:** ${escapeMd(err.message)}\n")
            }
            return sb.toString()
        }

        sb.append("## Critical Path\n\n")
        sb.append(analysis.criticalPath.joinToString(" -> ") { "`${escapeMd(it)}`" })
        sb.append("\n\n")

        sb.append("## Parallel Execution Waves\n\n")
        sb.append("| Wave | Max Est. (s) | Tasks |\n")
        sb.append("| --- | --- | --- |\n")
        for (wave in analysis.waves) {
            val taskList = wave.taskIds.joinToString(", ") { "`${escapeMd(it)}`" }
            sb.append("| ${wave.index} | ${fmtNum(wave.maxEstimatedSeconds)} | $taskList |\n")
        }

        sb.append("\n## Dependency Graph\n\n")
        sb.append("```mermaid\n")
        sb.append(toMermaid(analysis))
        sb.append("```\n")
        return sb.toString()
    }

    fun formatExecution(report: ExecutionReport, formatName: String): String {
        return when (formatName.trim().lowercase(Locale.ROOT)) {
            "text" -> {
                val sb = StringBuilder()
                val mode = if (report.dryRun) "DRY-RUN" else "EXECUTE"
                val status = if (report.succeeded) "PASS" else "FAIL"
                sb.append("$TOOL_NAME run ($mode): ${report.graphName} [$status]\n")
                for (o in report.outcomes) {
                    val state = when {
                        o.skipped -> "SKIPPED"
                        o.exitCode == 0 -> "OK"
                        else -> "FAIL(${o.exitCode})"
                    }
                    sb.append("  [$state] ${o.taskId} — ${o.cmd}\n")
                }
                sb.toString()
            }
            "json" -> {
                val sb = StringBuilder()
                sb.append("{\n")
                sb.append("  \"graphName\": ${quoteJson(report.graphName)},\n")
                sb.append("  \"dryRun\": ${report.dryRun},\n")
                sb.append("  \"succeeded\": ${report.succeeded},\n")
                sb.append("  \"outcomes\": [")
                if (report.outcomes.isNotEmpty()) {
                    sb.append('\n')
                    report.outcomes.forEachIndexed { i, o ->
                        sb.append("    {\n")
                        sb.append("      \"taskId\": ${quoteJson(o.taskId)},\n")
                        sb.append("      \"cmd\": ${quoteJson(o.cmd)},\n")
                        sb.append("      \"dryRun\": ${o.dryRun},\n")
                        sb.append("      \"exitCode\": ${o.exitCode},\n")
                        sb.append("      \"durationMs\": ${o.durationMs},\n")
                        sb.append("      \"skipped\": ${o.skipped}\n")
                        sb.append("    }")
                        if (i + 1 < report.outcomes.size) sb.append(',')
                        sb.append('\n')
                    }
                    sb.append("  ")
                }
                sb.append("]\n}\n")
                sb.toString()
            }
            "markdown", "md" -> {
                val sb = StringBuilder()
                val mode = if (report.dryRun) "Dry-Run" else "Execute"
                val status = if (report.succeeded) "PASS" else "FAIL"
                sb.append("# taskgraph Execution ($mode — $status): `${escapeMd(report.graphName)}`\n\n")
                sb.append("| Task | Status | Exit Code | Duration (ms) | Command |\n")
                sb.append("| --- | --- | --- | --- | --- |\n")
                for (o in report.outcomes) {
                    val state = if (o.skipped) "SKIPPED" else if (o.exitCode == 0) "OK" else "FAIL"
                    sb.append("| `${escapeMd(o.taskId)}` | $state | ${o.exitCode} | ${o.durationMs} | `${escapeMd(o.cmd)}` |\n")
                }
                sb.toString()
            }
            else -> throw IllegalArgumentException("Unsupported run output format '$formatName' (expected text|json|markdown).")
        }
    }

    internal fun escapeDot(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", "")
            .replace("\n", "\\n")
    }

    internal fun escapeMermaid(value: String): String {
        return value
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("\r", " ")
            .replace("\n", " ")
    }

    private fun escapeMd(value: String): String {
        return value.replace("|", "\\|").replace("\r", " ").replace("\n", " ")
    }

    internal fun quoteJson(value: String): String {
        val sb = StringBuilder(value.length + 2)
        sb.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') {
                    sb.append(String.format(Locale.ROOT, "\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun jsonStringArray(values: List<String>): String {
        return values.joinToString(prefix = "[", postfix = "]", separator = ", ") { quoteJson(it) }
    }

    private fun buildCriticalEdges(criticalPath: List<String>): Set<Pair<String, String>> {
        val edges = HashSet<Pair<String, String>>()
        for (i in 0 until criticalPath.size - 1) {
            edges.add(criticalPath[i] to criticalPath[i + 1])
        }
        return edges
    }

    private fun fmtNum(value: Double): String {
        return String.format(Locale.ROOT, "%.2f", value)
    }
}
