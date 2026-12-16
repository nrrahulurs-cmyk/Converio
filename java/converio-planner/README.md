# `converio-planner` — Java 21 LTS Conversion Route Planning Engine

This Maven module implements Converio's migrated **control-plane route planning engine** in **Java 21 LTS**, serving as the polyglot counterpart to `Filee.Core.Conversion.RoutePlanner` inside the `.NET 10` host.

See [docs/CONVERIO-ARCHITECTURE.md](../../docs/CONVERIO-ARCHITECTURE.md) for the complete reverse-engineered Filee architecture, migration boundary rationale, and NDJSON IPC protocol specification.

## Build & Test

Requires **Java 21 LTS** and **Apache Maven 3.9+**:

```sh
mvn -f java/converio-planner/pom.xml test package
java -jar java/converio-planner/target/converio-planner.jar --version
```

## Activating the Java+C# Hybrid Mode

The `.NET 10` CLI (`filee-cli`) and Desktop App (`Filee`) run in-process C# by default for 100% upstream compatibility. Enable the Java 21 planning worker via environment variable:

```sh
# Fail-fast strict mode (recommended for verification & academic demos)
CONVERIO_JAVA_PLANNER=strict ./src/Filee.Cli/bin/Release/net10.0/filee-cli convert sample.txt --to pdf

# Resilient mode (falls back cleanly to in-process C# if Java/JAR is missing)
CONVERIO_JAVA_PLANNER=1 ./src/Filee.App/bin/Release/net10.0/Filee
```

Optionally point to a custom shaded JAR path with `CONVERIO_JAVA_PLANNER_JAR=/path/to/converio-planner.jar`.

## Zero-Network Security Invariant

Communication uses **line-delimited JSON (NDJSON) over child-process `stdin`/`stdout`** with SHA-256 `graphId` caching — zero sockets, zero open ports, and zero `System.Net.*` references, preserving Filee's IL-enforced `CleanNoNetworkTests` offline guarantee.

## Third-Party Libraries

| Component | License | Scope | Project |
|---|---|---|---|
| Jackson (`jackson-databind`, `jackson-core`, `jackson-annotations` 2.18.2) | Apache-2.0 | Runtime (shaded into `converio-planner.jar`) | https://github.com/FasterXML/jackson |
| JUnit Jupiter (`junit-jupiter` 5.11.4) | EPL-2.0 | Test only (not redistributed) | https://junit.org/junit5/ |
