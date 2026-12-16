# Converio — End-to-End Project Demonstration Guide

> **A Privacy-First, Offline Java 21 LTS + .NET 10 (C#) Hybrid Desktop File Conversion Suite**  
> **Repository:** `/Users/rahulursnr/Converio` · **Branch:** `converio-java` · **Installed App:** `/Applications/Converio.app` (`v2.7.0`)  
> **License & Attribution:** MIT License — Derived from upstream [`KnifeLemon/Filee`](https://github.com/KnifeLemon/Filee) with full commit history, `LICENSE`, and `THIRD-PARTY-NOTICES.md` preserved.

---

## 1. Executive Summary

**Converio** is a native, 100% offline cross-platform desktop file converter engineered as a **hybrid Java 21 LTS + .NET 10 (C#)** architecture. Instead of rewriting a mature desktop shell from scratch, Converio identifies clean, high-impact **Java 21 migration boundaries** (multi-hop graph route planning + modular raster image & structured-data conversion) and integrates them seamlessly into the Avalonia UI desktop application over a **zero-network, versioned NDJSON stdin/stdout IPC protocol**.

### Key Highlights for Evaluators
* **Zero-Network Privacy Guarantee:** Verified via automated IL inspection (`CleanNoNetworkTests`) and offline standalone packaging — no user file ever leaves the machine.
* **Genuine Java 21 Core Contributions:**
  1. **`java/converio-planner`** — Multi-hop Dijkstra shortest-path route planner (`JavaRoutePlanBackend` ↔ C# `RoutePlanner`), verified for **100% bit-for-bit parity across 795 live conversion queries**.
  2. **`java/converio-engine`** — Modular raster image (`PNG`, `JPG`, `BMP`, `GIF`, `TIFF`, `WebP`) and structured data (`JSON`, `YAML`, `XML`, `CSV`) conversion engine with **separable Lanczos-3 resampling, 4:4:4 JPEG chroma, EXIF auto-orientation, Adaptive Median-Cut + Floyd-Steinberg GIF dithering, LZW TIFF, XXE-hardened DOM XML, and typed CSV/multi-doc YAML codecs**.
* **Studio-Grade Quality Across Every Format:** Lossless full-resolution Office → PDF via LibreOffice (`23/23` exact page match), **300 DPI** Print/Retina PDF → Image rendering (`2480 × 3507` px), accurate `PDF → DOCX`, and FFmpeg audio/video conversion.
* **Self-Contained Native macOS App (`/Applications/Converio.app`):** Bundles a custom trimmed `47 MB` `jlink` Java 21 LTS runtime + self-contained `.NET 10` `arm64` executables (`Converio` & `converio-cli`), verified running with an **empty host `PATH` and zero host JDK/.NET**.

---

## 2. System Architecture & Repository Structure

### 2.1 Hybrid Polyglot Architecture

```mermaid
flowchart LR
    UI["macOS Finder / Radial Donut / CLI<br/>(/Applications/Converio.app)"]
    HOST[".NET 10 Control Plane<br/>Converio.Core · Converio.App · Converio.Cli"]
    PLAN["Java 21 Route Planner<br/>converio-planner.jar<br/>(Dijkstra Multi-Hop Graph)"]
    JENG["Java 21 Conversion Engine<br/>converio-engine.jar<br/>(ImageIO + Lanczos-3 + Jackson)"]
    CENG["Preserved Native Engines<br/>LibreOffice · ImageMagick · PDFium · FFmpeg · Pandoc"]
    JRE["Bundled jlink Java 21 Runtime<br/>(47 MB, Contents/Resources/java-runtime)"]

    UI --> HOST
    HOST -- "NDJSON stdio IPC (Zero Network)" --> PLAN
    HOST -- "NDJSON stdio IPC + Progress Stream" --> JENG
    HOST -- "IConverter / Fallback Delegation" --> CENG
    JRE -. runs .-> PLAN
    JRE -. runs .-> JENG
```

### 2.2 Clean Normalized Project Layout (`Converio.slnx` + `java/pom.xml`)

| Path | Runtime / Stack | Responsibility |
| :--- | :--- | :--- |
| `Converio.slnx` | .NET 10 (C#) | Unified solution referencing all `Converio.*` apps, libraries, and tests |
| `src/Converio.App` | Avalonia UI / C# | Desktop GUI, Radial Donut menu, tray icon, settings, dark/light themes (`Converio`) |
| `src/Converio.Cli` | .NET 10 / C# | Offline command-line interface (`converio-cli`, symlinked at `~/.local/bin/converio`) |
| `src/Converio.Core` | .NET 10 / C# | Conversion graph, `JobQueue`, presets, profiles, `IRoutePlanBackend` / `JavaRoutePlanBackend` |
| `src/Converio.Engines` | .NET 10 / C# | `EngineRegistry`, `JavaEngineConverter`, LibreOffice, PDFium, ImageMagick, FFmpeg, Pandoc |
| `src/Converio.Platform.{MacOS,Linux,Windows}` | .NET 10 / C# | OS gestures, Accessibility/Finder Services, LaunchAgent, Trash, Window management |
| `java/pom.xml` | Java 21 / Maven | Multi-module Maven reactor building shaded executable JARs |
| `java/converio-planner` | Java 21 LTS | Dijkstra shortest-path route planning engine (`converio-planner.jar`) |
| `java/converio-engine` | Java 21 LTS | OOP/DSA/Concurrency conversion engine (`converio-engine.jar`) |
| `tests/Converio.*.Tests` | xUnit + JUnit 5 | 3,100+ automated tests across Core, Engines, Platform, CLI, App, Setup, and Java |
| `build/package-macos-converio.sh` | Bash + `jlink` | Builds, signs, installs, and smoke-tests standalone `/Applications/Converio.app` |

---

## 3. Application UI Walkthrough (Screenshots)

### 3.1 Main Window & Drag-and-Drop Home Screen
Converio launches cleanly with a minimalist drag-and-drop dropzone, recent conversion history, and instant access to all settings — with zero external telemetry or intrusive update prompts.

![Converio Home Screen](screenshots/01-home.png)

### 3.2 Interactive Radial "Donut" Toolbar (Light & Dark Themes)
The signature **Donut Toolbar** opens directly under the user's cursor when holding **`⌥ Option`** while dragging files in Finder (or pressing **`⌃⌥ Space`**). Users can customize format profiles, slice order, front/back donut faces (flipped with `Tab` or scroll wheel), and light/dark palettes.

![Converio Donut Toolbar — Light Theme](screenshots/02-donut-toolbar-light.png)

![Converio Donut Toolbar — Dark Theme](screenshots/03-donut-toolbar-dark.png)

### 3.3 Conversion Presets & OS Gesture Triggers
Presets configure per-format options (image quality, resize, rotation, grayscale, PDF DPI, TIFF compression, audio/video targets), while **Shortcuts** manages native macOS triggers (`Option + Drag`, `Ctrl + Option + Space`, `Option + Shift + Click`).

![Converio Presets Library](screenshots/04-presets.png)

![Converio Shortcuts & Triggers](screenshots/05-shortcuts-triggers.png)

### 3.4 Modular Engine Registry, Themes & Transparent Licensing
The **Engines** page displays every detected conversion backend (Java 21 Engine, LibreOffice 26.8, Pandoc 3.14, Ghostscript 10.8, FFmpeg 9.0, ImageMagick, PDFium). **Theme** supports Soft & Material You palettes, and **About** clearly presents Converio v2.7.0 branding, disabled upstream auto-updates, and complete upstream MIT + third-party attributions.

![Converio Conversion Engines](screenshots/06-engines.png)

![Converio Theme Customization](screenshots/07-theme.png)

![Converio About & Third-Party Notices](screenshots/08-about.png)

---

## 4. Original Java 21 Academic Contributions (OOP, DSA & Concurrency)

Every Java 21 component actively participates in production conversions inside `/Applications/Converio.app` — zero dead or demo-only code.

| Concept Category | Implementation Class | Real Production Role |
| :--- | :--- | :--- |
| **Abstraction & Polymorphism** | `FormatConverter<O>`, `AbstractFormatConverter<O>` | Template Method lifecycle: input validation → temp staging → `doConvert()` → SHA-256 checksum → atomic move |
| **Java 21 Sealed Hierarchy & Records** | `ConversionModels.ConversionOptions` (`sealed interface`) | Immutable, invariant-checked `ImageOptions`, `DataOptions`, `DefaultOptions`, `FormatId` |
| **Strategy Pattern** | `ImageTransformStrategy` (`Orientation`, `Resize`, `ColorSpace`) & `StructuredDataCodec` (`Json`, `Yaml`, `Xml`, `Csv`) | Pluggable image pipeline and polymorphic 4×4 structured-data matrix |
| **Factory Pattern** | `ConverterFactory`, `CodecFactory`, `ConversionOptionsFactory` | Decoupled instantiation and protocol option materialization |
| **HashMap / HashSet + RW Lock** | `ConverterRegistry` | `HashMap<ConversionEdge, FormatConverter<?>>` ($O(1)$ dispatch) + `HashMap<FormatId, Set<FormatId>>` adjacency index guarded by `ReentrantReadWriteLock` |
| **Graph Algorithm (Dijkstra)** | `RoutePlannerEngine` (`converio-planner`) | Multi-hop shortest-path planning over weighted directed format edges using `PriorityQueue` |
| **Recursive Tree Processing (DFS)** | `StructuredDataTreeProcessor` | Recursive DFS depth validation, tree metrics (`nodeCount`, `leafCount`, `maxDepth`), and dot-notation flattening for JSON/YAML/XML → CSV |
| **Bounded Queue & Concurrency** | `BoundedConversionExecutor`, `StdioEngineServer` | `ArrayBlockingQueue` (bounded backpressure), `Semaphore` (concurrency gate), `ConcurrentHashMap` (in-flight cancellation), `ConcurrentLinkedDeque` (audit ring), `ReentrantLock` (serialized NDJSON stdout framing) |
| **Signal Processing & Quantization** | `ResizeTransformStrategy`, `GifQuantizer`, `ExifOrientationReader` | Two-pass separable **Lanczos-3** sinc resampling in premultiplied alpha, **Median-Cut 256-color + Floyd-Steinberg** GIF dithering, binary JPEG/TIFF EXIF orientation parser |

### IPC Conversion Lifecycle (Zero-Network NDJSON Stdio)

```mermaid
sequenceDiagram
    participant User as Finder / Radial Donut
    participant CS as C# JavaEngineConverter
    participant JVM as Java 21 StdioEngineServer
    participant Reg as ConverterRegistry (HashMap + RWLock)
    participant Exec as BoundedConversionExecutor

    User->>CS: Drop file onto Donut slice
    CS->>CS: Allocate output path (IOutputAllocator)
    CS->>JVM: {"protocolVersion":1,"op":"convert","streamProgress":true,...}
    JVM->>Exec: submit(requestId, task) [ArrayBlockingQueue + Semaphore]
    Exec->>Reg: dispatch(from, to) [O(1) HashMap lookup]
    Reg-->>JVM: progress 0.18 (decoding)
    JVM-->>CS: {"type":"progress","progress":0.18}
    CS-->>User: Radial progress ring updates live
    Reg-->>JVM: progress 0.55 (Lanczos-3 / Tree DFS) → 0.80 (encoding)
    JVM-->>CS: {"type":"result","ok":true,"bytesWritten":...,"sha256":...}
    CS-->>User: Completed toast + History entry
```

---

## 5. Studio-Grade Conversion Quality Engineering

To ensure publication-grade outputs across every format, Converio implements format-specific fidelity engineering verified by dedicated automated tests (`ConversionFidelityTest.java`):

1. **Documents & Spreadsheets → PDF (`DOCX / XLSX / PPTX / ODT / RTF / TXT → PDF`):**
   * Routed through **LibreOffice** (`LibreOfficeForDocuments = true`, `LibreOfficeForSheets = true`, `LibreOfficeForSlides = true`) with worker profile settings (`LibreOfficeProfile.cs`): `UseLosslessCompression = true`, `ReduceImageResolution = false`, `Quality = 100`, `UseTaggedPDF = true`, `EmbedStandardFonts = true`, plus metric-compatible Office font substitutions (`Aptos`/`Calibri` → `Carlito`, `Cambria` → `Caladea`, `Consolas` → `Liberation Mono`).
   * **Result:** Real `DS-problem_solving.docx` converts to an exact **23/23-page lossless PDF (`2.48 MB`)** with crisp embedded screenshots and typography.
2. **PDF → Images (`PDF → PNG / JPG / TIFF / WEBP`):**
   * Default rendering upgraded to **300 DPI** print/Retina resolution (`2480 × 3507` px for A4).
3. **Raster Images (`Java 21 ImageIoConverter` + `ImageMagick`):**
   * **EXIF Auto-Orientation:** Parses binary JPEG APP1 / TIFF IFD0 orientation tags (`1..8`) so portrait phone photos are never rotated sideways.
   * **Separable Lanczos-3 Resampling:** Dynamic anti-aliasing support in premultiplied alpha space — zero moiré and zero dark halos on transparent edges.
   * **4:4:4 Full Chroma JPEG (`quality >= 90`):** Eliminates red/blue chroma blur on UI screenshots, diagrams, and sharp text + optimized Huffman tables.
   * **Alpha-Preserving Grayscale:** Emits true 2-channel PNG Color Type 4 (`Gray+Alpha`, Rec. 709 luminance) so transparent logos stay transparent.
   * **Lossless LZW TIFF & Adaptive GIF:** LZW TIFF reduces `800×800` output by **92.6×** (`1.92 MB → 20.7 KB`), and `GifQuantizer` applies Median-Cut + Floyd-Steinberg dithering with 1-bit transparency.
4. **Structured Data (`JSON ↔ YAML ↔ XML ↔ CSV`):**
   * **XXE-Hardened DOM XML:** Emits `<?xml version="1.0" encoding="UTF-8"?>`, preserves root names, `@attribute`/`#text`, every repeated sibling element, and reversible `_xHHHH_` QName escaping (`"First Name"` ↔ `First_x0020_Name`).
   * **Lossless CSV & Multi-Doc YAML:** Strips UTF-8 BOMs, auto-detects delimiters, parses native numbers/booleans while preserving leading-zero codes (`"00701"`), uses RFC 4180 minimal quoting, preserves `BigDecimal` precision, and reads **all** `---` YAML documents.

### 5.1 Live Conversion & Verification Proof

![DOCX to Lossless PDF Output Proof](screenshots/09-conversion-output-proof.png)

![CLI, Automated Test Suite & 19-Format Benchmark Proof](screenshots/10-cli-and-tests-proof.png)

---

## 6. Verification & Quality Benchmark Summary

| Verification Suite | Scope | Result |
| :--- | :--- | :--- |
| **Java 21 Maven Reactor** | `converio-planner` + `converio-engine` (OOP, DSA, Concurrency, Fidelity) | **100% Passed (0 failures)** |
| **`.NET 10` Build & Code Style** | `Converio.slnx` (`Release`) + `dotnet format --verify-no-changes` | **0 Warnings, 0 Errors** |
| **`Converio.Core.Tests`** | Routing, presets, scheduling, differential Java planner parity | **2,519 passed, 0 failed** |
| **`Converio.Platform.Tests`** | macOS Services, LaunchAgent, Info.plist, paths, Trash | **136 passed, 0 failed** |
| **`Converio.Engines.Tests`** | Zero-network IL audit, 795-query live parity, Java engine IPC, LibreOffice | **173 passed, 0 failed** |
| **`Converio.Cli.Tests`** | Full CLI suite under `CONVERIO_JAVA_PLANNER=strict` | **203 passed, 0 failed** |
| **`Converio.App.Tests`** | Rebrand, Updater safety, i18n, WhatsNew, Diagnostics, RenderTests | **220+ passed, 0 failed** |
| **Standalone Bundle Test** | `/Applications/Converio.app` with empty `PATH` and no `JAVA_HOME` | **PASS (Bundled jlink Java 21)** |
| **19-Format Live E2E Benchmark** | `DOCX↔PDF`, `TXT→PDF`, `PDF→PNG (300 DPI)`, `CSV→XLSX→PDF`, `MD→HTML/DOCX`, `PNG→JPG/TIFF/GIF/WEBP/BMP`, `JSON↔YAML↔XML↔CSV`, `WAV→MP3/FLAC` | **19 / 19 PASS** |

---

## 7. Live Demonstration Runbook (5-Minute Presentation Script)

Follow this exact flow tomorrow for a smooth, zero-hiccup live demo:

### Step 1 — Show Native macOS App & Radial Donut Gesture (1 min)
1. Point out `/Applications/Converio.app` in Finder / Spotlight (fully self-contained, zero external JDK required).
2. Open **Converio** → walk briefly through **Home**, **Donut toolbar** (toggle Light/Dark or show profiles), **Engines**, and **About** (highlight MIT attribution & disabled upstream auto-updates).
3. In Finder, **hold `⌥ Option` and drag a `.docx` or `.png` file** → the **Radial Donut** opens smoothly at the cursor → drop onto **PDF** (or **JPG / PNG**) → watch the live progress ring complete and open the crisp converted output!

### Step 2 — Demonstrate Genuine Java 21 Conversion & Studio Fidelity (1.5 min)
Run live in Terminal to show Java 21 structured data + CLI + zero-host-Java standalone execution:

```bash
# 1. Show Converio CLI & detected engines
converio version
converio engines

# 2. Prove bundled jlink Java 21 runs with ZERO host Java and ZERO host .NET
mkdir -p /tmp/demo-converio
printf '[{"First Name":"Ada","Score":99.5,"Active":true,"Zip":"00701"}]\n' > /tmp/demo-converio/sample.json
env -i HOME="$HOME" PATH="/usr/bin:/bin" CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \
  /Applications/Converio.app/Contents/MacOS/converio-cli convert /tmp/demo-converio/sample.json --to xml -o /tmp/demo-converio
cat /tmp/demo-converio/sample.xml

# 3. Round-trip XML -> CSV -> JSON (proving QName decoding, minimal quoting & typed scalars)
converio convert /tmp/demo-converio/sample.xml --to csv -o /tmp/demo-converio
converio convert /tmp/demo-converio/sample.csv --to json -o /tmp/demo-converio
cat /tmp/demo-converio/sample.json
```

### Step 3 — Walk Through Java 21 Code & Run Unit Tests (1.5 min)
Open these 4 files in your IDE to show clean OOP, DSA, Design Patterns, and Concurrency:
1. `java/converio-engine/src/main/java/dev/converio/engine/registry/ConverterRegistry.java` — `HashMap`/`HashSet` + `ReentrantReadWriteLock`
2. `java/converio-engine/src/main/java/dev/converio/engine/data/StructuredDataTreeProcessor.java` — Recursive DFS tree traversal
3. `java/converio-engine/src/main/java/dev/converio/engine/concurrency/BoundedConversionExecutor.java` — `ArrayBlockingQueue`, `Semaphore`, `ConcurrentHashMap`
4. `java/converio-engine/src/main/java/dev/converio/engine/image/strategy/ResizeTransformStrategy.java` — Separable Lanczos-3 resampling Strategy

Then run the Maven test suite live (~3 seconds):
```bash
mvn -f /Users/rahulursnr/Converio/java/pom.xml test
```

### Step 4 — Close with Hybrid Architecture & Viva Highlights (1 min)
* Summarize why **hybrid migration** (Java 21 core engines + preserved C# Avalonia UI & native engines over NDJSON stdio) delivers real-world reliability, zero-network security, and full feature parity without throwing away 40+ production format backends.

---

## 8. Quick Viva Q&A Cheat Sheet

| Likely Evaluator Question | Crisp Answer |
| :--- | :--- |
| **Why a Java 21 + C# hybrid instead of rewriting the whole app in Java?** | Rewriting Avalonia UI, macOS/Windows/Linux OS hooks, and 40+ native codecs would take years and lose parity. Choosing clean boundaries (graph route planning + ImageIO/Jackson conversion over versioned NDJSON stdio) delivers deep Java 21 OOP/DSA/concurrency contributions while preserving 100% of production features. |
| **Why NDJSON over stdin/stdout instead of an HTTP/REST server?** | Localhost HTTP opens a TCP socket and breaks Converio's strict zero-network security invariant (`CleanNoNetworkTests`). NDJSON over anonymous OS pipes requires zero ports, zero network permissions, and supports streaming progress frames and cooperative cancellation. |
| **How does your Java engine handle backpressure and cancellation?** | `BoundedConversionExecutor` combines a bounded `ArrayBlockingQueue`, a `Semaphore` concurrency gate, and a `ConcurrentHashMap<String, Future<?>>` so overloaded requests fail fast (`ENGINE_OVERLOADED`) and `cancel` interrupts the exact worker thread cleanly. |
| **How did you guarantee route parity between Java and C#?** | `HybridJavaEngineGraphParityTests` runs all **795** live format pairs through both the C# `RoutePlanner` and `converio-planner.jar` and asserts bit-for-bit identical step lists and costs. |
| **How does the app run on a machine without Java installed?** | `build/package-macos-converio.sh` runs `jlink` to bundle a custom trimmed `47 MB` Java 21 LTS runtime inside `/Applications/Converio.app/Contents/Resources/java-runtime` and verifies conversion with `env -i PATH=/usr/bin:/bin`. |

---

*Additional Deep-Dive Documentation in [`docs/`](.):*
* [CONVERIO-ARCHITECTURE.md](CONVERIO-ARCHITECTURE.md) · [UML-CLASS-DIAGRAMS.md](UML-CLASS-DIAGRAMS.md) · [JAVA-OOP-AND-DSA.md](JAVA-OOP-AND-DSA.md) · [FEATURE-PARITY-MATRIX.md](FEATURE-PARITY-MATRIX.md) · [TEST-REPORT.md](TEST-REPORT.md) · [VIVA-PREPARATION.md](VIVA-PREPARATION.md)
