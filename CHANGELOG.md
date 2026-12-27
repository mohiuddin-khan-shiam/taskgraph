# Changelog

All notable changes to `taskgraph` will be documented in this file.

## [0.1.0] - 2026-12-27

### Added
- Zero-dependency Kotlin 2.0 DAG analyzer and task-runner CLI (`dev.taskgraph`).
- Strict JSON parser and compact `.tg` declarative text spec parser.
- Validation for blank fields, duplicate IDs, missing dependencies, self-cycles, and 3-color DFS cycle detection with exact cycle paths (`TG001`–`TG005`).
- Kahn topological wave scheduler, critical path DP analyzer, and parallel speedup calculation.
- Dry-run-by-default `TaskExecutor` with opt-in `--execute` and per-task timeout handling.
- Graphviz DOT, Mermaid `flowchart LR`, JSON, Markdown, and text exporters with escaping.
- JUnit 5 test suite and GitHub Actions CI/maintenance workflows.

### Verification Note
- Local execution was skipped because JDK/Gradle were unavailable on the authoring host (`NOT EXECUTED LOCALLY — CI-pending`).
