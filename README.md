# Converio

**An offline, cross-platform Java 21 LTS + .NET 10 (C#) hybrid file converter with a custom radial donut menu, CLI, and native OS integration.**

> **Upstream Attribution & License:** Converio is an academic hybrid fork of [`KnifeLemon/Filee`](https://github.com/KnifeLemon/Filee) (`v2.7.0`, MIT License). All 3,766 upstream commits, the original MIT [LICENSE](LICENSE), and [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) are preserved intact. Upstream automatic updates are safely disabled (`ConverioDisableUpstreamUpdates=true`) so upstream Filee releases cannot overwrite Converio.

---

## Key Highlights

- **Exact Original UX Preserved:** Retains Filee's Skia-rendered Avalonia 12 radial donut menu, front/back face flip, group sub-rings, live in-place progress ring, 24-language localization, Finder Services (`Convert with Converio`), and CLI — rebranded cleanly to **Converio** with extraneous upstream GitHub/Sponsor UI buttons removed.
- **Original Java 21 LTS Modules (`java/`):**
  1. **`java/converio-planner`** — Multi-hop Dijkstra route-planning engine (`PriorityQueue`, `HashMap`, `LinkedHashMap` LRU graph cache) achieving **100% bit-for-bit parity** across 795 differential queries on the live 51-converter / 7,764-edge production graph (`~0.55 ms/query`).
  2. **`java/converio-engine`** — Modular file conversion engine supporting **raster images** (`png`, `jpg`, `bmp`, `gif`, `tiff`, `webp` read via Java `ImageIO` + TwelveMonkeys) and **structured data** (`json ↔ yaml ↔ xml ↔ csv` via Jackson), featuring:
     - **OOP & Design Patterns:** `FormatConverter<O>` generic SPI, `AbstractFormatConverter<O>` Template Method, Java 21 `sealed interface ConversionOptions`, `ImageTransformStrategy` & `StructuredDataCodec` Strategy pipelines, `ConverterFactory`/`CodecFactory`/`ConversionOptionsFactory` Factories, and checked `ConverioException` hierarchy.
     - **DSA & Concurrency:** `HashMap`/`HashSet` + `ReentrantReadWriteLock` registry, `StructuredDataTreeProcessor` recursive DFS depth-guard/metrics/flattening/unflattening, and `BoundedConversionExecutor` (`ArrayBlockingQueue`, `Semaphore`, `ConcurrentHashMap`, `ConcurrentLinkedDeque`, `AtomicLong`, `ReentrantLock`).
- **Seamless Hybrid Integration & Fallback:** Integrated via `IConverter`, `IImageTransformer`, `EngineRegistry`, and `IRoutePlanBackend` over **zero-network versioned NDJSON stdio IPC** (preserving the `CleanNoNetworkTests` IL security invariant). Supports streaming progress to the radial progress ring, cooperative + hard cancellation, configurable timeouts, and structured errors while preserving all **50 existing C# and native engines** for unsupported formats (`PDF`, `DOCX`, `XLSX`, `HWP/HWPX`, `WEBP` write, `MP4/MP3`, `ZIP/7Z/ISO`, OCR, Metadata) and ImageMagick-only image tools.
- **Self-Contained Runtime Packaging:** [`build/package-macos-converio.sh`](build/package-macos-converio.sh) packages a standalone `osx-arm64` `Converio.app` (`342 MB`) bundling **both** `.NET 10` and a custom `47 MB` **`jlink` Java 21 LTS runtime** (`Contents/Resources/java-runtime`), verified to run with empty host `PATH` and no `JAVA_HOME`.

---

## Hybrid System Architecture

```mermaid
graph LR
    UI["Converio Desktop (Avalonia 12) & CLI (.NET 10)"] --> Catalog["ConverterCatalog & JobQueue (C#)"]
    Catalog --> Planner["RoutePlanner (IRoutePlanBackend)"]
    Catalog --> JavaAdapter["JavaEngineConverter (IConverter + IImageTransformer)"]
    Catalog --> Legacy["50 Preserved C# / Native Engines (Magick, PDFium, LibreOffice, FFmpeg, 7-Zip, rhwp...)"]
    Planner -. "Zero-network NDJSON stdio v1" .-> JavaPlanner["java/converio-planner (Java 21 jlink)"]
    JavaAdapter -. "Streaming NDJSON stdio v1" .-> JavaEngine["java/converio-engine (Java 21 jlink)"]
    JavaAdapter -. "ImageMagick-only features" .-> Legacy
```

---

## Academic Documentation Suite

| Document | Contents |
|---|---|
| [System Architecture & Migration Boundary](docs/CONVERIO-ARCHITECTURE.md) | Reverse-engineered codebase inventory, lifecycle, native OS matrix, migration trade-off analysis, and IPC protocol |
| [UML Class & Sequence Diagrams](docs/UML-CLASS-DIAGRAMS.md) | Mermaid UML class diagrams for `converio-engine`, sealed options/exceptions, C# ↔ Java boundary, and streaming radial sequence |
| [Java OOP, DSA, Concurrency & Design Patterns](docs/JAVA-OOP-AND-DSA.md) | Detailed mapping of every OOP pillar, data structure, recursive/graph algorithm, concurrency primitive, and design pattern |
| [Feature Parity & Ownership Matrix](docs/FEATURE-PARITY-MATRIX.md) | Side-by-side comparison of upstream Filee vs. Converio hybrid ownership and attribution |
| [Test & Verification Report](docs/TEST-REPORT.md) | Verified pass/fail/skip counts across JUnit 5 (29/29), xUnit (3,200+ tests), 8-category CLI matrix, PDF suite, and standalone `jlink` proof |
| [Viva Preparation Notes](docs/VIVA-PREPARATION.md) | Concise defense pitch, 14 technical Q&As, and 5-minute live demo checklist |
| [Java Conversion Engine Module Docs](java/converio-engine/README.md) | Module CLI usage, NDJSON protocol v1 reference, and third-party library licenses |

---

## Quick Start (Build, Package, Verify & Run)

### Prerequisites (Development)
- **Java 21 LTS** (`java`, `jlink`) + **Apache Maven 3.9+**
- **.NET 10 SDK**

### 1. Build & Test Everything (10-Stage Hybrid Pipeline)
```sh
./build/verify-converio-hybrid.sh
```

### 2. Package & Install Self-Contained macOS `Converio.app` (with Bundled Java 21 `jlink` Runtime)
```sh
./build/package-macos-converio.sh
open -a ~/Applications/Converio.app
```

### 3. Convert Files from CLI or Radial Menu
```sh
# Via OS-installed CLI (uses bundled Java 21 jlink runtime + all engines)
converio convert sample.json --to yaml
converio convert photo.png --to jpg --quality 85
converio convert document.pdf --to docx

# Standalone Java 21 conversion engine JAR
java -jar java/converio-engine/target/converio-engine.jar --version
java -jar java/converio-engine/target/converio-engine.jar convert \
  --input sample.json --output sample.yaml --from json --to yaml
```

---

## License & Attribution

- **License:** MIT — see [LICENSE](LICENSE).
- **Third-Party Notices:** See [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) and [java/converio-engine/README.md](java/converio-engine/README.md).
- **Upstream Project:** Based on [Filee](https://github.com/KnifeLemon/Filee) by Myeonggu Kim (KnifeLemon) and contributors.
