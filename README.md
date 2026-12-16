# Converio

**An offline, cross-platform file converter you use by dragging — built as a Java 21 LTS + .NET 10 hybrid derivative of [Filee](https://github.com/KnifeLemon/Filee).**

Hold a trigger key (`Ctrl` on Windows/Linux, `Option` on macOS), drag files, and drop them onto a format in the radial donut that opens at your cursor — or convert from the command line. Everything runs locally on your machine with **341 formats**, **165 presets**, and **50 conversion engines**.

---

## Highlights

- **Exact Radial Donut UX:** Custom Skia-drawn radial menu with front/back face flip (`Tab` / scroll), group sub-rings, in-place progress ring, drag & click modes, and 15+ interactive tool windows (Crop, Annotate, Clean PII redaction, Add Background, Metadata editor, Video Clip, PDF Page Editor, Merge Order, Converio Connect).
- **Java 21 LTS + .NET 10 Hybrid Architecture:** Extracts the bounded multi-hop Dijkstra conversion route planner (`RoutePlanner`) into a standalone **Java 21 LTS + Maven** control-plane service (`java/converio-planner`) communicating with `.NET 10` over zero-network NDJSON stdio IPC with SHA-256 graph caching (`0.553 ms/query` average across 50 converters / 7,722 edges; 100% bit-for-bit parity).
- **Offline & Safe by Default:** Zero cloud uploads, IL-verified no-network Clean/Shrink guarantees (`CleanNoNetworkTests`), isolated per-user data/cache directories (`Converio`, overridable via `CONVERIO_DATA_DIR` or legacy `FILEE_DATA_DIR`), and **upstream automatic updates disabled** so upstream Filee releases can never overwrite Converio.

---

## Architecture & Documentation

- [docs/CONVERIO-ARCHITECTURE.md](docs/CONVERIO-ARCHITECTURE.md) — Complete reverse-engineered architecture, dependency graph, conversion lifecycle, UI/native/engine contracts, migration boundary trade-offs, NDJSON IPC specification, and verified parity ledger.
- [java/converio-planner/README.md](java/converio-planner/README.md) — Java 21 LTS + Maven route planner (`converio-planner.jar`).
- [java/converio-engine/README.md](java/converio-engine/README.md) — Modular Java 21 LTS + Maven conversion engine (`converio-engine.jar`, ImageIO + TwelveMonkeys + Jackson JSON/YAML/XML/CSV).
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) & [docs/ENGINES.md](docs/ENGINES.md) — Upstream Filee internal architecture and engine details.

---

## Quick Start (Build, Verify & Run)

### Prerequisites
- **.NET 10 SDK** (pinned in [global.json](global.json))
- **Java 21 LTS** (`JAVA_HOME` configured) & **Apache Maven 3.9+**

### One-Command Hybrid Build & Verification
```sh
./build/verify-converio-hybrid.sh
```
This builds and tests `java/converio-planner` (Maven + JUnit 5), compiles `Filee.slnx` (Release), runs `Filee.Core.Tests` + `HybridJavaPlannerTests`, `Filee.Platform.Tests`, `CleanNoNetworkTests`, live 50-converter / 7,722-edge `HybridJavaEngineGraphParityTests`, full `Filee.Cli.Tests` under `CONVERIO_JAVA_PLANNER=strict`, and verifies live Desktop App startup, second-instance handover, and clean `--quit` with zero orphaned JVM processes.

### Manual Run
```sh
# 1. Build Java 21 route planning worker
mvn -f java/converio-planner/pom.xml test package

# 2. Build .NET 10 solution
dotnet build Filee.slnx -c Release

# 3. Launch Converio desktop app with Java 21 planning enabled
CONVERIO_JAVA_PLANNER=strict ./src/Filee.App/bin/Release/net10.0/Filee

# 4. Run CLI conversions with Java 21 planning enabled
CONVERIO_JAVA_PLANNER=strict ./src/Filee.Cli/bin/Release/net10.0/filee-cli convert sample.txt --to pdf
```

Set `CONVERIO_DATA_DIR=/path/to/scratch` (or legacy `FILEE_DATA_DIR`) to isolate settings, logs, and engines during development or testing.

---

## Upstream Attribution & License

Converio is derived from **[Filee](https://github.com/KnifeLemon/Filee) v2.7.0** (`f0baf7005942592fd6ee27da9f431bbb85c919d0`), originally created by **Myeonggu Kim (KnifeLemon) and Filee contributors**.

- **License:** MIT — full original copyright and license text preserved unmodified in [LICENSE](LICENSE).
- **Third-Party Notices:** Preserved unmodified in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) (plus Java module dependency notices in [java/converio-planner/README.md](java/converio-planner/README.md)).
- **Automatic Updates:** Upstream automatic update checks and self-update installation are disabled by default in Converio builds (`ConverioDisableUpstreamUpdates=true`) so upstream Filee releases cannot overwrite Converio.
