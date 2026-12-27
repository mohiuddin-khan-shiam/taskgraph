# taskgraph

DAG task-runner and dependency build-graph analyzer written in idiomatic **Kotlin 2.0** (Gradle Kotlin DSL) with **zero runtime dependencies**.

> **Local verification status:** `NOT EXECUTED LOCALLY (JDK/build tool unavailable — CI-pending)`. Neither JDK (`java`/`javac`) nor Gradle was installed on the authoring Windows machine. All Kotlin source files, imports, nullability/smart-casts, brace balance, and Gradle coordinates were statically audited, and full Gradle `test` + `build` verification is wired in `.github/workflows/ci.yml` on `ubuntu-latest` (Temurin Java 21, Gradle 8.10.2).

## Features

- **Declarative Spec Parsing (JSON & Compact Text):** Supports `id`, `cmd`, `deps`, `estimatedSeconds`, `group`, and `tags` via a zero-dependency recursive-descent JSON parser or line-oriented `.tg` text format.
- **Strict Integrity & Cycle Validation:** Checks blank IDs/commands (`TG001`), duplicate task IDs (`TG002`), missing dependency references (`TG003`), self-dependencies (`TG004`), and multi-node cycles via 3-color DFS printing the **exact cycle path** (`TG005`, e.g. `client-build -> server-build -> schema-gen -> client-build`).
- **Parallel Execution Waves (Kahn Topological Sort):** Deterministically groups independent tasks into wave levels with per-wave duration bottlenecks.
- **Critical Path & Speedup Ratio:** Computes longest weighted path via DP over topological order, total sequential work, critical path time, and parallel speedup ratio (safely handling zero-weight graphs).
- **Safe Dry-Run by Default:** `taskgraph run` simulates execution in topological order without launching subprocesses; live execution requires explicit `--execute` and supports `--timeout-sec`.
- **Rich Graph Exports:**
  - Graphviz **DOT** (`digraph`, `cluster_*` group subgraphs, critical path highlighting, proper quote/backslash escaping)
  - **Mermaid `flowchart LR`** (sanitized node IDs, HTML-escaped labels, `subgraph` groups, `classDef critical`)
  - **JSON** (machine-readable metrics, waves, critical path, and errors)
  - **Markdown** (metrics table, wave table, critical path chain, embedded Mermaid diagram)
- **Deterministic Exit Codes:** `0` valid/success, `1` graph validation error or failed task, `2` CLI usage / parsing / I/O error.

## Quick Start (requires JDK 21 + Gradle 8.10+)

```bash
gradle --no-daemon test build

# Analyze a JSON DAG pipeline
gradle --no-daemon run --args="analyze examples/build-pipeline.json"

# Detect cycle and print exact cycle path (exit 1)
gradle --no-daemon run --args="validate examples/cyclic-pipeline.json"

# Export Graphviz DOT and Mermaid diagrams
gradle --no-daemon run --args="export examples/build-pipeline.json --format dot --out build/pipeline.dot"
gradle --no-daemon run --args="export examples/build-pipeline.json --format mermaid --out build/pipeline.mmd"

# Export full Markdown report (works with compact .tg text format too)
gradle --no-daemon run --args="analyze examples/build-pipeline.tg --format markdown"

# Dry-run execution plan (safe default — pass --execute to run shell commands)
gradle --no-daemon run --args="run examples/build-pipeline.json"
```

## Validation Rules

| Code | Description |
| --- | --- |
| `TG001` | Blank task `id` or `cmd` |
| `TG002` | Duplicate task `id` |
| `TG003` | Missing dependency reference |
| `TG004` | Self-dependency cycle (`x -> x`) |
| `TG005` | Multi-node dependency cycle (includes exact cycle path) |

## Compact Text Format (`.tg`)

```text
name: docs-site-pipeline

install est=9.5 group=setup tags=cache,ci : npm ci
lint deps=install est=4.0 group=verify tags=quality : npm run lint
build deps=install est=18.0 group=build tags=site : npm run build
publish deps=lint,build est=5.0 group=deploy tags=release : echo publishing
```

## Project Structure

```text
settings.gradle.kts
build.gradle.kts
src/main/kotlin/dev/taskgraph/
├── Main.kt
├── Model.kt
├── Parser.kt
├── GraphAnalyzer.kt
├── Exporter.kt
└── Cli.kt
src/test/kotlin/dev/taskgraph/
└── GraphAnalyzerTest.kt
examples/
├── build-pipeline.json
├── cyclic-pipeline.json
└── build-pipeline.tg
```

## License

MIT License — Copyright (c) 2026 S. M. Mohiuddin Khan Shiam. See [LICENSE](LICENSE).
