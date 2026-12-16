# Converio — Feature Parity & Ownership Matrix

Converio is a clean, academic-ready **Java 21 LTS + .NET 10 (C#)** hybrid fork of upstream **`KnifeLemon/Filee` `v2.7.0`** (`f0baf7005`, MIT License). All 3,766 upstream commits, `LICENSE`, and `THIRD-PARTY-NOTICES.md` are preserved intact.

---

## 1. Feature Parity & Engine Ownership

| Feature / Domain | Upstream `Filee v2.7.0` | Converio Hybrid (`converio-java`) | Primary Engine | Status |
|---|---|---|---|---|
| **Desktop UI & Radial Donut Menu** | Avalonia 12.1.4 Skia custom donut, front/back flip, group sub-rings, live progress ring, toast notifications, 24 languages | Identical UI/UX, animations, layout, and radial interactions; rebranded to Converio with upstream GitHub/Sponsor buttons removed | C# Avalonia 12 (`Filee.App`) | **100% Parity** |
| **Conversion Route Planning** | In-process C# `RoutePlanner` (multi-hop Dijkstra, max 3 hops, 14 route flags, envelopes) | Extracted to **Java 21 `converio-planner`** (`RoutePlannerEngine` + LRU cache) behind `IRoutePlanBackend` over zero-network NDJSON stdio IPC | **Original Java 21** (`java/converio-planner`) | **100% Bit-for-Bit Parity** (795/795 live queries verified) |
| **Raster Images (`png`, `jpg`, `bmp`, `gif`, `tiff`, `webp` read)** | ImageMagick (`Magick.NET`) | Routed natively to **Java 21 `converio-engine`** (`ImageIoConverter` + TwelveMonkeys ImageIO + Strategy pipeline for rotation/flip/resize/grayscale/quality/alpha flattening) directly from the Radial Menu & CLI | **Original Java 21** (`java/converio-engine`) | **Verified** |
| **Structured Data (`json ↔ yaml ↔ xml ↔ csv`)** | C# `DataConverter` (`YamlDotNet`) | Routed natively to **Java 21 `converio-engine`** (`StructuredDataConverter` + Jackson codecs + `StructuredDataTreeProcessor` recursive depth guard, metrics, flattening) | **Original Java 21** (`java/converio-engine`) | **Verified** |
| **Advanced Image Tools & Extra Image Formats** (`webp` write, `heic`, `avif`, `jxl`, `ico`, `psd`, RAW, Crop, Hide, Annotate, Backdrop, Clean Scan, Size Limits, Strip Metadata, Animated GIF, Multi-Page TIFF) | ImageMagick (`Magick.NET`) + SkiaSharp | Automatically routed to or transparently delegated to preserved C# `MagickImageConverter` — zero broken radial tools | Preserved C# (`Filee.Engines`) | **100% Parity** |
| **PDF Workflows** (`PDF → PNG/JPG/TIFF/TXT/DOCX/HWPX`, Multi-PDF Merge, Watermark, Password, PDF/A) | PDFium, PdfPig, PDFsharp, Ghostscript, DocxWriter, HwpxWriter | Preserved & verified end-to-end on macOS (PDF→PNG/JPG/TIFF/TXT/DOCX/HWPX + Merge) | Preserved C# + Ghostscript | **100% Parity** |
| **Office & Korean Documents** (`DOCX`, `XLSX`, `PPTX`, `ODS`, `HWP`, `HWPX`, `MD`, `HTML`, `TXT`) | `rhwp`, `Unhwp`, `HwpxWriter`, `DocxWriter`, `Markdown`, `Pandoc`, `LibreOffice` | Preserved & verified end-to-end (including `LibreOffice 26.8.3.1`, `Pandoc 3.14`, `rhwp v0.8.7`) | Preserved C# + Bundled/System | **100% Parity** |
| **Archives & Disk Images** (`ZIP`, `7Z`, `TAR`, `ISO9660/UDF`) | `7-Zip`, `SharpCompress`, `DiscUtils` | Preserved & verified (`Folder → ZIP → 7Z` & `Folder → ISO`) | Preserved C# + Bundled `7-Zip 25.01` | **100% Parity** |
| **Audio & Video Media** (`MP4`, `MKV`, `WAV`, `MP3`, `GIF` clip, frame extraction) | `FFmpeg` | Preserved & verified (`WAV → MP3`, `MP4 → GIF / PNG`) | Preserved C# + System `FFmpeg` | **100% Parity** |
| **OCR & Metadata** | `Tesseract`, Apple Vision, `ExifTool` | Preserved (`Tesseract 5.5.5`, `ExifTool 13.68` active) | Preserved C# + System | **100% Parity** |
| **Offline / Zero-Network Security Invariant** | IL-walking `CleanNoNetworkTests` forbids `System.Net.*` in `Filee.Core` & `Filee.Engines` | Strictly preserved via local stdin/stdout NDJSON IPC (zero sockets/HTTP) | Hybrid C# + Java 21 | **100% Preserved** |
| **macOS OS Integration** | `.app` bundle, Finder `NSServices`, `LaunchAgent`, CLI | Self-contained `/Applications/Converio.app` (`342 MB`) bundling **both** `.NET 10` AND a custom `47 MB` `jlink` **Java 21 LTS runtime** (`Contents/Resources/java-runtime`), Finder `Convert with Converio`, `LaunchAgent`, and `converio` CLI on `PATH` | Native macOS + `jlink` | **Verified** |
| **Upstream Auto-Updates** | Downloads/overwrites from `KnifeLemon/Filee` releases | **Safely Disabled** (`ConverioDisableUpstreamUpdates=true`, `CheckForUpdates=false`) so upstream Filee releases cannot overwrite Converio | Converio Safeguard | **Verified** |

---

## 2. Clear Attribution Boundary

- **Original Converio Java 21 & Hybrid Contributions:**
  - `java/pom.xml` (Maven multi-module reactor)
  - `java/converio-planner/` (Java 21 route planning engine, LRU graph cache, NDJSON stdio server, JUnit 5 tests)
  - `java/converio-engine/` (modular Java 21 ImageIO + Jackson conversion engine, Strategy/Factory/Template Method/Registry patterns, `HashMap`/`HashSet` + `ReentrantReadWriteLock` registry, `StructuredDataTreeProcessor` recursion, `BoundedConversionExecutor` `ArrayBlockingQueue`/`Semaphore`/`ConcurrentHashMap`/`ConcurrentLinkedDeque`, streaming NDJSON protocol v1, 25 JUnit 5 tests)
  - `src/Converio.Core/Conversion/IRoutePlanBackend.cs` & `JavaRoutePlanBackend.cs`
  - `src/Converio.Engines/Java/JavaEngineConverter.cs` (async pooled subprocess bridge, streaming progress, cancellation, timeouts, structured errors, bundled `jlink` runtime discovery, transparent C# fallback)
  - `build/package-macos-converio.sh` & `build/verify-converio-hybrid.sh`
  - `tests/Converio.Core.Tests/HybridJavaPlannerTests.cs`, `tests/Converio.Engines.Tests/HybridJavaEngineGraphParityTests.cs`, `tests/Converio.Engines.Tests/JavaEngineConverterTests.cs`, `tests/Converio.App.Tests/ConverioRebrandAndUpdaterTests.cs`
  - Complete academic documentation in `docs/`.
- **Preserved Upstream Attribution:**
  - Original Filee application, Avalonia UI, 50 C#/native engine adapters, platform integrations, `LICENSE` (MIT — Copyright (c) 2026 Myeonggu Kim / KnifeLemon and contributors), and `THIRD-PARTY-NOTICES.md` remain preserved and credited.
