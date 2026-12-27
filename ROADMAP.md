# Roadmap

- [ ] Run first GitHub Actions CI build on Temurin Java 21 + Gradle 8.10.2 and verify all JUnit 5 tests pass.
- [ ] Add parallel wave execution worker pool (`--jobs <n>`) for `--execute` mode.
- [ ] Add `--tag` and `--group` subgraph slicing/filtering (include transitive dependencies).
- [ ] Add critical-path slack calculation (earliest start, latest start, float per task).
- [ ] Add shell-free argument-vector command mode (`argv: [...]`) for stricter execution safety.
- [ ] Publish standalone distribution archives via GitHub Releases once CI is verified.
