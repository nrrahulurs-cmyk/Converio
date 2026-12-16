package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MappingIterator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.LongNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.fasterxml.jackson.dataformat.csv.CsvGenerator;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvParser;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.spi.StructuredDataCodec;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.SequencedSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * High-fidelity Jackson CSV codec implementing {@link StructuredDataCodec}.
 *
 * <p>Features:
 * <ul>
 *   <li>Strips UTF-8 BOM ({@code \uFEFF}) emitted by Excel/Windows tools so the first column name is never corrupted.</li>
 *   <li>Auto-detects delimiter ({@code ,}, {@code ;}, or {@code \t}) when the default comma is absent.</li>
 *   <li>Preserves native numeric and boolean types on read while keeping leading-zero codes (e.g. {@code "00701"}) as text.</li>
 *   <li>Uses Java 21 {@link SequencedSet} ({@link LinkedHashSet}) for deterministic column ordering and
 *       RFC 4180 minimal quoting ({@link CsvGenerator.Feature#STRICT_CHECK_FOR_QUOTING}) on write.</li>
 *   <li>Unwraps single-key XML collection wrappers (e.g. {@code <records><item>...</item></records>}) recursively.</li>
 * </ul>
 */
public final class CsvCodec implements StructuredDataCodec {
    private static final FormatId FORMAT = FormatId.of("csv");
    private static final Pattern PLAIN_INTEGER = Pattern.compile("^-?(0|[1-9][0-9]*)$");
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("^-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][-+]?[0-9]+)?$");

    private final CsvMapper csvMapper = CsvMapper.builder()
            .enable(CsvParser.Feature.WRAP_AS_ARRAY)
            .enable(CsvParser.Feature.ALLOW_TRAILING_COMMA)
            .enable(CsvGenerator.Feature.STRICT_CHECK_FOR_QUOTING)
            .build();
    private final ObjectMapper jsonMapper = new ObjectMapper();

    @Override
    public FormatId format() {
        return FORMAT;
    }

    @Override
    public JsonNode read(InputStream input, DataOptions options) throws ConverioException {
        try {
            byte[] raw = XmlCodec.stripUtf8Bom(input.readAllBytes());
            String text = new String(raw, StandardCharsets.UTF_8);
            if (text.isBlank()) {
                throw new ConversionProcessingException("CSV input contains no data rows.");
            }

            char delimiter = resolveDelimiter(text, options.csvDelimiter());
            CsvSchema schema = CsvSchema.emptySchema().withColumnSeparator(delimiter);
            List<List<String>> allRows = new ArrayList<>();
            try (MappingIterator<List<String>> it = csvMapper.readerFor(List.class).with(schema).readValues(text)) {
                while (it.hasNext()) {
                    List<String> row = it.next();
                    if (row != null && !isBlankRow(row)) {
                        allRows.add(row);
                    }
                }
            }

            if (allRows.size() < 2) {
                throw new ConversionProcessingException("CSV input contains no data rows.");
            }

            List<String> headers = uniqueHeaders(allRows.get(0));
            ArrayNode rows = jsonMapper.createArrayNode();
            for (int r = 1; r < allRows.size(); r++) {
                List<String> row = allRows.get(r);
                while (headers.size() < row.size()) {
                    headers.add("column" + (headers.size() + 1));
                }
                ObjectNode obj = jsonMapper.createObjectNode();
                for (int c = 0; c < headers.size(); c++) {
                    String cell = c < row.size() && row.get(c) != null ? row.get(c) : "";
                    obj.set(headers.get(c), parseTypedScalar(cell));
                }
                rows.add(obj);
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
                .setUseHeader(true)
                .setLineSeparator("\n");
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
        JsonNode target = unwrapCollection(root);
        List<Map<String, String>> rows = new ArrayList<>();
        if (target.isArray()) {
            for (JsonNode element : target) {
                if (element.isValueNode() || element.isNull()) {
                    Map<String, String> scalarRow = new LinkedHashMap<>();
                    scalarRow.put("value", element.isNull() ? "" : element.asText());
                    rows.add(scalarRow);
                } else {
                    rows.add(StructuredDataTreeProcessor.flatten(element));
                }
            }
        } else {
            rows.add(StructuredDataTreeProcessor.flatten(target));
        }
        return rows;
    }

    /**
     * Unwraps single-key object wrappers (such as XML {@code <records><item>...</item></records>}
     * producing {@code {"records": {"item": [...]}}}) so CSV emits one row per record.
     */
    private static JsonNode unwrapCollection(JsonNode node) {
        JsonNode current = node;
        int unwrapped = 0;
        while (current.isObject() && current.size() == 1 && unwrapped < 4) {
            JsonNode onlyChild = current.elements().next();
            if (onlyChild.isArray()) {
                return onlyChild;
            }
            if (onlyChild.isObject()) {
                current = onlyChild;
                unwrapped++;
                continue;
            }
            break;
        }
        return current;
    }

    private static char resolveDelimiter(String text, char configured) {
        if (configured != ',') {
            return configured;
        }
        int lineEnd = text.indexOf('\n');
        String firstLine = lineEnd >= 0 ? text.substring(0, lineEnd) : text;
        int commas = countOutsideQuotes(firstLine, ',');
        if (commas > 0) {
            return ',';
        }
        int semicolons = countOutsideQuotes(firstLine, ';');
        int tabs = countOutsideQuotes(firstLine, '\t');
        if (semicolons > 0 && semicolons >= tabs) {
            return ';';
        }
        if (tabs > 0) {
            return '\t';
        }
        return ',';
    }

    private static int countOutsideQuotes(String line, char candidate) {
        boolean inQuotes = false;
        int count = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (!inQuotes && c == candidate) {
                count++;
            }
        }
        return count;
    }

    private static boolean isBlankRow(List<String> row) {
        for (String cell : row) {
            if (cell != null && !cell.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static List<String> uniqueHeaders(List<String> headerRow) {
        Set<String> used = new HashSet<>();
        List<String> result = new ArrayList<>(headerRow.size());
        for (int i = 0; i < headerRow.size(); i++) {
            String raw = headerRow.get(i) == null ? "" : headerRow.get(i).trim();
            if (raw.isEmpty()) {
                raw = "column" + (i + 1);
            }
            String unique = raw;
            int suffix = 2;
            while (!used.add(unique)) {
                unique = raw + "_" + suffix++;
            }
            result.add(unique);
        }
        return result;
    }

    /**
     * Converts plain numeric and boolean cells into native JSON scalar nodes while preserving
     * leading-zero identifiers (like {@code "00701"}), very long digit strings, and empty cells as text.
     */
    private static JsonNode parseTypedScalar(String cell) {
        if (cell.isEmpty()) {
            return TextNode.valueOf("");
        }
        if ("true".equalsIgnoreCase(cell)) {
            return BooleanNode.TRUE;
        }
        if ("false".equalsIgnoreCase(cell)) {
            return BooleanNode.FALSE;
        }
        if (cell.length() < 20 && PLAIN_DECIMAL.matcher(cell).matches()) {
            if (PLAIN_INTEGER.matcher(cell).matches()) {
                try {
                    return LongNode.valueOf(Long.parseLong(cell));
                } catch (NumberFormatException ignored) {
                    // Fall through to BigDecimal
                }
            }
            try {
                return DecimalNode.valueOf(new BigDecimal(cell));
            } catch (NumberFormatException ignored) {
                // Fall through to text
            }
        }
        return TextNode.valueOf(cell);
    }
}
