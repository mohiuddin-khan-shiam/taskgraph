package dev.taskgraph

import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Validates DAG integrity, detects cycles via 3-color DFS with exact cycle paths,
 * groups Kahn topological order into parallel execution waves, and computes the critical path.
 */
object GraphAnalyzer {

    private const val COLOR_WHITE = 0
    private const val COLOR_GRAY = 1
    private const val COLOR_BLACK = 2

    fun analyze(graph: TaskGraph): AnalysisResult {
        val errors = mutableListOf<ValidationError>()
        val tasksById = LinkedHashMap<String, TaskSpec>()

        for (task in graph.tasks) {
            if (task.id.isBlank()) {
                errors.add(ValidationError("TG001", "Task id must not be blank."))
                continue
            }
            if (task.cmd.isBlank()) {
                errors.add(ValidationError("TG001", "Task '${task.id}' command must not be blank."))
            }
            if (tasksById.containsKey(task.id)) {
                errors.add(ValidationError("TG002", "Duplicate task id '${task.id}'."))
            } else {
                tasksById[task.id] = task
            }
        }

        // Build execution adjacency list: dep -> dependent task (dep must complete before task).
        val outgoing = LinkedHashMap<String, MutableList<String>>()
        val uniqueDeps = LinkedHashMap<String, List<String>>()
        var edgeCount = 0

        for (id in tasksById.keys) {
            outgoing[id] = mutableListOf()
        }

        for ((id, task) in tasksById) {
            val seenDeps = LinkedHashSet<String>()
            for (dep in task.deps) {
                if (dep == id) {
                    errors.add(
                        ValidationError(
                            code = "TG004",
                            message = "Self-dependency cycle detected: $id -> $id",
                            path = listOf(id, id)
                        )
                    )
                    continue
                }
                if (!tasksById.containsKey(dep)) {
                    errors.add(
                        ValidationError(
                            code = "TG003",
                            message = "Task '$id' references missing dependency '$dep'."
                        )
                    )
                    continue
                }
                if (seenDeps.add(dep)) {
                    outgoing.getValue(dep).add(id)
                    edgeCount++
                }
            }
            uniqueDeps[id] = seenDeps.sorted()
        }

        for (adj in outgoing.values) {
            adj.sort()
        }

        // 3-color DFS cycle detection (only meaningful when no self-cycle already duplicated the same error).
        val hasSelfCycle = errors.any { it.code == "TG004" }
        val cyclePath = if (hasSelfCycle) null else findCycle(tasksById.keys.sorted(), outgoing)
        if (cyclePath != null) {
            errors.add(
                ValidationError(
                    code = "TG005",
                    message = "Dependency cycle detected: ${cyclePath.joinToString(" -> ")}",
                    path = cyclePath
                )
            )
        }

        if (errors.isNotEmpty()) {
            val totalEst = tasksById.values.sumOf { it.estimatedSeconds }
            return AnalysisResult(
                name = graph.name,
                valid = false,
                errors = errors,
                taskCount = tasksById.size,
                edgeCount = edgeCount,
                topologicalOrder = emptyList(),
                waves = emptyList(),
                criticalPath = emptyList(),
                totalEstimatedSeconds = totalEst,
                criticalPathSeconds = 0.0,
                speedupRatio = 1.0,
                tasksById = tasksById
            )
        }

        // Kahn's topological sort grouped into parallel execution waves.
        val inDegree = LinkedHashMap<String, Int>()
        for (id in tasksById.keys) {
            inDegree[id] = uniqueDeps.getValue(id).size
        }

        val waves = mutableListOf<ExecutionWave>()
        val topoOrder = mutableListOf<String>()
        var frontier = inDegree.filterValues { it == 0 }.keys.sorted()
        var waveIndex = 0

        while (frontier.isNotEmpty()) {
            val maxSeconds = frontier.maxOfOrNull { tasksById.getValue(it).estimatedSeconds } ?: 0.0
            waves.add(
                ExecutionWave(
                    index = waveIndex++,
                    taskIds = frontier,
                    maxEstimatedSeconds = maxSeconds
                )
            )
            topoOrder.addAll(frontier)

            val nextCandidates = mutableListOf<String>()
            for (u in frontier) {
                for (v in outgoing.getValue(u)) {
                    val remaining = inDegree.getValue(v) - 1
                    inDegree[v] = remaining
                    if (remaining == 0) {
                        nextCandidates.add(v)
                    }
                }
            }
            frontier = nextCandidates.sorted()
        }

        // Safety assertion: if graph had no errors above, all nodes should be scheduled.
        if (topoOrder.size != tasksById.size) {
            errors.add(
                ValidationError(
                    code = "TG005",
                    message = "Dependency cycle prevented full topological ordering."
                )
            )
            return AnalysisResult(
                name = graph.name,
                valid = false,
                errors = errors,
                taskCount = tasksById.size,
                edgeCount = edgeCount,
                topologicalOrder = topoOrder,
                waves = waves,
                criticalPath = emptyList(),
                totalEstimatedSeconds = tasksById.values.sumOf { it.estimatedSeconds },
                criticalPathSeconds = 0.0,
                speedupRatio = 1.0,
                tasksById = tasksById
            )
        }

        // Critical path (longest weighted path) using DP over topological order.
        val earliestFinish = LinkedHashMap<String, Double>()
        val predecessor = LinkedHashMap<String, String?>()

        for (u in topoOrder) {
            val task = tasksById.getValue(u)
            var bestDep: String? = null
            var bestDepFinish = 0.0
            for (dep in uniqueDeps.getValue(u)) {
                val depFinish = earliestFinish.getValue(dep)
                if (bestDep == null || depFinish > bestDepFinish || (depFinish == bestDepFinish && dep < bestDep)) {
                    bestDep = dep
                    bestDepFinish = depFinish
                }
            }
            earliestFinish[u] = bestDepFinish + task.estimatedSeconds
            predecessor[u] = bestDep
        }

        val totalEstimated = tasksById.values.sumOf { it.estimatedSeconds }
        var terminal: String? = null
        var criticalSeconds = 0.0
        for (u in topoOrder) {
            val finish = earliestFinish.getValue(u)
            if (terminal == null || finish > criticalSeconds || (finish == criticalSeconds && u < terminal)) {
                terminal = u
                criticalSeconds = finish
            }
        }

        val criticalPath = mutableListOf<String>()
        var cursor = terminal
        while (cursor != null) {
            criticalPath.add(cursor)
            cursor = predecessor[cursor]
        }
        criticalPath.reverse()

        val speedupRatio = if (criticalSeconds > 0.0) totalEstimated / criticalSeconds else 1.0

        return AnalysisResult(
            name = graph.name,
            valid = true,
            errors = emptyList(),
            taskCount = tasksById.size,
            edgeCount = edgeCount,
            topologicalOrder = topoOrder,
            waves = waves,
            criticalPath = criticalPath,
            totalEstimatedSeconds = totalEstimated,
            criticalPathSeconds = criticalSeconds,
            speedupRatio = speedupRatio,
            tasksById = tasksById
        )
    }

    /**
     * Three-color DFS traversal returning the exact cycle path (e.g. [a, b, c, a]) or null if acyclic.
     */
    internal fun findCycle(sortedNodes: List<String>, outgoing: Map<String, List<String>>): List<String>? {
        val color = HashMap<String, Int>(sortedNodes.size)
        for (node in sortedNodes) {
            color[node] = COLOR_WHITE
        }
        val stack = ArrayList<String>()

        fun dfs(u: String): List<String>? {
            color[u] = COLOR_GRAY
            stack.add(u)
            for (v in outgoing[u].orEmpty()) {
                when (color[v]) {
                    COLOR_GRAY -> {
                        val startIdx = stack.indexOf(v)
                        val cycle = stack.subList(startIdx, stack.size).toMutableList()
                        cycle.add(v)
                        return cycle
                    }
                    COLOR_WHITE -> {
                        val found = dfs(v)
                        if (found != null) return found
                    }
                }
            }
            stack.removeAt(stack.size - 1)
            color[u] = COLOR_BLACK
            return null
        }

        for (node in sortedNodes) {
            if (color[node] == COLOR_WHITE) {
                val found = dfs(node)
                if (found != null) return found
            }
        }
        return null
    }
}

/**
 * Executes a validated task graph in topological order.
 * Defaults to dry-run mode; live subprocess execution requires explicit opt-in (`dryRun = false`).
 */
object TaskExecutor {

    fun run(
        analysis: AnalysisResult,
        dryRun: Boolean = true,
        timeoutSeconds: Long = 60L
    ): ExecutionReport {
        require(analysis.valid) { "Cannot execute an invalid task graph." }
        val outcomes = mutableListOf<RunOutcome>()
        val failedIds = HashSet<String>()

        for (taskId in analysis.topologicalOrder) {
            val task = analysis.tasksById.getValue(taskId)
            val blockedBy = task.deps.firstOrNull { it in failedIds }
            if (blockedBy != null) {
                failedIds.add(taskId)
                outcomes.add(
                    RunOutcome(
                        taskId = taskId,
                        cmd = task.cmd,
                        dryRun = dryRun,
                        exitCode = -1,
                        durationMs = 0L,
                        skipped = true,
                        stdout = "",
                        stderr = "Skipped due to failed upstream dependency '$blockedBy'."
                    )
                )
                continue
            }

            if (dryRun) {
                outcomes.add(
                    RunOutcome(
                        taskId = taskId,
                        cmd = task.cmd,
                        dryRun = true,
                        exitCode = 0,
                        durationMs = 0L,
                        skipped = false,
                        stdout = "[dry-run] would execute: ${task.cmd}",
                        stderr = ""
                    )
                )
                continue
            }

            val outcome = executeCommand(task, timeoutSeconds)
            if (outcome.exitCode != 0) {
                failedIds.add(taskId)
            }
            outcomes.add(outcome)
        }

        return ExecutionReport(
            graphName = analysis.name,
            dryRun = dryRun,
            succeeded = failedIds.isEmpty(),
            outcomes = outcomes
        )
    }

    private fun executeCommand(task: TaskSpec, timeoutSeconds: Long): RunOutcome {
        val isWindows = System.getProperty("os.name").lowercase(Locale.ROOT).contains("win")
        val shellCmd = if (isWindows) {
            listOf("cmd.exe", "/c", task.cmd)
        } else {
            listOf("sh", "-c", task.cmd)
        }

        val startNanos = System.nanoTime()
        return try {
            val process = ProcessBuilder(shellCmd)
                .redirectErrorStream(false)
                .start()

            val stdoutBuilder = StringBuilder()
            val stderrBuilder = StringBuilder()
            val stdoutThread = Thread {
                stdoutBuilder.append(process.inputStream.bufferedReader().readText())
            }
            val stderrThread = Thread {
                stderrBuilder.append(process.errorStream.bufferedReader().readText())
            }
            stdoutThread.start()
            stderrThread.start()

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                stdoutThread.join(1000)
                stderrThread.join(1000)
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
                return RunOutcome(
                    taskId = task.id,
                    cmd = task.cmd,
                    dryRun = false,
                    exitCode = 124,
                    durationMs = elapsedMs,
                    skipped = false,
                    stdout = stdoutBuilder.toString(),
                    stderr = "Timed out after ${timeoutSeconds}s.\n${stderrBuilder}".trim()
                )
            }

            stdoutThread.join()
            stderrThread.join()
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            RunOutcome(
                taskId = task.id,
                cmd = task.cmd,
                dryRun = false,
                exitCode = process.exitValue(),
                durationMs = elapsedMs,
                skipped = false,
                stdout = stdoutBuilder.toString(),
                stderr = stderrBuilder.toString()
            )
        } catch (ex: Exception) {
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos)
            RunOutcome(
                taskId = task.id,
                cmd = task.cmd,
                dryRun = false,
                exitCode = 127,
                durationMs = elapsedMs,
                skipped = false,
                stdout = "",
                stderr = ex.message ?: ex.javaClass.simpleName
            )
        }
    }
}
