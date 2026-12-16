# `converio-engine` — Modular Java 21 LTS Conversion Engine

A standalone, modular Java 21 LTS + Maven conversion engine providing genuine offline file conversion for **common raster images** (Java `ImageIO` + TwelveMonkeys SPI) and **structured data formats** (`JSON`, `YAML`, `XML`, `CSV` via Jackson), packaged as an executable shaded JAR (`target/converio-engine.jar`) with a versioned zero-network NDJSON stdio protocol.

## Supported Conversions

| Domain | Library | Formats | Capabilities |
|---|---|---|---|
| **Images** (`java-image`) | Java `ImageIO` + TwelveMonkeys (`3.12.0`) | Read: `png`, `jpg`/`jpeg`, `bmp`, `gif`, `tiff`/`tif`, `webp`<br>Write: `png`, `jpg`, `bmp`, `gif`, `tiff` | Alpha-channel flattening for opaque targets (`jpg`/`bmp`), configurable JPEG quality (`1..100`), bicubic aspect-ratio resize (`maxWidth`/`maxHeight`), grayscale |
| **Structured Data** (`java-data`) | Jackson `2.18.2` (`databind`, `yaml`, `xml`, `csv`) | Bidirectional: `json` ↔ `yaml`/`yml` ↔ `xml` ↔ `csv` | Deterministic `SequencedSet` column ordering, nested object dot-notation flattening for CSV, XML root-array wrapping/unwrapping, UTF-8, pretty-printing |

All other formats (PDF, DOCX, HWP/HWPX, HEIC, AVIF, PSD, MP4/MP3, ZIP/7Z/ISO, CAD, 3D, Geo, Fonts, etc.) remain seamlessly handled by the preserved C# `.NET 10` engines (`Filee.Engines`).

## Software Engineering & OOP Design Map

| Concept | Implementation |
|---|---|
| **Interfaces** | `FormatConverter<O>` (`spi/FormatConverter.java`), `StructuredDataCodec` (`spi/StructuredDataCodec.java`) |
| **Abstraction** | `AbstractFormatConverter<O>` (`core/AbstractFormatConverter.java`) — Template Method encapsulating input validation, atomic temp-file staging, SHA-256 digesting, timing, and cleanup |
| **Encapsulation** | `FormatId` canonical value object; Java 21 `sealed interface ConversionOptions` with immutable `record`s (`ImageOptions`, `DataOptions`, `DefaultOptions`) validating invariants in compact constructors |
| **Polymorphism** | `ConverterRegistry` dispatching heterogeneous `FormatConverter<?>` instances by `ConversionEdge`; `StructuredDataConverter` dispatching `Map<FormatId, StructuredDataCodec>` |
| **Generics & Collections** | `FormatConverter<O extends ConversionOptions>`, `ConversionRequest<O>`, `SequencedSet` (`LinkedHashSet`), `LinkedHashMap`, immutable `List.copyOf` / `Set.copyOf` / `Map.copyOf` |
| **Exception Handling** | Checked `ConverioException` hierarchy (`UnsupportedConversionException`, `InvalidInputException`, `ConversionIoException`, `ConversionProcessingException`, `ProtocolException`) mapped to machine-readable `ErrorCode`s |
| **File Operations** | `java.nio.file` (`Files.createDirectories`, `Files.createTempFile`, `Files.move` atomic replace, buffered streams, `DigestInputStream` SHA-256) |

## Versioned JSON Protocol (`protocolVersion = 1`)

Run as a persistent zero-network stdio worker (`java -jar java/converio-engine/target/converio-engine.jar --stdio`):

```json
{"protocolVersion":1,"op":"ping"}
{"protocolVersion":1,"op":"capabilities"}
{"protocolVersion":1,"op":"convert","inputPath":"/path/in.json","outputPath":"/path/out.yaml","from":"json","to":"yaml","options":{"pretty":true}}
{"protocolVersion":1,"op":"shutdown"}
```

Or run single-shot from the CLI:
```sh
java -jar java/converio-engine/target/converio-engine.jar --version
java -jar java/converio-engine/target/converio-engine.jar --capabilities
java -jar java/converio-engine/target/converio-engine.jar convert --input data.json --output data.yaml --from json --to yaml
```

## Activating Inside Converio (.NET 10 Host)

```sh
CONVERIO_JAVA_PLANNER=strict CONVERIO_JAVA_ENGINE=strict \
  ./src/Filee.Cli/bin/Release/net10.0/filee-cli convert sample.json --to yaml
```

## Third-Party Libraries

| Component | License | Scope |
|---|---|---|
| Jackson (`databind`, `yaml`, `xml`, `csv` 2.18.2) & Woodstox (`7.0.0`) & SnakeYAML (`2.3`) | Apache-2.0 | Runtime (shaded) |
| TwelveMonkeys ImageIO (`jpeg`, `tiff`, `bmp`, `webp` 3.12.0) | BSD-3-Clause | Runtime (shaded) |
| JUnit Jupiter (`5.11.4`) | EPL-2.0 | Test only |
