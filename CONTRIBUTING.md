# Contributing to taskgraph

Thank you for contributing to `taskgraph`!

1. Fork the repository and branch from `main`.
2. Preserve **zero mandatory runtime dependencies** — keep test dependencies strictly in `testImplementation` / `testRuntimeOnly`.
3. Add or update JUnit 5 tests in `src/test/kotlin/dev/taskgraph/` for any parser, graph analysis, exporter, or CLI change.
4. Run `gradle --no-daemon test build` on Java 21 before submitting a pull request.
