# Converio — Comprehensive Test & Verification Report

**Target Platform:** macOS `27.0 arm64` (Apple Silicon)  
**Branch:** `converio-java` (upstream baseline `KnifeLemon/Filee v2.7.0`, commit `f0baf7005`)  
**Toolchains:** Java `21.0.12.1` LTS (`jlink` custom runtime `47 MB`), Apache Maven `3.10.0`, .NET SDK `10.0.405`, LibreOffice `26.8.3.1`, FFmpeg, Pandoc `3.14`, Ghostscript `10.08.1`, Tesseract `5.5.5`, ExifTool `13.68`, `rhwp v0.8.7`, `7-Zip 25.01`

---

## 1. Automated Test Suite Summary

| Suite / Layer | Command / Scope | Passed | Failed | Skipped | Notes |
|---|---|---:|---:|---:|---|
| **Java 21 Route Planner (JUnit 5)** | `mvn -f java/pom.xml test` (`converio-planner`) | **4** | **0** | 0 | Multi-hop Dijkstra, guards, envelopes, NDJSON protocol v1 |
| **Java 21 Conversion Engine (JUnit 5)** | `mvn -f java/pom.xml test` (`converio-engine`) | **25** | **0** | 0 | ImageIO (8), StructuredData (3), Protocol & Streaming (3), Registry HashMap/HashSet/RWLock (2), Recursive Tree Processor (3), Bounded Queue & Concurrency (4), Factory & Strategy Patterns (2) |
| **Core + Synthetic Differential Parity (`Filee.Core.Tests`)** | `dotnet test tests/Converio.Core.Tests` + Case-sensitive APFS DMG | **2,521** | **0** | 4 | 2,519 on default APFS + 2 case-sensitive APFS tests passed; 4 skipped are Windows NTFS Mark-of-the-Web tests |
| **Engines Parity, No-Network IL & Java Integration (`Filee.Engines.Tests`)** | `CleanNoNetworkTests`, `HybridJavaEngineGraphParityTests`, `JavaEngineConverterTests` | **7** | **0** | 0 | **795/795** live production graph queries 100% bit-for-bit identical (avg `0.55 ms/query`); zero `System.Net.*` IL invariant verified; streaming progress, cancellation, timeouts, skip allocator, C# fallback verified |
| **Engines LibreOffice Suite (`Filee.Engines.Tests`)** | `--filter FullyQualifiedName~LibreOffice` | **128** | 1* | 3 | *1 host `en_IN` locale number-grouping assertion (`13,50,000원` vs `1,350,000원`); 2 Windows MSI skips; 1 optional H2Orestart `.oxt` skip |
| **CLI Integration Suite (`Filee.Cli.Tests`)** | `CONVERIO_JAVA_PLANNER=strict` (default Java engine + LibreOffice) + Case-sensitive APFS DMG | **204** | **0** | 0 | **100% of CLI tests passed** (203 on default APFS + 1 case-sensitive APFS test) |
| **App Rebrand, Radial Menu → Java 21, i18n & Updater (`Filee.App.Tests`)** | `ConverioRebrandAndUpdaterTests`, `UpdateServiceTests`, `I18nKeyParityTests`, `UpdateServiceMirrorTests`, `FileeConnectTests`, `PortugueseLocalizationTests`, `SupportersTests`, `SpreadsheetPrint*` | **324** | **0** | 1 | Includes live headless Avalonia `RadialViewModel` + `JobQueue` conversions (`PNG→JPG`, `JSON→YAML` on Java 21; `PNG→WEBP` on C# Magick), zero GitHub/Sponsor UI check, 24-locale i18n parity, and 11/11 LibreOffice SpreadsheetPrint tests; 1 Windows Authenticode skip |
| **Platform Suite (`Filee.Platform.Tests`)** | `dotnet test tests/Converio.Platform.Tests` | **136** | **0** | 42 | All macOS platform tests pass; 42 skipped are strictly Linux/Windows OS tests |

---

## 2. Real End-to-End Conversion Matrix (8/8 Categories Verified)

Executed live through `filee-cli` / `converio` under `CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict`:

| # | Category | Pipeline Verified | Executing Engine | Result |
|---:|---|---|---|---|
| 1 | **Structured Data (Java 21)** | `JSON → YAML → XML → CSV → JSON` (with UTF-8 `한글`) | `converio-java` (Jackson + `StructuredDataTreeProcessor`) | **PASS** |
| 2 | **Structured Data (C# Fallback)** | `TOML → JSON` | Preserved C# `DataConverter` | **PASS** |
| 3 | **Raster Images (Java 21)** | `PNG → JPG / BMP / GIF / TIFF` + Radial presets `half-size`, `rotate-right`, `grayscale` | `converio-java` (ImageIO + TwelveMonkeys + Strategy pipeline) | **PASS** |
| 4 | **Raster Images (C# Fallback)** | `PNG → WEBP / ICO / PDF` + quality JPG | Preserved C# `MagickImageConverter` | **PASS** |
| 5 | **Documents & Korean HWP** | `MD → HTML / DOCX → PDF → PNG / TXT`; `TXT → HWPX → HWP → PDF` | `Markdown`, `Pandoc`, `DocxWriter`, `HwpxWriter`, `rhwp`, `Pdfium`, `PdfPig`, `LibreOffice` | **PASS** |
| 6 | **Spreadsheets** | `CSV → XLSX → PDF` | `SpreadsheetConverter` + `LibreOffice 26.8.3.1` | **PASS** |
| 7 | **Archives & Disk Images** | `Folder → ZIP → 7Z`; `Folder → ISO` | `7-Zip 25.01` + `DiscUtils` | **PASS** |
| 8 | **Audio & Video Media** | `WAV → MP3`; `MP4 → GIF / PNG` | `FFmpeg` | **PASS** |

---

## 3. Real PDF & macOS OS Integration Verification

- **Bundle Packaging & Runtime Isolation:** `/Applications/Converio.app` (`342 MB`) bundles self-contained `.NET 10` (`osx-arm64`) **and** a custom `47 MB` `jlink` Java 21 LTS runtime (`Contents/Resources/java-runtime`), ad-hoc signed and verified (`codesign --verify --deep --strict`).
- **Zero-Host-Runtime Proof:** Executed `env -i HOME="$HOME" PATH="/usr/bin:/bin" CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict /Applications/Converio.app/Contents/MacOS/converio-cli convert in.json --to yaml` — succeeded with no host `JAVA_HOME`, no host `java`, and no host `dotnet` on `PATH`.
- **Real PDF Workflow (`Converio-Test-Document.pdf`, PDF 1.7):** Verified `PDF → PNG` (`81 KB`), `PDF → JPG` (`60 KB`), `PDF → TIFF` (`107 KB`), `PDF → TXT` (full text match), `PDF → DOCX` (`4.3 KB`), `PDF → HWPX` (`7.7 KB`), Multi-PDF Merge (`--preset merge-pdf` → `28 KB`), and live OS `--convert` handover to the running `Converio.app` Radial Menu.
- **Process Hygiene & Legal Integrity:** `0` orphaned `converio-planner.jar`, `converio-engine.jar`, or `soffice.bin` processes; `dotnet format --verify-no-changes` clean; `LICENSE` and `THIRD-PARTY-NOTICES.md` unmodified.
