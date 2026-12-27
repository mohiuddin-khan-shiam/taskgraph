# Project Identity — `taskgraph`

- **Name:** `taskgraph`
- **Language / Runtime:** Kotlin 2.0.21 on JVM 21 (Gradle Kotlin DSL, zero runtime dependencies)
- **Category:** Build engineering / DAG task scheduling & graph analysis CLI
- **Author / Copyright:** S. M. Mohiuddin Khan Shiam (`2026`)
- **License:** MIT
- **Primary Purpose:** Validate declarative task dependency graphs, detect cycles with exact cycle paths, schedule parallel Kahn execution waves, compute critical path timing & speedup ratios, and export Graphviz DOT, Mermaid `flowchart LR`, JSON, and Markdown reports.
- **Verification Status:** `NOT EXECUTED LOCALLY (JDK/build tool unavailable — CI-pending)`
- **Target CI:** GitHub Actions (`ubuntu-latest`, Temurin Java 21, `gradle/actions/setup-gradle@v4`, Gradle `8.10.2`)
