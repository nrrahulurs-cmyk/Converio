package dev.converio.engine.registry;

import dev.converio.engine.data.StructuredDataConverter;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.UnsupportedConversionException;
import dev.converio.engine.image.ImageIoConverter;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionOptions;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.FormatConverter;
import dev.converio.engine.spi.ProgressListener;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Polymorphic converter registry indexing {@link FormatConverter} implementations by {@link ConversionEdge}.
 * Dispatches conversion requests dynamically while preserving strong generic typing internally.
 */
public final class ConverterRegistry {
    private final Map<String, FormatConverter<?>> byId = new LinkedHashMap<>();
    private final Map<ConversionEdge, FormatConverter<?>> byEdge = new LinkedHashMap<>();

    public ConverterRegistry(Collection<? extends FormatConverter<?>> converters) {
        for (FormatConverter<?> converter : converters) {
            register(converter);
        }
    }

    public static ConverterRegistry createDefault() {
        return new ConverterRegistry(List.of(
                new ImageIoConverter(),
                new StructuredDataConverter()
        ));
    }

    public void register(FormatConverter<?> converter) {
        byId.put(converter.id(), converter);
        for (ConversionEdge edge : converter.supportedEdges()) {
            byEdge.putIfAbsent(edge, converter);
        }
    }

    public List<FormatConverter<?>> converters() {
        return List.copyOf(byId.values());
    }

    public Map<ConversionEdge, FormatConverter<?>> edgeIndex() {
        return Collections.unmodifiableMap(byEdge);
    }

    public Optional<FormatConverter<?>> resolve(FormatId from, FormatId to) {
        return Optional.ofNullable(byEdge.get(new ConversionEdge(from, to)));
    }

    public ConversionResult dispatch(
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            Map<String, Object> rawOptions
    ) throws ConverioException {
        return dispatch(inputPath, outputPath, from, to, rawOptions, ProgressListener.NOOP);
    }

    public ConversionResult dispatch(
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            Map<String, Object> rawOptions,
            ProgressListener progressListener
    ) throws ConverioException {
        FormatConverter<?> converter = resolve(from, to)
                .orElseThrow(() -> new UnsupportedConversionException(from.value(), to.value()));
        return invokeTyped(converter, inputPath, outputPath, from, to, rawOptions, progressListener);
    }

    private static <O extends ConversionOptions> ConversionResult invokeTyped(
            FormatConverter<O> converter,
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            Map<String, Object> rawOptions,
            ProgressListener progressListener
    ) throws ConverioException {
        O options = converter.parseOptions(rawOptions);
        return converter.convert(new ConversionRequest<>(inputPath, outputPath, from, to, options, progressListener));
    }
}
