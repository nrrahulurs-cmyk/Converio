package dev.converio.engine.factory;

import dev.converio.engine.data.StructuredDataConverter;
import dev.converio.engine.image.ImageIoConverter;
import dev.converio.engine.image.strategy.ColorSpaceTransformStrategy;
import dev.converio.engine.image.strategy.ImageTransformStrategy;
import dev.converio.engine.image.strategy.OrientationTransformStrategy;
import dev.converio.engine.image.strategy.ResizeTransformStrategy;
import dev.converio.engine.registry.ConverterRegistry;
import dev.converio.engine.spi.FormatConverter;

import java.util.List;
import java.util.Objects;

/**
 * Factory pattern assembling Converio's concrete {@link FormatConverter} implementations,
 * image transformation strategy pipelines, and default {@link ConverterRegistry}.
 */
public final class ConverterFactory {
    private ConverterFactory() {
    }

    public static List<ImageTransformStrategy> createDefaultImageStrategies() {
        return List.of(
                new OrientationTransformStrategy(),
                new ResizeTransformStrategy(),
                new ColorSpaceTransformStrategy()
        );
    }

    public static ImageIoConverter createImageConverter() {
        return new ImageIoConverter(createDefaultImageStrategies());
    }

    public static StructuredDataConverter createStructuredDataConverter() {
        return new StructuredDataConverter(CodecFactory.createDefaultCodecs());
    }

    public static FormatConverter<?> createById(String converterId) {
        Objects.requireNonNull(converterId, "converterId");
        return switch (converterId.trim().toLowerCase()) {
            case "java-image" -> createImageConverter();
            case "java-data" -> createStructuredDataConverter();
            default -> throw new IllegalArgumentException("Unknown Converio Java converter id: " + converterId);
        };
    }

    public static List<FormatConverter<?>> createDefaultConverters() {
        return List.of(
                createImageConverter(),
                createStructuredDataConverter()
        );
    }

    public static ConverterRegistry createDefaultRegistry() {
        return new ConverterRegistry(createDefaultConverters());
    }
}
