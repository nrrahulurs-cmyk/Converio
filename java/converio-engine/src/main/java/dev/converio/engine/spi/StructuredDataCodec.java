package dev.converio.engine.spi;

import com.fasterxml.jackson.databind.JsonNode;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * Polymorphic strategy interface for reading and writing structured data formats
 * ({@code json}, {@code yaml}, {@code xml}, {@code csv}) via Jackson's {@link JsonNode} tree model.
 */
public interface StructuredDataCodec {
    FormatId format();

    JsonNode read(InputStream input, DataOptions options) throws ConverioException;

    void write(JsonNode root, OutputStream output, DataOptions options) throws ConverioException;
}
