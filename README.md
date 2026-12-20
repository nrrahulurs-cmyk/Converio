# Converio

**An offline, cross-platform Java 21 LTS + .NET 10 (C#) hybrid file converter with a custom radial donut menu, CLI, and native OS integration.**

> **Upstream Attribution & License:** Converio is an academic hybrid fork of [`KnifeLemon/Filee`](https://github.com/KnifeLemon/Filee) (`v2.7.0`, MIT License). All 3,766 upstream commits, the original MIT [LICENSE](LICENSE), and [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) are preserved intact. Upstream automatic updates are safely disabled (`ConverioDisableUpstreamUpdates=true`) so upstream Filee releases cannot overwrite Converio.

---

## Key Highlights

- **Exact Original UX + Refined Warm Palette:** Retains Filee's Skia-rendered Avalonia 12 radial donut menu, front/back face flip, group sub-rings, live in-place progress ring, 24-language localization, Finder Services (`Convert with Converio`), and CLI — rebranded to **Converio** with a centralised warm ivory, porcelain, pearl, warm stone, graphite, and burnt orange colour system.
- **Original Java 21 LTS Modules (`java/`):**
  1. **`java/converio-planner`** — Multi-hop Dijkstra route-planning engine (`PriorityQueue`, `HashMap`, `LinkedHashMap` LRU graph cache) achieving **100% bit-for-bit parity** across 795 differential queries on the live 51-converter / 7,764-edge production graph (`~0.55 ms/query`).
  2. **`java/converio-engine`** — Modular file conversion engine supporting **raster images** (`png`, `jpg`, `bmp`, `gif`, `tiff`, `webp` read via Java `ImageIO` + TwelveMonkeys) and **structured data** (`json ↔ yaml ↔ xml ↔ csv` via Jackson), featuring:
     - **OOP & Design Patterns:** `FormatConverter<O>` generic SPI, `AbstractFormatConverter<O>` Template Method, Java 21 `sealed interface ConversionOptions`, `ImageTransformStrategy` & `StructuredDataCodec` Strategy pipelines, `ConverterFactory`/`CodecFactory`/`ConversionOptionsFactory` Factories, and checked `ConverioException` hierarchy.
     - **DSA & Concurrency:** `HashMap`/`HashSet` + `ReentrantReadWriteLock` registry, `StructuredDataTreeProcessor` recursive DFS depth-guard/metrics/flattening/unflattening, and `BoundedConversionExecutor` (`ArrayBlockingQueue`, `Semaphore`, `ConcurrentHashMap`, `ConcurrentLinkedDeque`, `AtomicLong`, `ReentrantLock`).
- **Upgraded Document Conversion Pipeline:** High-fidelity PDF ↔ DOCX / XLSX / PPTX reconstruction with horizontal-rule/booktabs table detection, 300 DPI OCR preprocessing (deskew, denoise, contrast enhancement), lossless editable PPTX backgrounds, and quality-aware PDF compression.
- **Seamless Hybrid Integration & Fallback:** Integrated via `IConverter`, `IImageTransformer`, `EngineRegistry`, and `IRoutePlanBackend` over **zero-network versioned NDJSON stdio IPC** (preserving the `CleanNoNetworkTests` IL security invariant). Supports streaming progress to the radial progress ring, cooperative + hard cancellation, configurable timeouts, and structured errors while preserving all **50 existing C# and native engines** for unsupported formats (`PDF`, `DOCX`, `XLSX`, `HWP/HWPX`, `WEBP` write, `MP4/MP3`, `ZIP/7Z/ISO`, OCR, Metadata).
- **Self-Contained macOS Packaging:** [`build/package-macos-converio.sh`](build/package-macos-converio.sh) packages a standalone `osx-arm64` `Converio.app` (`~342 MB`) bundling **both** `.NET 10` and a custom trimmed **`jlink` Java 21 LTS runtime** (`Contents/Resources/java-runtime`), verified to run with empty host `PATH` and no `JAVA_HOME`.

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

## Clone & Run (Works Out-of-the-Box)

### Prerequisites
- **Git**
- **Java 21 LTS** (`java`, `jlink`) — e.g. `brew install openjdk@21` (macOS), `apt install openjdk-21-jdk` (Linux), or [Adoptium Temurin 21](https://adoptium.net/) (Windows)
- **Apache Maven 3.9+** — e.g. `brew install maven` / `apt install maven` / `winget install Apache.Maven`
- **.NET 10 SDK** — e.g. `brew install dotnet@10` / [dot.net/download](https://dotnet.microsoft.com/download)

> **Optional external engines:** Converio launches and converts images, PDFs, Office Open XML (`DOCX`/`XLSX`/`PPTX`), structured data (`JSON`/`YAML`/`XML`/`CSV`), archives, and more **immediately with zero extra installs**. For video/audio, legacy Office, LaTeX, PostScript, OCR, or speech-to-text, install any of `FFmpeg`, `LibreOffice`, `Tesseract`, `Ghostscript`, `Pandoc`, or `whisper-cpp` (either via Homebrew/system package manager or directly inside Converio under **Settings → Engines**).

### 1. Clone the Repository
```sh
git clone https://github.com/nrrahulurs-cmyk/Converio.git
cd Converio
```

### 2. Run in One Command (Builds Java 21 Modules Automatically + Launches App)

**macOS / Linux:**
```sh
./run.sh                                # Launch Converio Desktop
./run.sh cli convert sample.json --to yaml   # Run Converio CLI
```

**Windows (PowerShell):**
```powershell
.\run.ps1                               # Launch Converio Desktop
.\run.ps1 cli convert sample.json --to yaml  # Run Converio CLI
```

### 3. Manual Build & Run Commands (Any Platform)
```sh
# 1. Build & test the Java 21 Maven modules (produces converio-planner.jar & converio-engine.jar)
mvn -f java/pom.xml test package

# 2. Launch Converio Desktop (.NET 10 + Avalonia UI)
dotnet run --project src/Converio.App/Converio.App.csproj -c Release

# 3. Or convert files via the CLI
dotnet run --project src/Converio.Cli/Converio.Cli.csproj -c Release -- convert sample.json --to yaml
dotnet run --project src/Converio.Cli/Converio.Cli.csproj -c Release -- convert photo.png --to jpg --quality 85
dotnet run --project src/Converio.Cli/Converio.Cli.csproj -c Release -- convert document.pdf --to docx

# 4. Or invoke the standalone Java 21 conversion engine directly
java -jar java/converio-engine/target/converio-engine.jar --version
java -jar java/converio-engine/target/converio-engine.jar convert \
  --input sample.json --output sample.yaml --from json --to yaml
```

### 4. Run Full Hybrid Verification Suite (10-Stage Pipeline)
```sh
./build/verify-converio-hybrid.sh
```

### 5. Package & Install Standalone macOS `Converio.app` (with Bundled Java 21 `jlink` Runtime)
```sh
./build/package-macos-converio.sh
open -a /Applications/Converio.app
```

---

## Documentation Suite

| Document | Contents |
|---|---|
| [System Architecture & Migration Boundary](docs/CONVERIO-ARCHITECTURE.md) | Reverse-engineered codebase inventory, lifecycle, native OS matrix, migration trade-off analysis, and IPC protocol |
| [UML Class & Sequence Diagrams](docs/UML-CLASS-DIAGRAMS.md) | Mermaid UML class diagrams for `converio-engine`, sealed options/exceptions, C# ↔ Java boundary, and streaming radial sequence |
| [Java OOP, DSA, Concurrency & Design Patterns](docs/JAVA-OOP-AND-DSA.md) | Detailed mapping of every OOP pillar, data structure, recursive/graph algorithm, concurrency primitive, and design pattern |
| [Document Conversion Quality Audit & Benchmark](docs/DOCUMENT-QUALITY-AUDIT-AND-BENCHMARK.md) | Root-cause audit, engine upgrades, and automated SSIM/OCR/layout quality benchmark results |
| [Feature Parity & Ownership Matrix](docs/FEATURE-PARITY-MATRIX.md) | Side-by-side comparison of upstream Filee vs. Converio hybrid ownership and attribution |
| [Test & Verification Report](docs/TEST-REPORT.md) | Verified pass/fail/skip counts across JUnit 5, xUnit, CLI conversion matrix, PDF suite, and standalone `jlink` proof |
| [Project Demonstration Guide](docs/PROJECT-DEMONSTRATION-GUIDE.md) | End-to-end live walkthrough, architecture visual guide, and [PDF edition](docs/Converio-Project-Demonstration-Guide.pdf) |
| [Viva Preparation Notes](docs/VIVA-PREPARATION.md) | Concise defense pitch, 14 technical Q&As, and 5-minute live demo checklist |
| [Java Conversion Engine Module Docs](java/converio-engine/README.md) | Module CLI usage, NDJSON protocol v1 reference, and third-party library licenses |

---

## License & Attribution

- **License:** MIT — see [LICENSE](LICENSE).
- **Third-Party Notices:** See [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) and [java/converio-engine/README.md](java/converio-engine/README.md).
- **Upstream Project:** Based on [Filee](https://github.com/KnifeLemon/Filee) by Myeonggu Kim (KnifeLemon) and contributors.
