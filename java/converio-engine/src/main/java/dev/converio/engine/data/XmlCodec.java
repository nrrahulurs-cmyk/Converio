package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Jackson XML codec implementing {@link StructuredDataCodec}.
 *
 * <p>Wraps top-level arrays inside a configurable root element (default {@code <records><item>...</item></records>})
 * so CSV/JSON/YAML lists always produce well-formed XML documents.
 */
public final class XmlCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("xml");
    private final XmlMapper mapper = XmlMapper.builder().build();

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        try {
            JsonNode node = mapper.readTree(input);
            if (node == null || node.isMissingNode()) {
                throw new ConversionProcessingException("XML input produced no document.");
            }
            return node;
        } catch (IOException ex) {
            throw new ConversionProcessingException("Invalid XML input: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void write(JsonNode root, OutputStream output, DataOptions options) throws ConverioException {
        try {
            Object payload = root;
            if (root.isArray()) {
                ObjectNode wrapper = mapper.createObjectNode();
                wrapper.set(options.xmlItemName(), root);
                payload = wrapper;
            }
            var writer = options.pretty()
                    ? mapper.writerWithDefaultPrettyPrinter().withRootName(options.xmlRootName())
                    : mapper.writer().without(SerializationFeature.INDENT_OUTPUT).withRootName(options.xmlRootName());
            writer.writeValue(output, payload);
        } catch (IOException ex) {
            throw new ConversionProcessingException("Failed to write XML output: " + ex.getMessage(), ex);
        }
    }
}
