package dev.converio.engine.data;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * High-fidelity Jackson YAML codec implementing {@link StructuredDataCodec}.
 *
 * <p>Strips UTF-8 BOM, preserves decimal precision, and parses all documents in multi-document YAML
 * streams ({@code ---}) rather than silently dropping documents after the first.
 */
public final class YamlCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("yaml");
    private final YAMLMapper mapper = YAMLMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(JsonGenerator.Feature.WRITE_BIGDECIMAL_AS_PLAIN)
            .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
            .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
            .enable(YAMLGenerator.Feature.INDENT_ARRAYS_WITH_INDICATOR)
            .build();

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        try {
            byte[] raw = XmlCodec.stripUtf8Bom(input.readAllBytes());
            List<JsonNode> docs = new ArrayList<>();
            try (MappingIterator<JsonNode> it = mapper.readerFor(JsonNode.class).readValues(raw)) {
                while (it.hasNext()) {
                    JsonNode doc = it.next();
                    if (doc != null && !doc.isMissingNode() && !doc.isNull()) {
                        docs.add(doc);
                    }
                }
            }
            if (docs.isEmpty()) {
                throw new ConversionProcessingException("YAML input produced no document.");
            }
            if (docs.size() == 1) {
                return docs.get(0);
            }
            ArrayNode combined = mapper.createArrayNode();
            for (JsonNode doc : docs) {
                combined.add(doc);
            }
            return combined;
        } catch (IOException ex) {
            throw new ConversionProcessingException("Invalid YAML input: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void write(JsonNode root, OutputStream output, DataOptions options) throws ConverioException {
        try {
            mapper.writeValue(output, root);
        } catch (IOException ex) {
            throw new ConversionProcessingException("Failed to write YAML output: " + ex.getMessage(), ex);
        }
    }
}
