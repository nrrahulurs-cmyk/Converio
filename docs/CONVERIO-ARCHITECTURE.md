# Converio — Reverse-Engineered Architecture & Java+C# Hybrid Migration Boundary

> **Upstream Authority:** `KnifeLemon/Filee` `v2.7.0` (`f0baf7005942592fd6ee27da9f431bbb85c919d0`, MIT License)  
> **Target Branch:** `converio-java`  
> **Target Stack:** Hybrid **.NET 10 (C#)** UI & Legacy Engine Plane + **Java 21 LTS (Maven)** Route Planning (`java/converio-planner`) & Modular File Conversion Engine (`java/converio-engine`)

---

## 1. Executive Summary

Filee (`v2.7.0`) is a 240,407-LOC cross-platform desktop and CLI file converter built on .NET 10 and Avalonia UI 12.1.4. A full rewrite of its 60.6 KLOC Avalonia UI, 143.4 KLOC engine ecosystem (50 registered converters / 7,722 production edges across 24 .NET/native NuGet packages), or 5.1 KLOC OS integration layers into Java would destroy parity and carry massive maintenance risk without architectural gain.

Reverse-engineering the complete dependency graph and conversion lifecycle reveals a **single, razor-thin, high-leverage control-plane nexus**: **`Filee.Core.Conversion.RoutePlanner`** (373 LOC, zero UI/IO/OS dependencies). Every conversion decision in both the Desktop App (`RadialViewModel`, `PresetAvailability`, `WindowService`, `JobQueue`) and the CLI (`filee convert`, `filee formats`, `filee watch`) flows through `ConverterCatalog.CreatePlanner()`.

**Converio's hybrid architecture** extracts this deterministic multi-hop Dijkstra graph-planning engine into an independent **Java 21 LTS + Maven** module (`java/converio-planner`) communicating with .NET 10 over **zero-network, line-delimited JSON (NDJSON) stdio IPC** via a minimal strategy seam (`IRoutePlanBackend`) in `Filee.Core`:

- **0.15% of total LOC migrated** (`373 / 240,407 LOC`), yet **100% of conversion routing decisions** across GUI and CLI can execute on the JVM.
- **100% functional preservation:** zero breaking changes to existing UI, 341 formats, 165 presets, 49 engines, native OS hooks, or unit/integration tests.
- **Zero-network privacy invariant preserved:** stdio IPC avoids `System.Net.*` sockets/HTTP completely, passing Filee's IL-walking `CleanNoNetworkTests` security invariant.

---

## 2. Reverse-Engineered Source Architecture & Dependency Graph

### 2.1 Quantitative Codebase Inventory

| Project | `.cs` Files | C# LOC | `.axaml` | Project Dependencies | External NuGet / Native Weight |
|---|---:|---:|---:|---|---|
| `Filee.Core` | 100 | 23,138 | 0 | *None* | `Microsoft.Extensions.Logging.Abstractions` only |
| `Filee.Engines` | 448 | 143,361 | 0 | `Filee.Core` | 24 NuGet libs (Magick.NET, PDFsharp, PDFtoImage/PDFium, PdfPig, SkiaSharp, Svg.Skia, Unhwp, ACadSharp, SharpGLTF, DiscUtils, MsgReader, MimeKitLite, SharpCompress, Markdig, etc.) |
| `Filee.App` | 238 | 60,645 | 63 | `Core`, `Engines`, `Platform.{Win,Linux,MacOS}` | Avalonia 12.1.4, CommunityToolkit.Mvvm, SharpHook, QRCoder, Markdig |
| `Filee.Cli` | 8 | 1,930 | 0 | `Core`, `Engines`, `Platform.{Win,Linux,MacOS}` | *None* (inherits transitive) |
| `Filee.Platform.Windows` | 16 | 2,436 | 0 | `Filee.Core` | 37 Win32/COM/Shell P/Invokes |
| `Filee.Platform.MacOS` | 8 | 1,635 | 0 | `Filee.Core` | AppKit/CoreGraphics/LaunchAgent ObjC runtime FFI + `osascript`/`open`/`pbs` |
| `Filee.Platform.Linux` | 10 | 1,073 | 0 | `Filee.Core` | X11/Wayland/Freedesktop/Thunar/Nautilus/Dolphin/GNOME Shell bridges |
| `Filee.Setup` | 35 | 6,189 | 4 | `Filee.Platform.Windows` | Avalonia, SharpCompress (Windows self-extracting installer) |
| **Total (`src/`)** | **863** | **240,407** | **67** | | |

### 2.2 Project Dependency Graph (with Hybrid Seam)

```mermaid
graph TD
    App["Filee.App (Avalonia 12 UI, 60.6 KLOC)"]
    Cli["Filee.Cli (CLI Runner, 1.9 KLOC)"]
    Setup["Filee.Setup (Win Installer, 6.2 KLOC)"]
    Engines["Filee.Engines (49 Converters, 143.4 KLOC)"]
    PWin["Filee.Platform.Windows (2.4 KLOC)"]
    PMac["Filee.Platform.MacOS (1.6 KLOC)"]
    PLin["Filee.Platform.Linux (1.1 KLOC)"]
    Core["Filee.Core (Domain & Orchestration, 23.1 KLOC)"]
    Seam["IRoutePlanBackend Seam (Filee.Core)"]
    JavaPlanner["java/converio-planner (Java 21 LTS + Maven)"]

    App --> Core
    App --> Engines
    App --> PWin
    App --> PMac
    App --> PLin

    Cli --> Core
    Cli --> Engines
    Cli --> PWin
    Cli --> PMac
    Cli --> PLin

    Setup --> PWin
    Engines --> Core
    PWin --> Core
    PMac --> Core
    PLin --> Core

    Core --> Seam
    Seam -. "NDJSON stdio IPC (zero-network)" .-> JavaPlanner
```

---

## 3. Complete Conversion Lifecycle

Both `AppHost` (`src/Converio.App/Services/AppHost.cs`) and `CliHost` (`src/Converio.Cli/CliHost.cs`) construct the same core runtime pipeline: `UserDataStore` → `EngineEnvironment` → `EngineRegistry.CreateAll` → `ConverterCatalog` → `JobQueue`.

```mermaid
sequenceDiagram
    participant User as User / OS Shell / Watch Folder / CLI
    participant Trigger as TriggerService & RadialController (or Cli)
    participant Catalog as ConverterCatalog
    participant Planner as RoutePlanner (IRoutePlanBackend -> Java 21)
    participant Queue as JobQueue
    participant Engine as Filee.Engines (IConverter)
    participant FS as OutputPathResolver & IPlatformServices

    User->>Trigger: Drag+Modifier / Shortcut / Context Menu / CLI convert
    Trigger->>Catalog: CreatePlanner() / CreatePlanner(assumeInstalled)
    Catalog-->>Trigger: RoutePlanner (snapshot of available converter edges)
    Trigger->>Planner: Plan(from, to, flags...) [Availability & UI Slice Gating]
    Planner-->>Trigger: Route? (steps, converter IDs, costs, flags)
    User->>Trigger: Drop / Click Slice / Run Command
    Trigger->>Queue: Enqueue(files, preset, fetcher?, askPassword?)
    opt WebDrop / Browser Drag
        Queue->>Queue: ISourceFetcher.FetchAsync() (2 GB cap, LocalNetwork SSRF guard)
    end
    Queue->>Planner: Plan / PlanThrough (envelopes) / Plan(shaping: true)
    Planner-->>Queue: Ordered RouteStep[1..3]
    loop Each RouteStep (respecting per-engine MaxParallelism & ImageMemoryGate)
        Queue->>Engine: ConvertAsync(ConversionStep, progress, ct)
        Engine-->>Queue: Output paths (work folder or allocated final path)
    end
    opt Finishing & Post-Processing
        Queue->>Engine: IPdfFinisher (watermark/numbers/password) & IPdfArchiver (PDF/A)
        Queue->>FS: Copy Mark-of-the-Web (Windows) / MoveToTrash (ReplaceOriginal)
    end
    Queue-->>Trigger: JobUpdated / JobFinished -> Progress Ring / Toast / History / JSON
```

### Key Lifecycle Invariants
1. **Atomic Path Reservation:** `OutputPathResolver` reserves candidate paths per job so concurrent files never collide; failed or cancelled jobs delete only paths they exclusively created.
2. **Envelope Unwrapping (`IEnvelopeOpener`):** Signed `.p7m`, `.bak`, `.wbk`, and `.m3u8` files probe their inner format and call `RoutePlanner.PlanThrough(from, innerFormat, target, ...)`.
3. **Complex-Script Shaping Fallback (`ITextShapingCheck`):** If a planned route uses an `Unshaped` edge (e.g., `rhwp` on Arabic/Indic text), `JobQueue` detects shaping requirements and re-plans with `shaping: true` (routing to LibreOffice/WeasyPrint instead).
4. **Memory & Concurrency Governance:** `ImageMemoryGate` reads physical memory via `IPlatformServices.ReadPhysicalMemory()` and throttles high-megapixel jobs alongside per-converter `MaxParallelism`.

---

## 4. UI Interaction Architecture

`Filee.App` uses **Avalonia 12.1.4** with `CommunityToolkit.Mvvm` and compiled bindings:

- **Input Trigger Pipeline (`Services/Triggers/`):** `SharpHook` (`QueuedGlobalHook`) feeds raw global pointer/key events into `GestureDetector` (pure testable state machine). On GNOME Wayland, `GnomePointerBridge` reads pointer state from a private Unix socket.
- **Custom-Drawn Radial Donut (`Controls/DonutMenu.cs`, `DonutGeometry.cs`, `SliceLabelLayout.cs`):**
  - Rendered directly via Skia without child controls for sub-frame responsiveness.
  - Supports **Drag Mode** (transparent, topmost, non-activating `RadialWindow`) and **Click Mode** (keyboard shortcut, Finder/Explorer menu, Home drop zone).
  - Supports **Front/Back Face Flipping** (`Tab` or mouse wheel, 200 ms 3D Y-axis animation), **Group Sub-Rings** (up to 6 non-group members), and **In-Place Progress Ring** handing off to `ToastWindow` after `ProgressRingSeconds` (default 5 s).
- **15+ Interactive Tool & Dialog Windows (`Views/` + `ViewModels/`):**
  - Image & PDF tools: `CropOverlayWindow`, `AnnotateWindow` (Skia/HarfBuzz custom draw), `HideWindow` (Pixelate/Blur + Clean PII redaction), `BackgroundWindow`, `ImageEditWindow`, `RawDevelopWindow`, `UpscaleWindow`, `PdfPageEditorWindow`, `PdfSignWindow`.
  - Media, Metadata & Document tools: `ClipWindow` (video trim/crop/music), `MergeOrderWindow`, `MetadataWindow` (ExifTool virtualized editor), `SpreadsheetPrintStudioWindow`, `RenameToolWindow`.
  - Sharing & Ecosystem: `PresetGalleryWindow`, `FileeConnectWindow` + `FileeConnectQrWindow` (embedded local Kestrel HTTP/WebSocket LAN file/note transfer), `MainWindow` (Settings pages + Home drop zone + History).
- **Single-Instance IPC (`SingleInstance`):** Named pipe / Unix domain socket forwards `--convert`, `--clean`, `--settings`, and `--quit` launches from OS context menus and installers to the running instance.

---

## 5. Native OS Integration Matrix

All OS-specific capabilities live behind `Filee.Core.Platform.IPlatformServices` (implemented per OS with zero leaks into `Filee.Core`):

| Capability | Windows (`Filee.Platform.Windows`) | macOS (`Filee.Platform.MacOS`) | Linux (`Filee.Platform.Linux`) |
|---|---|---|---|
| **Global Input Hook** | SharpHook (`uiohook.dll`) | SharpHook (`libuiohook.dylib`) + `CGEventSource` modifier fallback (`NativeMethods`) | SharpHook (`libuiohook-xrecord`/`x11`/`wayland`) + GNOME Shell Unix socket |
| **Window / Focus / Topmost** | Win32 `user32.dll`, `dwmapi.dll` (`WindowBackdrop`) | AppKit / CoreGraphics ObjC runtime (`TakeKeyWindow`, `ReleaseKeyWindow`, `RaiseTopmost`) | X11 (`X11WindowSystem`), KWin script / Hyprland rules |
| **File Manager Selection** | COM Shell (`DesktopShellView`, `ExplorerTabs`) | JXA (`osascript -l JavaScript` querying `com.apple.finder`) | File-manager context scripts (Thunar/Nautilus/Nemo/Dolphin/Flea) |
| **Context Menu Integration** | Classic registry verb + SendTo + Windows 11 sparse MSIX `FileeExplorerMenu.dll` (Zig/C) | Finder Services (`MacOSServicesProvider`, `defaults write pbs`) | Per-manager desktop actions & custom scripts (`LinuxDesktopIntegration`) |
| **Trash / Recycle Bin** | `IFileOperation` COM sink (`RecycleBin`, refuses permanent delete) | `NSFileManager` Trash via ObjC FFI (`NativeMethods.MoveToTrash`) | Freedesktop Trash spec (`FreedesktopTrash`) |
| **Startup / Auto-Update** | Registry Run key + Authenticode (`wintrust.dll`) + `Filee.Setup` | Per-user `LaunchAgent` plist + `codesign --verify` + `install.sh` | XDG autostart `.desktop` + `install.sh --upgrade` |
| **Clipboard & Shortcuts** | Win32 clipboard + `.lnk` (`ShellLinks`) | `NSPasteboard` (`MacOSClipboard`, `PasteboardPaths`) + Finder alias (`MacOSAlias`) | X11/Wayland clipboard |

---

## 6. Engine Contracts & Capability Graph

`Filee.Core/Conversion/IConverter.cs` defines the core conversion contract plus 14 optional capability interfaces implemented selectively across 49 converters in `Filee.Engines`:

| Contract Interface | Purpose | Primary Implementations |
|---|---|---|
| `IConverter` | `Id`, `DisplayName`, `MaxParallelism`, `Edges`, `GetStatus()`, `ConvertAsync(...)` | All 49 converters in `EngineRegistry.CreateAll` |
| `IImageTransformer` | Rotation, flip, resize, crop, annotate, backdrop | `MagickImageConverter`, `PdfSharpConverter`, `PdfiumConverter`, `VectorConverter`, `GhostscriptConverter`, `CadConverter`, `IcnsConverter`, `ModelConverter`, `GcodeConverter`, `WicImageConverter` |
| `IEnvelopeOpener` | Probes inner format for `RoutePlanner.PlanThrough` | `P7mConverter`, `BackupConverter`, `WordBackupConverter`, `HlsPlaylistConverter` |
| `IPdfMerger` / `IPdfFinisher` | PDF merge (bookmarks/AcroForms) & watermarks/passwords | `PdfSharpConverter` |
| `IPdfArchiver` | PDF/A archival conversion | `GhostscriptConverter` |
| `ITiffMerger` / `IImageJoiner` / `IRasterBandStacker` / `IMemoryEstimator` | Multi-page TIFF, stitched images, band stacking, RAM estimation | `MagickImageConverter` |
| `IFileCombiner` | Multi-file archive packing (`Compress into one archive`) | `ArchiveConverter` (`7-Zip` / `SharpCompress`) |
| `IMediaJoiner` / `IAudioCopyTarget` | Video/audio/slideshow join & stream-copy codec targeting | `FfmpegConverter` |
| `ITextShapingCheck` | Detects complex scripts requiring shaped fallback | `RhwpConverter` |
| `IOcrProvider` | Word-box OCR for Clean PII redaction | `WindowsOcr`, Apple `VisionConverter`, `TesseractConverter` |

### Bundled vs. Optional External Engines
- **Built-in (.NET / NuGet native):** ImageMagick (`Magick.NET`), PDFsharp, PDFium (`PDFtoImage`), PdfPig, SkiaSharp, Svg.Skia, Unhwp, DiscUtils (ISO9660/UDF), Markdig, ExcelDataReader, ACadSharp, SharpGLTF, MimeKitLite, MsgReader, SharpCompress, Apple Vision (macOS), Windows OCR/WIC (Windows).
- **Bundled CLI binaries (`engines/`):** `rhwp` (`v0.8.7`), `7-Zip` (`25.01` / `26.06`).
- **Optional downloadable / system engines:** LibreOffice (+ H2Orestart + Temurin JRE on Windows), Pandoc, Ghostscript, FFmpeg, Calibre, WeasyPrint, Tesseract OCR, whisper.cpp, upscayl-bin, ExifTool.

---

## 7. Migration Boundary Trade-Off Analysis

| Candidate Boundary | Scope (LOC) | Preserves 100% Features? | Offline / Security Impact | Academic Value & Risk | Decision |
|---|---:|---|---|---|---|
| **A. Avalonia Desktop UI (`Filee.App`)** | 60,645 | No (high UX/Skia/window regression risk) | Neutral | Massive rewrite; violates minimal boundary | Rejected |
| **B. Conversion Engines (`Filee.Engines`)** | 143,361 | No (24 specialized .NET native libs) | High native FFI risk | Full rewrite; impractical | Rejected |
| **C. OS Platform Bridges (`Filee.Platform.*`)** | 5,144 | Risky (Win32 COM / ObjC / X11) | Neutral | High platform fragility, low domain clarity | Rejected |
| **D. Leaf Utility (e.g. `PageRange` only)** | ~300 | Yes | Clean | Too trivial; not on the central control plane | Rejected |
| **E. Conversion Route Planning Engine (`RoutePlanner`)** | **373** | **Yes (100% preserved)** | **Zero-network stdio IPC passes `CleanNoNetworkTests`** | **Optimal: pure graph-algorithmic control plane invoked by both GUI & CLI; formally verifiable via differential testing** | **Selected** |

---

## 8. Selected Hybrid Architecture: Java 21 Route Planning Engine

### 8.1 Architectural Seam (`Filee.Core`)

1. **`IRoutePlanBackend` (`src/Converio.Core/Conversion/IRoutePlanBackend.cs`):**
   - Pure DTO contract: `RouteGraphSnapshot`, `RouteEdgeSpec`, `RoutePlanQuery`, `RoutePlanThroughQuery`, `RoutePlanResult`, `RoutePlanStepResult`.
   - Each edge carries `ConverterIndex` (exact index into the caller's converter list) plus `ConverterId`, guaranteeing exact `IConverter` reference preservation upon result rehydration.
2. **`RoutePlanner` (`src/Converio.Core/Conversion/RoutePlanner.cs`):**
   - Backward-compatible constructor: `RoutePlanner(IEnumerable<IConverter> converters, Func<IConverter, int>? priorityPenalty = null, IRoutePlanBackend? backend = null)`.
   - When `backend` is null, checks `RoutePlannerBackendRegistry.Default` (configured automatically when `CONVERIO_JAVA_PLANNER=1` or `strict` is set in the environment).
   - Default behavior with env var unset remains 100% in-process C# (zero latency overhead, zero impact on upstream tests).
3. **`JavaRoutePlanBackend` (`src/Converio.Core/Conversion/JavaRoutePlanBackend.cs`):**
   - Manages a persistent warm Java 21 child process (`java -jar converio-planner.jar --stdio`) using `System.Diagnostics.Process` stdin/stdout (**zero `System.Net.*` usage**).
   - **Graph Snapshot Caching:** Computes a stable SHA-256 `graphId` per `RouteGraphSnapshot` and uploads the edge table once via `loadGraph`, so subsequent `plan` / `planThrough` queries transmit only ~150-byte JSON lines (<1 ms round-trip once warm).
   - Supports `strict` mode (`CONVERIO_JAVA_PLANNER=strict`, throws on IPC error for CI/verification) and resilient mode (`CONVERIO_JAVA_PLANNER=1`, logs and falls back to in-process if Java/JAR is unavailable).

### 8.2 Java 21 LTS + Maven Module (`java/converio-planner/`)

- **Build:** Maven 3.x targeting `<maven.compiler.release>21</maven.compiler.release>`, shaded runnable JAR at `java/converio-planner/target/converio-planner.jar`.
- **Packages:**
  - `dev.converio.planner.model` — Immutable Java 21 `record` DTOs matching the C# IPC contract.
  - `dev.converio.planner.engine.RoutePlannerEngine` — Clean-room Java 21 implementation of bounded multi-hop Dijkstra (`MaxSteps = 3`, `(cost, hops, order)` priority ordering, `ImageSourcesOnly`, `NotForImageSources`, `DirectOnly`, `Unshaped`, `Sources`, OCR + `ocrThrough`, Translate + e-book/self-translate, Caption + Translate, Upscale + PNG fallback, Metadata, FrameSequence/MotionPhoto/LivePhoto, and Envelope `PlanThrough`).
  - `dev.converio.planner.ipc.StdioPlannerServer` — Line-delimited JSON protocol (`ping`, `loadGraph`, `plan`, `planThrough`, `shutdown`) with bounded LRU graph cache.

### 8.3 NDJSON Stdio IPC Protocol (`v1`)

Each request and response is a single UTF-8 JSON line terminated by `\n`:

- **Health check:**
  - `-> {"op":"ping"}`
  - `<- {"ok":true,"protocolVersion":1,"engine":"converio-java-planner","javaVersion":"21.0.12.1"}`
- **Register graph snapshot (cached by `graphId`):**
  - `-> {"op":"loadGraph","graphId":"<sha256>","imageFormats":["png","jpg",...],"edges":[...]}`
  - `<- {"ok":true,"graphId":"<sha256>","edgeCount":3214}`
- **Plan route:**
  - `-> {"op":"plan","graphId":"<sha256>","from":"docx","to":"png","frames":false,"shaping":false,"motionPhoto":false,"livePhoto":false,"ocr":false,"caption":false,"translate":false,"metadata":false,"upscale":false,"ocrThrough":null}`
  - `<- {"ok":true,"found":true,"route":{"cost":20,"steps":[{"converterIndex":10,"converterId":"hwpx-writer","from":"docx","to":"hwpx",...},...]}}`
- **Plan envelope route:**
  - `-> {"op":"planThrough","graphId":"<sha256>","from":"p7m","through":"pdf","to":"png",...,"reprocess":false}`
  - `<- {"ok":true,"found":true,"route":{...}}`

---

## 9. Parity & Verification Obligation Ledger

All obligations are verified end-to-end via the single reproducible command `./build/verify-converio-hybrid.sh`:

- [x] **OBL-01:** Preserve upstream git history (3,766 commits), `LICENSE`, and `THIRD-PARTY-NOTICES.md` intact on `converio-java`.
- [x] **OBL-02:** Maintain 100% source & binary compatibility for `Filee.Core.Conversion.RoutePlanner` and `ConverterCatalog`, with `AppDomain.CurrentDomain.ProcessExit` graceful JVM shutdown (`0` orphaned processes verified) and `dotnet format --verify-no-changes` compliance.
- [x] **OBL-03:** Enforce zero-network IPC (no `System.Net.*` references in `Filee.Core`), verified by `CleanNoNetworkTests` (**2/2 passed**).
- [x] **OBL-04:** Build `java/converio-planner` cleanly with Java 21 LTS (`21.0.12.1`) + Maven (`3.10.0`) and pass all JUnit 5 tests (`mvn -f java/converio-planner/pom.xml test package` — **BUILD SUCCESS**, `converio-planner.jar` packaged).
- [x] **OBL-05:** Verify synthetic + live production-graph differential parity:
  - `Filee.Core.Tests` + `HybridJavaPlannerTests`: **2,519 passed, 0 failed** (all 25 routing mode/guard combinations + envelope `PlanThrough`).
  - `HybridJavaEngineGraphParityTests` (live production graph): **50 converters, 7,722 edges, 795 differential queries (429 valid routes)** — **100% bit-for-bit identical** between C# .NET 10 and Java 21 LTS, `total = 439 ms`, **`avg = 0.553 ms/query`**.
- [x] **OBL-06:** Verify full `Filee.Cli.Tests` (**202 passed, 0 failed, 2 skipped, 17 s**), live multi-engine `filee-cli` conversions (`TXT → HWPX → HWP → PDF → PNG → WEBP`), and live Avalonia Desktop App (`Filee`) lifecycle (startup + second-instance handover + clean `--quit`) all under `CONVERIO_JAVA_PLANNER=strict` on macOS `arm64`, plus `Filee.Platform.Tests` (**136 passed, 0 failed**).

---

## 10. Modular Java 21 File Conversion Engine (`java/converio-engine`)

Building on the same zero-network NDJSON stdio IPC pattern and unified under the Maven multi-module reactor [`java/pom.xml`](../java/pom.xml), Converio adds a modular Java 21 conversion engine (`java/converio-engine/target/converio-engine.jar`) paired with an opt-in C# adapter (`Filee.Engines.Java.JavaEngineConverter`, enabled via `CONVERIO_JAVA_ENGINE=1|strict`):

- **Genuine Open-Source Conversions:**
  - **Images (`ImageIoConverter`):** Java `ImageIO` + TwelveMonkeys ImageIO (`3.12.0`) supporting reads from `png`, `jpg`/`jpeg`, `bmp`, `gif`, `tiff`/`tif`, `webp` and writes to `png`, `jpg`, `bmp`, `gif`, `tiff`, with alpha flattening onto background RGB, JPEG quality, aspect-preserving bicubic resizing, and grayscale conversion.
  - **Structured Data (`StructuredDataConverter` + `JsonCodec`/`YamlCodec`/`XmlCodec`/`CsvCodec`):** Bidirectional `json ↔ yaml ↔ xml ↔ csv` using Jackson (`2.18.2`) with deterministic Java 21 `SequencedSet` CSV headers, nested-object dot-notation flattening, and XML collection wrapping/unwrapping.
- **OOP & Language Architecture:** `FormatConverter<O extends ConversionOptions>` generic SPI, `AbstractFormatConverter<O>` Template Method base class (atomic NIO staging + SHA-256 `DigestInputStream`), Java 21 `sealed interface ConversionOptions`, `FormatId` encapsulated value object, `ConverterRegistry` polymorphic dispatch, and checked `ConverioException` hierarchy with machine-readable `ErrorCode`.
- **Versioned JSON Protocol (`v1`) & CLI:** Supports `--stdio` (`ping`, `capabilities`, `convert`, `shutdown` with `protocolVersion = 1` enforcement), `--version`, `--capabilities`, and single-shot `convert`.
- **Preservation of Existing Engines:** All 50 existing C# converters remain registered and active for all unsupported formats (e.g., `txt→hwpx`, `pdf→png`, `png→webp`, media, archives, OCR). By default (`CONVERIO_JAVA_ENGINE` unset), `JavaEngineConverter` reports unavailable so upstream behavior is 100% preserved. See [`java/converio-engine/README.md`](../java/converio-engine/README.md) for full details.
