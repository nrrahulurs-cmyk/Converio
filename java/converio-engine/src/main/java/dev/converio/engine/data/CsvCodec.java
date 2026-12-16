package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;

/**
 * Jackson CSV codec implementing {@link StructuredDataCodec}.
 *
 * <p>Uses Java 21 {@link SequencedSet} ({@link LinkedHashSet}) to preserve deterministic column order
 * across heterogeneous records and flattens nested objects using dot notation when converting hierarchical
 * JSON/YAML/XML trees into tabular CSV.
 */
public final class CsvCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("csv");
    private final CsvMapper csvMapper = new CsvMapper();
    private final ObjectMapper jsonMapper = new ObjectMapper();

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        CsvSchema schema = CsvSchema.emptySchema()
                .withHeader()
                .withColumnSeparator(options.csvDelimiter());
        try (MappingIterator<Map<String, String>> it = csvMapper.readerFor(Map.class).with(schema).readValues(input)) {
            ArrayNode rows = jsonMapper.createArrayNode();
            while (it.hasNext()) {
                Map<String, String> row = it.next();
                ObjectNode obj = jsonMapper.createObjectNode();
                for (Map.Entry<String, String> entry : row.entrySet()) {
                    obj.put(entry.getKey(), entry.getValue());
                }
                rows.add(obj);
            }
            if (rows.isEmpty()) {
                throw new ConversionProcessingException("CSV input contains no data rows.");
            }
            return rows;
        } catch (IOException ex) {
            throw new ConversionProcessingException("Invalid CSV input: " + ex.getMessage(), ex);
        }
    }

    @Override
    public void write(JsonNode root, OutputStream output, DataOptions options) throws ConverioException {
        List<Map<String, String>> flatRows = extractRows(root);
        if (flatRows.isEmpty()) {
            throw new ConversionProcessingException("Cannot convert empty structured document to CSV.");
        }

        SequencedSet<String> headers = new LinkedHashSet<>();
        for (Map<String, String> row : flatRows) {
            headers.addAll(row.keySet());
        }

        CsvSchema.Builder schemaBuilder = CsvSchema.builder()
                .setColumnSeparator(options.csvDelimiter())
                .setUseHeader(true);
        for (String header : headers) {
            schemaBuilder.addColumn(header);
        }

        try {
            csvMapper.writer(schemaBuilder.build()).writeValue(output, flatRows);
        } catch (IOException ex) {
            throw new ConversionProcessingException("Failed to write CSV output: " + ex.getMessage(), ex);
        }
    }

    private List<Map<String, String>> extractRows(JsonNode root) {
        JsonNode target = unwrapXmlCollection(root);
        List<Map<String, String>> rows = new ArrayList<>();
        if (target.isArray()) {
            for (JsonNode element : target) {
                rows.add(StructuredDataTreeProcessor.flatten(element));
            }
        } else {
            rows.add(StructuredDataTreeProcessor.flatten(target));
        }
        return rows;
    }

    /**
     * If an XML root wraps a collection (e.g. {@code <records><item>...</item><item>...</item></records>}),
     * unwrap the single child field so CSV emits one row per item rather than one giant flattened row.
     */
    private static JsonNode unwrapXmlCollection(JsonNode node) {
        if (node.isObject() && node.size() == 1) {
            JsonNode onlyChild = node.elements().next();
            if (onlyChild.isArray() || onlyChild.isObject()) {
                return onlyChild;
            }
        }
        return node;
    }
}
