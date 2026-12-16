package dev.converio.engine.data;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.DeserializationFeature;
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
 * High-fidelity Jackson JSON codec implementing {@link StructuredDataCodec}.
 *
 * <p>Strips UTF-8 BOM on read and preserves exact decimal precision via {@link DeserializationFeature#USE_BIG_DECIMAL_FOR_FLOATS}.
 */
public final class JsonCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("json");
    private final ObjectMapper mapper = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN);

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        try {
            byte[] raw = XmlCodec.stripUtf8Bom(input.readAllBytes());
            JsonNode node = mapper.readTree(raw);
            if (node == null || node.isMissingNode()) {
                throw new ConversionProcessingException("JSON input is empty.");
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
