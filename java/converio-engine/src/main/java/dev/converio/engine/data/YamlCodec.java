package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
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

/**
 * Jackson YAML codec implementing {@link StructuredDataCodec}.
 */
public final class YamlCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("yaml");
    private final YAMLMapper mapper = YAMLMapper.builder()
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
            JsonNode node = mapper.readTree(input);
            if (node == null || node.isMissingNode()) {
                throw new ConversionProcessingException("YAML input produced no document.");
            }
            return node;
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
