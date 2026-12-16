# Converio — UML Class & Sequence Diagrams

This document provides UML class diagrams and interaction diagrams for Converio's hybrid **Java 21 LTS + .NET 10 (C#)** architecture, covering:
1. Modular Java 21 Conversion Engine (`java/converio-engine`)
2. Java 21 Route Planning Control Plane (`java/converio-planner`)
3. C# ↔ Java Hybrid Integration Seam (`Filee.Core` & `Filee.Engines`)
4. End-to-End Radial Menu → Java 21 Streaming Conversion Sequence

---

## 1. Java 21 Conversion Engine (`java/converio-engine`)

```mermaid
classDiagram
    direction TB

    class FormatConverter~O extends ConversionOptions~ {
        <<interface>>
        +id() String
        +displayName() String
        +optionsType() Class~O~
        +parseOptions(rawOptions Map) O
        +supportedEdges() Set~ConversionEdge~
        +supports(from FormatId, to FormatId) boolean
        +convert(request ConversionRequest~O~) ConversionResult
    }

    class AbstractFormatConverter~O extends ConversionOptions~ {
        <<abstract>>
        +convert(request ConversionRequest~O~) ConversionResult
        #doConvert(input Path, stagedOutput Path, request ConversionRequest~O~)* Map
        #checkCancelled() void
        +computeSha256(file Path) String
    }

    class ImageIoConverter {
        -strategies List~ImageTransformStrategy~
        +id() String
        +parseOptions(rawOptions Map) ImageOptions
        #doConvert(input Path, stagedOutput Path, request ConversionRequest~ImageOptions~) Map
    }

    class StructuredDataConverter {
        -codecs Map~FormatId, StructuredDataCodec~
        +id() String
        +parseOptions(rawOptions Map) DataOptions
        #doConvert(input Path, stagedOutput Path, request ConversionRequest~DataOptions~) Map
    }

    class ImageTransformStrategy {
        <<interface>>
        +apply(image BufferedImage, options ImageOptions, target FormatId) BufferedImage
    }
    class OrientationTransformStrategy {
        +apply(image BufferedImage, options ImageOptions, target FormatId) BufferedImage
    }
    class ResizeTransformStrategy {
        +apply(image BufferedImage, options ImageOptions, target FormatId) BufferedImage
    }
    class ColorSpaceTransformStrategy {
        +apply(image BufferedImage, options ImageOptions, target FormatId) BufferedImage
    }

    class StructuredDataCodec {
        <<interface>>
        +format() FormatId
        +read(input InputStream, options DataOptions) JsonNode
        +write(root JsonNode, output OutputStream, options DataOptions) void
    }
    class JsonCodec
    class YamlCodec
    class XmlCodec
    class CsvCodec

    class StructuredDataTreeProcessor {
        <<utility>>
        +validateDepth(root JsonNode, maxDepth int) void
        +analyze(root JsonNode) TreeMetrics
        +flatten(element JsonNode) Map~String, String~
        +unflatten(flatRow Map~String, String~) ObjectNode
    }

    class ConverterFactory {
        <<factory>>
        +createImageConverter() ImageIoConverter
        +createStructuredDataConverter() StructuredDataConverter
        +createById(id String) FormatConverter
        +createDefaultRegistry() ConverterRegistry
    }
    class CodecFactory {
        <<factory>>
        +create(format FormatId) StructuredDataCodec
        +createDefaultCodecs() List~StructuredDataCodec~
    }
    class ConversionOptionsFactory {
        <<factory>>
        +createImageOptions(raw Map) ImageOptions
        +createDataOptions(raw Map) DataOptions
        +create(type Class~O~, raw Map) O
    }

    class ConverterRegistry {
        -byId HashMap~String, FormatConverter~
        -byEdge HashMap~ConversionEdge, FormatConverter~
        -adjacencyMap HashMap~FormatId, HashSet~FormatId~~
        -supportedFormats HashSet~FormatId~
        -rwLock ReentrantReadWriteLock
        +register(converter FormatConverter) void
        +resolve(from FormatId, to FormatId) Optional~FormatConverter~
        +supportedTargets(from FormatId) Set~FormatId~
        +dispatch(in Path, out Path, from FormatId, to FormatId, opts Map, progress ProgressListener) ConversionResult
    }

    class BoundedConversionExecutor {
        -boundedQueue ArrayBlockingQueue~Runnable~
        -pool ThreadPoolExecutor
        -concurrencyLimiter Semaphore
        -inFlight ConcurrentHashMap~String, InFlightTask~
        -recentHistory ConcurrentLinkedDeque~ExecutionRecord~
        +submit(requestId String, task Callable~T~) Future~T~
        +cancel(requestId String) boolean
        +snapshot() ExecutorSnapshot
    }

    class StdioEngineServer {
        -registry ConverterRegistry
        +serve(in InputStream, out OutputStream) void
        +handleLine(jsonLine String, progress ProgressListener) ObjectNode
    }

    FormatConverter <|.. AbstractFormatConverter
    AbstractFormatConverter <|-- ImageIoConverter
    AbstractFormatConverter <|-- StructuredDataConverter

    ImageIoConverter o-- ImageTransformStrategy
    ImageTransformStrategy <|.. OrientationTransformStrategy
    ImageTransformStrategy <|.. ResizeTransformStrategy
    ImageTransformStrategy <|.. ColorSpaceTransformStrategy

    StructuredDataConverter o-- StructuredDataCodec
    StructuredDataCodec <|.. JsonCodec
    StructuredDataCodec <|.. YamlCodec
    StructuredDataCodec <|.. XmlCodec
    StructuredDataCodec <|.. CsvCodec
    StructuredDataConverter ..> StructuredDataTreeProcessor : validates & analyzes
    CsvCodec ..> StructuredDataTreeProcessor : recursive flatten

    ConverterFactory ..> ImageIoConverter : creates
    ConverterFactory ..> StructuredDataConverter : creates
    ConverterFactory ..> ConverterRegistry : assembles
    CodecFactory ..> StructuredDataCodec : creates
    ImageIoConverter ..> ConversionOptionsFactory : uses
    StructuredDataConverter ..> ConversionOptionsFactory : uses

    ConverterRegistry o-- FormatConverter
    StdioEngineServer --> ConverterRegistry : dispatches
    StdioEngineServer --> BoundedConversionExecutor : executes async
```

---

## 2. Sealed Options & Checked Domain Exception Hierarchy

```mermaid
classDiagram
    direction LR

    class ConversionOptions {
        <<sealed interface>>
    }
    class DefaultOptions {
        <<record>>
    }
    class ImageOptions {
        <<record>>
        +int quality
        +int maxWidth
        +int maxHeight
        +boolean grayscale
        +int backgroundRgb
        +int rotationDegrees
        +boolean flipHorizontal
        +boolean flipVertical
        +int resizePercent
        +int longEdge
    }
    class DataOptions {
        <<record>>
        +boolean pretty
        +String xmlRootName
        +String xmlItemName
        +char csvDelimiter
    }

    ConversionOptions <|.. DefaultOptions
    ConversionOptions <|.. ImageOptions
    ConversionOptions <|.. DataOptions

    class Exception
    class ConverioException {
        -ErrorCode errorCode
        -Map details
        +getErrorCode() ErrorCode
        +getDetails() Map
    }
    class UnsupportedConversionException
    class InvalidInputException
    class ConversionIoException
    class ConversionProcessingException
    class ConversionCancelledException
    class EngineOverloadedException
    class ProtocolException

    Exception <|-- ConverioException
    ConverioException <|-- UnsupportedConversionException
    ConverioException <|-- InvalidInputException
    ConverioException <|-- ConversionIoException
    ConverioException <|-- ConversionProcessingException
    ConverioException <|-- ConversionCancelledException
    ConverioException <|-- EngineOverloadedException
    ConverioException <|-- ProtocolException
```

---

## 3. C# (.NET 10) ↔ Java 21 Hybrid Integration Boundary

```mermaid
classDiagram
    direction TB

    class JobQueue {
        -_catalog ConverterCatalog
        -_engineGates ConcurrentDictionary~string, SemaphoreSlim~
        +Enqueue(sources, preset, name) ConversionJob
        +RunAsync(job ConversionJob) Task
    }

    class ConverterCatalog {
        -_all IReadOnlyList~IConverter~
        +CreatePlanner() RoutePlanner
    }

    class RoutePlanner {
        -_backend IRoutePlanBackend
        +Plan(from, to, flags...) Route
        +PlanThrough(from, through, to, flags...) Route
    }

    class IRoutePlanBackend {
        <<interface>>
        +Plan(graph RouteGraphSnapshot, query RoutePlanQuery) RoutePlanResult
        +PlanThrough(graph RouteGraphSnapshot, query RoutePlanThroughQuery) RoutePlanResult
    }

    class JavaRoutePlanBackend {
        -_jarPath string
        -_javaExecutable string
        -_loadedGraphs HashSet~string~
        +Ping() Tuple
        +Plan(graph, query) RoutePlanResult
    }

    class IConverter {
        <<interface>>
        +Id string
        +DisplayName string
        +Edges IReadOnlyList~ConversionEdge~
        +MaxParallelism int
        +GetStatus() EngineStatus
        +ConvertAsync(step, progress, ct) Task
    }

    class IImageTransformer {
        <<interface>>
        +Transforms(from, to) bool
    }

    class JavaEngineConverter {
        -_imageFallback IConverter
        -_poolGate SemaphoreSlim
        -_idleWorkers ConcurrentBag~JavaEngineWorker~
        -_timeout TimeSpan
        +Transforms(from, to) bool
        +ConvertAsync(step, progress, ct) Task
    }

    class MagickImageConverter
    class DataConverter
    class LibreOfficeConverter
    class PdfiumConverter

    class JavaPlannerProcess {
        <<Java 21 jlink subprocess>>
        converio-planner.jar --stdio
    }
    class JavaEngineProcess {
        <<Java 21 jlink subprocess>>
        converio-engine.jar --stdio
    }

    JobQueue --> ConverterCatalog
    ConverterCatalog --> RoutePlanner
    ConverterCatalog o-- IConverter
    RoutePlanner --> IRoutePlanBackend
    IRoutePlanBackend <|.. JavaRoutePlanBackend
    JavaRoutePlanBackend ..> JavaPlannerProcess : Zero-network NDJSON stdio

    IConverter <|.. JavaEngineConverter
    IImageTransformer <|.. JavaEngineConverter
    IConverter <|.. MagickImageConverter
    IConverter <|.. DataConverter
    IConverter <|.. LibreOfficeConverter
    IConverter <|.. PdfiumConverter

    JavaEngineConverter --> MagickImageConverter : delegates ImageMagick-only features
    JavaEngineConverter ..> JavaEngineProcess : Zero-network streaming NDJSON stdio
```

---

## 4. End-to-End Radial Menu → Java 21 Streaming Conversion Sequence

```mermaid
sequenceDiagram
    participant User as macOS User / Finder
    participant Radial as RadialWindow & RadialViewModel (Avalonia 12)
    participant Planner as RoutePlanner -> JavaRoutePlanBackend (Java 21)
    participant Queue as JobQueue (C# Scheduler & IOutputAllocator)
    participant Bridge as JavaEngineConverter (C# IConverter)
    participant Worker as StdioEngineServer & BoundedConversionExecutor (Java 21)

    User->>Radial: Drop/Select photo.png or data.json -> Click Radial Slice
    Radial->>Planner: Plan("png", "jpg") via NDJSON stdio (cached graphId)
    Planner-->>Radial: Route [converio-java (cost 8 < 10)]
    Radial->>Queue: Enqueue(files, preset)
    Queue->>Bridge: ConvertAsync(step, IProgress<double>, CancellationToken)
    Bridge->>Queue: step.Output.Allocate("jpg") [respects overwrite/rename/skip]
    Bridge->>Worker: {"protocolVersion":1,"requestId":"...","op":"convert","streamProgress":true,...}
    Worker->>Worker: ArrayBlockingQueue -> Semaphore.acquire() -> Strategy Pipeline
    Worker-->>Bridge: {"type":"progress","progress":0.20,"stage":"decoding"}
    Bridge-->>Radial: IProgress<double>.Report(0.20) [updates Radial Progress Ring]
    Worker-->>Bridge: {"type":"progress","progress":0.55,"stage":"transforming"}
    Bridge-->>Radial: IProgress<double>.Report(0.55)
    Worker-->>Bridge: {"type":"progress","progress":0.80,"stage":"encoding"}
    Bridge-->>Radial: IProgress<double>.Report(0.80)
    Worker->>Worker: Atomic move + SHA-256 DigestInputStream
    Worker-->>Bridge: {"type":"result","ok":true,"bytesWritten":...,"sha256":"..."}
    Bridge-->>Queue: [allocatedOutputPath]
    Queue-->>Radial: JobFinished -> Toast Notification & History
```
