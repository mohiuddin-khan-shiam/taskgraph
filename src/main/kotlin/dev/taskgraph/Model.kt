package dev.taskgraph

/**
 * Declarative specification for a single node in a task dependency graph.
 */
data class TaskSpec(
    val id: String,
    val cmd: String,
    val deps: List<String> = emptyList(),
    val estimatedSeconds: Double = 0.0,
    val group: String? = null,
    val tags: List<String> = emptyList()
)

/**
 * Root task graph definition parsed from JSON or declarative text specs.
 */
data class TaskGraph(
    val name: String,
    val tasks: List<TaskSpec>
)

/**
 * Structured validation issue discovered while checking a task graph.
 */
data class ValidationError(
    val code: String,
    val message: String,
    val path: List<String> = emptyList()
)

/**
 * Group of independent tasks that can execute concurrently in topological order.
 */
data class ExecutionWave(
    val index: Int,
    val taskIds: List<String>,
    val maxEstimatedSeconds: Double
)

/**
 * Complete DAG analysis result, including waves, critical path, and speedup ratio.
 */
data class AnalysisResult(
    val name: String,
    val valid: Boolean,
    val errors: List<ValidationError>,
    val taskCount: Int,
    val edgeCount: Int,
    val topologicalOrder: List<String>,
    val waves: List<ExecutionWave>,
    val criticalPath: List<String>,
    val totalEstimatedSeconds: Double,
    val criticalPathSeconds: Double,
    val speedupRatio: Double,
    val tasksById: Map<String, TaskSpec>
)

/**
 * Outcome for a single task during dry-run or live execution.
 */
data class RunOutcome(
    val taskId: String,
    val cmd: String,
    val dryRun: Boolean,
    val exitCode: Int,
    val durationMs: Long,
    val skipped: Boolean,
    val stdout: String,
    val stderr: String
)

/**
 * Aggregated result from executing (or dry-running) a validated task graph.
 */
data class ExecutionReport(
    val graphName: String,
    val dryRun: Boolean,
    val succeeded: Boolean,
    val outcomes: List<RunOutcome>
)
