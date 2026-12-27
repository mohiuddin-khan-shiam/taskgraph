# Security Policy

## Execution Safety Model

`taskgraph run` operates in **dry-run mode by default** and never spawns subprocesses unless `--execute` is explicitly provided. Only execute trusted task graph specifications because `--execute` passes `cmd` strings to the platform shell (`sh -c` or `cmd.exe /c`).

## Reporting a Vulnerability

Please report suspected vulnerabilities (such as escaping issues in DOT/Mermaid/JSON output, JSON parser denial-of-service, or execution-guard bypasses) privately via GitHub Security Advisories.
