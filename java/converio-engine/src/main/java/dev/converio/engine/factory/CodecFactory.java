package dev.converio.engine.factory;

import dev.converio.engine.data.CsvCodec;
import dev.converio.engine.data.JsonCodec;
import dev.converio.engine.data.XmlCodec;
import dev.converio.engine.data.YamlCodec;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.util.List;
import java.util.Objects;

/**
 * Factory pattern creating concrete {@link StructuredDataCodec} strategies for each supported structured-data format.
 */
public final class CodecFactory {
    private CodecFactory() {
    }

    public static StructuredDataCodec create(FormatId format) {
        Objects.requireNonNull(format, "format");
        return switch (format.value()) {
            case "json" -> new JsonCodec();
            case "yaml" -> new YamlCodec();
            case "xml" -> new XmlCodec();
            case "csv" -> new CsvCodec();
            default -> throw new IllegalArgumentException("No structured-data codec registered for format: " + format);
        };
    }

    public static List<StructuredDataCodec> createDefaultCodecs() {
        return List.of(
                create(FormatId.of("json")),
                create(FormatId.of("yaml")),
                create(FormatId.of("xml")),
                create(FormatId.of("csv"))
        );
    }
}
