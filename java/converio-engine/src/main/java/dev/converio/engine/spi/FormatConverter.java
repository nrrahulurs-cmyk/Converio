package dev.converio.engine.spi;

import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionOptions;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.FormatId;

import java.util.Map;
import java.util.Set;

/**
 * Generic Service Provider Interface (SPI) implemented by all Converio Java format converters.
 *
 * @param <O> strongly-typed options subtype accepted by this converter
 */
public interface FormatConverter<O extends ConversionOptions> {
    /** Stable converter identifier (e.g. {@code java-image}, {@code java-data}). */
    String id();

    /** Human-readable name displayed in diagnostics and capabilities responses. */
    String displayName();

    /** Runtime class of the converter's typed options record. */
    Class<O> optionsType();

    /** Parses loosely-typed JSON option maps into strongly-typed {@link O}. */
    O parseOptions(Map<String, Object> rawOptions);

    /** Immutable set of directed {@code (from -> to)} conversion edges supported by this converter. */
    Set<ConversionEdge> supportedEdges();

    /** Returns {@code true} if this converter can convert {@code from} directly to {@code to}. */
    default boolean supports(FormatId from, FormatId to) {
        return supportedEdges().contains(new ConversionEdge(from, to));
    }

    /** Executes the conversion and writes the result atomically to {@code request.outputPath()}. */
    ConversionResult convert(ConversionRequest<O> request) throws ConverioException;
}
