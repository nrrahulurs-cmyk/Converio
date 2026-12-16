# Converio — Java 21 OOP, Data Structures, Algorithms, Concurrency & Design Patterns

Every Java construct documented below **actively participates in live application execution** (Desktop Radial Menu, Finder Services, and CLI) rather than existing as isolated demo code.

---

## 1. Object-Oriented Programming (OOP) Pillars

| Pillar / Java 21 Feature | Exact Source Files | Concrete Application Role |
|---|---|---|
| **Abstraction** | [AbstractFormatConverter.java](../java/converio-engine/src/main/java/dev/converio/engine/core/AbstractFormatConverter.java) | Abstract Template Method base class encapsulating input file validation, parent directory creation, atomic temp-file staging, SHA-256 `DigestInputStream` checksums, timing, cooperative cancellation checks, and failure cleanup. Subclasses implement only `doConvert(...)`. |
| **Encapsulation** | [FormatId.java](../java/converio-engine/src/main/java/dev/converio/engine/model/FormatId.java), [ConversionModels.java](../java/converio-engine/src/main/java/dev/converio/engine/model/ConversionModels.java) | `FormatId` canonicalizes aliases (`jpeg→jpg`, `jpe→jpg`, `tif→tiff`, `yml→yaml`) and rejects invalid/blank identifiers at construction. `ImageOptions` and `DataOptions` enforce strict bounds (`quality 1..100`, `resizePercent 0..400`, `rotationDegrees ∈ {0,90,180,270}`, non-null CSV delimiter) in compact record constructors. |
| **Inheritance & Sealed ADTs** | [ConversionModels.java](../java/converio-engine/src/main/java/dev/converio/engine/model/ConversionModels.java), [ConverioException.java](../java/converio-engine/src/main/java/dev/converio/engine/exception/ConverioException.java) | Java 21 `sealed interface ConversionOptions permits DefaultOptions, ImageOptions, DataOptions` defines a closed algebraic hierarchy; `ConverioException` roots 7 checked domain exception subclasses carrying machine-readable `ErrorCode` + structured `details` maps. |
| **Polymorphism & Interfaces** | [FormatConverter.java](../java/converio-engine/src/main/java/dev/converio/engine/spi/FormatConverter.java), [StructuredDataCodec.java](../java/converio-engine/src/main/java/dev/converio/engine/spi/StructuredDataCodec.java), [ImageTransformStrategy.java](../java/converio-engine/src/main/java/dev/converio/engine/image/strategy/ImageTransformStrategy.java), [ProgressListener.java](../java/converio-engine/src/main/java/dev/converio/engine/spi/ProgressListener.java) | `ConverterRegistry` dispatches heterogeneous `FormatConverter<?>` implementations polymorphically by `ConversionEdge`; `StructuredDataConverter` dispatches `StructuredDataCodec` strategies; `ImageIoConverter` executes an ordered `List<ImageTransformStrategy>` pipeline. |
| **Generics** | `FormatConverter<O extends ConversionOptions>`, `ConversionRequest<O extends ConversionOptions>`, `AbstractFormatConverter<O>`, `ConversionOptionsFactory.create(Class<O>, Map)` | Provides compile-time type safety pairing each converter with its exact strongly-typed options record while permitting wildcard storage (`FormatConverter<?>`) in the registry. |
| **Modern NIO File Operations** | [AbstractFormatConverter.java](../java/converio-engine/src/main/java/dev/converio/engine/core/AbstractFormatConverter.java) | `Files.createDirectories`, `Files.createTempFile`, `Files.move(..., ATOMIC_MOVE, REPLACE_EXISTING)` with cross-device fallback, buffered I/O streams, `DigestInputStream` SHA-256 verification, and `finally` cleanup. |

---

## 2. Data Structures & Algorithms (DSA)

| Data Structure / Algorithm | Location | Complexity | Live Production Role |
|---|---|---|---|
| **`HashMap<String, FormatConverter<?>>` & `HashMap<ConversionEdge, FormatConverter<?>>`** | [ConverterRegistry.java](../java/converio-engine/src/main/java/dev/converio/engine/registry/ConverterRegistry.java) | Lookup/Insert: **O(1)** amortized | Resolves converter IDs and `(from, to)` conversion edges instantaneously on every IPC `convert` request. |
| **`HashMap<FormatId, HashSet<FormatId>>` Adjacency Index & `HashSet<FormatId>`** | [ConverterRegistry.java](../java/converio-engine/src/main/java/dev/converio/engine/registry/ConverterRegistry.java) | Outgoing target check: **O(1)**; Space: **O(V + E)** | Tracks reachable target formats per source format and unique known formats; published directly in `op: "capabilities"`. |
| **Recursive Depth-First Tree Traversal (DFS)** | [StructuredDataTreeProcessor.java](../java/converio-engine/src/main/java/dev/converio/engine/data/StructuredDataTreeProcessor.java) | Time: **O(N)** nodes; Space: **O(D)** stack depth | Runs on every JSON/YAML/XML/CSV conversion: (1) recursive `validateDepth` guard (`maxDepth = 64`), (2) recursive `analyze` computing `nodeCount`, `leafCount`, `maxDepth`, and `HashSet<String> distinctKeys` (emitted in `ConversionResult.metadata`), (3) recursive dot-notation `flatten` for CSV export, (4) recursive `unflatten` tree reconstruction. |
| **Java 21 `SequencedSet` (`LinkedHashSet`)** | [CsvCodec.java](../java/converio-engine/src/main/java/dev/converio/engine/data/CsvCodec.java) | Union of headers: **O(R · C)** | Preserves deterministic first-seen CSV column order across heterogeneous JSON/YAML/XML records. |
| **Bounded Multi-Hop Dijkstra Shortest Path (`PriorityQueue` + `HashMap`)** | [RoutePlannerEngine.java](../java/converio-planner/src/main/java/dev/converio/planner/engine/RoutePlannerEngine.java) | Time: **O((V + E) log V)** bounded to `MaxSteps = 3` | Plans optimal multi-step conversion chains across all 51 converters and 7,764 production edges with deterministic `(cost, hops, insertionOrder)` tie-breaking, flag gating (`ImageSourcesOnly`, `DirectOnly`, `Unshaped`, `Ocr`, `Translate`, `Upscale`), and envelope `PlanThrough`. |
| **Bounded LRU Graph Cache (`LinkedHashMap` access-order)** | [StdioPlannerServer.java](../java/converio-planner/src/main/java/dev/converio/planner/ipc/StdioPlannerServer.java) | Lookup/Evict: **O(1)** | Caches SHA-256-keyed `RouteGraphSnapshot` graphs in the Java planner subprocess so repeated queries take **~0.55 ms** over stdio. |

---

## 3. Concurrency Controls & Thread-Safe Collections

Converio intentionally keeps **C#'s `JobQueue`** as the single authoritative multi-file job scheduler (owning output path reservation, Move-to-Trash, PDF finishing, and UI events). Inside the Java subprocess, [BoundedConversionExecutor.java](../java/converio-engine/src/main/java/dev/converio/engine/concurrency/BoundedConversionExecutor.java) and [StdioEngineServer.java](../java/converio-engine/src/main/java/dev/converio/engine/ipc/StdioEngineServer.java) enforce JVM-local concurrency safety and backpressure without duplicating `JobQueue`:

| Concurrency Primitive | Location | Purpose |
|---|---|---|
| **`ArrayBlockingQueue<Runnable>` + `ThreadPoolExecutor` (`AbortPolicy`)** | [BoundedConversionExecutor.java](../java/converio-engine/src/main/java/dev/converio/engine/concurrency/BoundedConversionExecutor.java) | Bounded task queue (`capacity = 16`). Prevents unbounded memory growth under burst load by rejecting overflow with structured `EngineOverloadedException` (`ErrorCode.ENGINE_OVERLOADED`). |
| **`Semaphore(maxPermits, fair = true)`** | [BoundedConversionExecutor.java](../java/converio-engine/src/main/java/dev/converio/engine/concurrency/BoundedConversionExecutor.java) | Caps simultaneous heavy conversions (`2` active permits) to protect the JVM's `-Xmx512m` memory envelope. |
| **`ConcurrentHashMap<String, InFlightTask>` + `AtomicBoolean`** | [BoundedConversionExecutor.java](../java/converio-engine/src/main/java/dev/converio/engine/concurrency/BoundedConversionExecutor.java) | Lock-free tracking of active `requestId → Future` enabling `op: "cancel"` from the stdin loop with exact-once outcome recording. |
| **`ConcurrentLinkedDeque<ExecutionRecord>` + `AtomicLong`** | [BoundedConversionExecutor.java](../java/converio-engine/src/main/java/dev/converio/engine/concurrency/BoundedConversionExecutor.java) | Lock-free bounded history ring buffer (`64` entries) and atomic telemetry counters (`submitted`, `completed`, `failed`, `cancelled`, `rejected`) exposed via `op: "stats"`. |
| **`ReentrantReadWriteLock`** | [ConverterRegistry.java](../java/converio-engine/src/main/java/dev/converio/engine/registry/ConverterRegistry.java) | Allows high-throughput concurrent read lookups across worker threads while serializing dynamic converter registration. |
| **`ReentrantLock`** | [StdioEngineServer.java](../java/converio-engine/src/main/java/dev/converio/engine/ipc/StdioEngineServer.java) | Guarantees atomic, non-interleaved UTF-8 NDJSON progress and result frames on stdout across concurrent workers. |

---

## 4. Design Patterns

| Pattern | Implementation | Why It Fits Converio |
|---|---|---|
| **Template Method** | `AbstractFormatConverter<O>.convert(...)` → `doConvert(...)` | Eliminates duplicated validation, staging, atomic rename, SHA-256 hashing, progress milestones, and temp-file cleanup across all converters. |
| **Strategy** | `ImageTransformStrategy` (`Orientation`, `Resize`, `ColorSpace`) & `StructuredDataCodec` (`Json`, `Yaml`, `Xml`, `Csv`) | Decouples image pipeline stages and data format serializers so new stages or formats plug in without modifying existing converter logic. |
| **Factory** | `ConverterFactory`, `CodecFactory`, `ConversionOptionsFactory` | Centralizes object creation, default strategy pipeline wiring, and defensive option parsing from raw IPC JSON maps. |
| **Adapter / Bridge** | `JavaEngineConverter` (C# `IConverter` + `IImageTransformer`) & `JavaRoutePlanBackend` (C# `IRoutePlanBackend`) | Integrates Java 21 subprocesses transparently into Filee's existing `.NET 10` contracts without modifying Avalonia UI or `JobQueue`. |
| **Registry** | `ConverterRegistry` (Java) & `EngineRegistry` / `ConverterCatalog` (C#) | Decouples format dispatch from concrete converter implementations via O(1) edge indexing. |
