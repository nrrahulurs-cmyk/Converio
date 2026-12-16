package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Jackson JSON codec implementing {@link StructuredDataCodec}.
 */
public final class JsonCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("json");
    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        try {
            JsonNode node = mapper.readTree(input);
            if (node == null || node.isMissingNode()) {
                throw new ConversionProcessingException("JSON input produced no document.");
            }
            return node;
        } catch (IOException ex) {
            throw new ConversionProcessingException("Invalid JSON input: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void write(JsonNode root, OutputStream output, DataOptions options) throws ConverioException {
        try {
            if (options.pretty()) {
                mapper.writerWithDefaultPrettyPrinter().writeValue(output, root);
            } else {
                mapper.writer().without(SerializationFeature.INDENT_OUTPUT).writeValue(output, root);
            }
        } catch (IOException ex) {
            throw new ConversionProcessingException("Failed to write JSON output: " + ex.getMessage(), ex);
        }
    }
}
