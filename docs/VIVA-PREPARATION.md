# Converio — Academic Viva & Project Defense Preparation Notes

## 1. 60-Second Elevator Pitch
> **Converio** is an offline, cross-platform desktop and CLI file conversion suite engineered as an academic **Java 21 LTS + .NET 10 (C#) hybrid** fork of open-source Filee (`v2.7.0`, MIT). Instead of performing a destructive rewrite of 240 KLOC of mature Avalonia UI and 50 native/OS engines, we reverse-engineered the architecture, migrated two high-value subsystems into modular Java 21 Maven modules — **(1) the multi-hop Dijkstra route-planning control plane (`converio-planner`)** and **(2) a genuine ImageIO + Jackson file conversion engine (`converio-engine`)** — connected over **zero-network, versioned NDJSON stdio IPC**, and packaged both with a custom `47 MB` **`jlink` Java 21 runtime** directly inside a native macOS `Converio.app` bundle.

---

## 2. Core Viva Questions & Crisp Answers

### Architecture & Hybrid Design
1. **Why build a Java + C# hybrid instead of rewriting the entire app in Java?**
   - Upstream Filee comprises `240 KLOC` of C# across 60.6 KLOC of custom Skia-drawn Avalonia radial UI, 143.4 KLOC of 50 specialized engines (24 native/NuGet libraries), and 5.1 KLOC of Win32/AppKit/X11 hooks. Rewriting all of that into Java would risk regressions with low architectural payoff. Extracting the route-planning control plane (`RoutePlanner`) and core raster-image + structured-data conversion into Java 21 preserves 100% of existing features while demonstrating clean cross-runtime boundaries.
2. **Why choose stdin/stdout NDJSON IPC instead of HTTP/REST or gRPC?**
   - Filee enforces a strict offline privacy invariant via an IL-walking unit test (`CleanNoNetworkTests`) that fails if `Filee.Core` or `Filee.Engines` references `System.Net.*`. Zero-network stdin/stdout NDJSON keeps all communication local to parent/child pipes (no open ports, no firewall prompts, no SSRF surface) and achieves **~0.55 ms/query** once the JVM is warm.
3. **How do you prevent command injection and zombie JVM processes?**
   - Subprocesses launch with `UseShellExecute = false` and `ProcessStartInfo.ArgumentList` (no shell interpolation), strict local path & `.jar` validation, async stderr draining (prevents pipe deadlocks), graceful `{"op":"shutdown"}` on `Dispose()`, `Kill(entireProcessTree: true)` on timeout/cancellation, and an `AppDomain.CurrentDomain.ProcessExit` hook. Every verification run asserts `0` orphaned JVMs.
4. **How does the Java engine coexist with the 50 existing C# engines without breaking advanced radial menu tools?**
   - `JavaEngineConverter` implements both `IConverter` (cost `8 < 10`, winning standard image and JSON/YAML/XML/CSV routes) and `IImageTransformer`. Formats Java doesn't write (`webp`, `pdf`, `heic`, `hwpx`, `toml`, `mp4`, `7z`, etc.) automatically route to existing C# engines via `RoutePlanner`. For ImageMagick-only features on Java edges (Annotations, Hide/Redaction, Crop/Backdrop, Clean Scan, Size Limits, Strip Metadata, Animated GIF, Multi-Page TIFF), `JavaEngineConverter` detects them before output allocation and delegates seamlessly to the preserved `MagickImageConverter`.

### Java OOP, Generics, Exceptions & Design Patterns
5. **Where are Abstraction and Template Method demonstrated?**
   - `AbstractFormatConverter<O extends ConversionOptions>` defines a `final convert(...)` Template Method handling edge validation, input checks, parent directory creation, atomic temp-file staging (`ATOMIC_MOVE`), SHA-256 `DigestInputStream` digesting, progress reporting, cancellation checks, and cleanup on failure. Concrete subclasses (`ImageIoConverter`, `StructuredDataConverter`) implement only `doConvert(...)`.
6. **How do you use Java 21 Sealed Interfaces and Records?**
   - `sealed interface ConversionOptions permits DefaultOptions, ImageOptions, DataOptions` defines a closed set of immutable option records whose compact constructors enforce domain invariants (e.g., `quality` in `1..100`, `rotationDegrees` multiple of 90, non-null CSV delimiter).
7. **Explain your Factory and Strategy patterns.**
   - **Factory:** `ConverterFactory`, `CodecFactory`, and `ConversionOptionsFactory` centralize object creation, default strategy wiring, and protocol-map-to-record parsing.
   - **Strategy:** `ImageTransformStrategy` decomposes image processing into composable stages (`OrientationTransformStrategy`, `ResizeTransformStrategy`, `ColorSpaceTransformStrategy`), while `StructuredDataCodec` (`JsonCodec`, `YamlCodec`, `XmlCodec`, `CsvCodec`) encapsulates format-specific Jackson read/write logic.
8. **How is exception handling structured across the Java ↔ C# boundary?**
   - Java uses a checked `ConverioException` hierarchy with machine-readable `ErrorCode` enums (`INVALID_INPUT`, `UNSUPPORTED_CONVERSION`, `CANCELLED`, `TIMEOUT`, `ENGINE_OVERLOADED`, `PROTOCOL_VERSION_UNSUPPORTED`, etc.) and structured `details` maps serialized in JSON responses. C# deserializes these into `JavaEngineException`, `InvalidDataException`, or `OperationCanceledException`, which `JobQueue` translates cleanly for UI/CLI reporting and reserved-output rollback.

### Data Structures, Algorithms & Concurrency
9. **How do `HashMap` and `HashSet` power the converter registry?**
   - `ConverterRegistry` maintains `HashMap<String, FormatConverter<?>>` (ID lookup), `HashMap<ConversionEdge, FormatConverter<?>>` (O(1) dispatch), `HashMap<FormatId, HashSet<FormatId>>` (O(1) outgoing target adjacency), and `HashSet<FormatId>` (all supported formats), guarded by `ReentrantReadWriteLock` for safe concurrent reads and dynamic registration.
10. **Where is recursion actively used in production?**
    - `StructuredDataTreeProcessor` runs recursive DFS on every JSON/YAML/XML/CSV conversion for: (a) `validateDepth` (preventing stack-overflow/pathological nesting beyond depth 64), (b) `analyze` (computing `nodeCount`, `leafCount`, `maxDepth`, and `HashSet<String>` distinct keys returned in conversion metadata), (c) dot-notation `flatten` for CSV export, and (d) `unflatten` to reconstruct nested `ObjectNode` trees.
11. **What algorithm powers `converio-planner`?**
    - Bounded multi-hop Dijkstra (`PriorityQueue` + `HashMap`, max 3 hops) with deterministic `(cost, hops, insertionOrder)` tie-breaking, edge flag guards (`ImageSourcesOnly`, `DirectOnly`, `Unshaped`, `Ocr`, `Translate`, `Upscale`), envelope `PlanThrough`, and an O(1) `LinkedHashMap` LRU graph cache. Verified 100% bit-for-bit identical against C# across 795 live queries on the 51-converter graph.
12. **How do you handle concurrency without duplicating C#'s `JobQueue`?**
    - C#'s `JobQueue` remains the sole multi-file scheduler and `IOutputAllocator` owner. Java's `BoundedConversionExecutor` strictly handles JVM-local backpressure and execution safety via: `ArrayBlockingQueue` (bounded queue rejecting overflow with `ENGINE_OVERLOADED`), `Semaphore` (bounding simultaneous memory-heavy conversions within `-Xmx512m`), `ConcurrentHashMap` + `AtomicBoolean` (lock-free `cancel` with exact-once accounting), `ConcurrentLinkedDeque` + `AtomicLong` (telemetry for `op: "stats"`), and `ReentrantLock` (serialized NDJSON stdout frames).

### Packaging, Testing & Licensing
13. **Does the user need JDK 21 installed to run Converio?**
    - No. `build/package-macos-converio.sh` runs `jdeps` + `jlink` to bundle a custom `47 MB` Java 21 LTS runtime (`java.base,java.desktop,java.sql,java.xml,java.logging`) inside `Converio.app/Contents/Resources/java-runtime/`. Both `JavaEngineConverter` and `JavaRoutePlanBackend` automatically resolve this bundled runtime first — verified with `env -i PATH=/usr/bin:/bin` (no host `JAVA_HOME` or `dotnet`).
14. **How did you respect the upstream MIT license and attribution?**
    - Preserved all 3,766 upstream git commits on `converio-java`, left `LICENSE` and `THIRD-PARTY-NOTICES.md` completely untouched, credited Myeonggu Kim (KnifeLemon) and Filee contributors in the About page, README, and `Directory.Build.props`, and disabled upstream automatic updates (`ConverioDisableUpstreamUpdates=true`) so upstream releases never overwrite Converio.

---

## 3. 5-Minute Live Demo Script
1. **Show Running `Converio.app`:** Open from `~/Applications/Converio.app` → navigate to **Settings → Engines** (point out **Converio Java 21 Engine** Available + LibreOffice/FFmpeg/Pandoc/ExifTool/Tesseract) and **About** (Converio branding, MIT attribution, disabled updates, zero upstream GitHub/Sponsor clutter).
2. **Radial Menu Demo:** Drag/drop a `.png` and a `.json` onto the Home drop zone (or right-click a PDF in Finder → **Services → Convert with Converio**), pick `JPG` / `YAML` / `PNG` slices, and watch the live progress ring complete.
3. **Standalone Java JAR & Protocol Demo:**
   ```sh
   java -jar java/converio-engine/target/converio-engine.jar --version
   java -jar java/converio-engine/target/converio-engine.jar --capabilities | head -n 30
   ```
4. **Automated Test Proof:**
   ```sh
   mvn -f java/pom.xml test
   ./build/verify-converio-hybrid.sh
   ```
