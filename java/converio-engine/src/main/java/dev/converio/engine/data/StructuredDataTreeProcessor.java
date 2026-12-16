package dev.converio.engine.data;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.engine.exception.ConverioException.InvalidInputException;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Recursive tree processor for hierarchical structured data ({@link JsonNode} trees parsed from JSON, YAML, XML, CSV).
 *
 * <p>Actively participates in every Converio structured-data conversion by:
 * <ul>
 *   <li>Validating maximum tree nesting depth recursively to guard against pathologically deep payloads.</li>
 *   <li>Computing recursive tree structural metrics (node count, leaf count, maximum depth, distinct field keys)
 *       returned in {@code ConversionResult.metadata()}.</li>
 *   <li>Recursively flattening arbitrarily nested object subtrees into dot-notation key/value rows for CSV export.</li>
 *   <li>Recursively reconstructing nested {@link ObjectNode} trees from dot-notation key/value maps.</li>
 * </ul>
 */
public final class StructuredDataTreeProcessor {
    public static final int DEFAULT_MAX_DEPTH = 64;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private StructuredDataTreeProcessor() {
    }

    /**
     * Immutable metrics produced by recursive depth-first traversal of a structured-data tree.
     */
    public record TreeMetrics(
            int nodeCount,
            int leafCount,
            int maxDepth,
            Set<String> distinctKeys
    ) {
        public TreeMetrics {
            distinctKeys = distinctKeys == null ? Set.of() : Collections.unmodifiableSet(new HashSet<>(distinctKeys));
        }
    }

    /**
     * Recursively validates that {@code root} does not exceed {@code maxDepth} nesting levels.
     */
    public static void validateDepth(JsonNode root, int maxDepth) throws InvalidInputException {
        Objects.requireNonNull(root, "root");
        if (maxDepth < 1) {
            throw new IllegalArgumentException("maxDepth must be >= 1, got: " + maxDepth);
        }
        checkDepthRecursive(root, 1, maxDepth);
    }

    private static void checkDepthRecursive(JsonNode node, int currentDepth, int maxDepth) throws InvalidInputException {
        if (currentDepth > maxDepth) {
            throw new InvalidInputException(
                    "Structured data tree exceeds maximum supported nesting depth of " + maxDepth + ".");
        }
        if (node.isObject()) {
            Iterator<JsonNode> values = node.elements();
            while (values.hasNext()) {
                checkDepthRecursive(values.next(), currentDepth + 1, maxDepth);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                checkDepthRecursive(child, currentDepth + 1, maxDepth);
            }
        }
    }

    /**
     * Recursively traverses {@code root} depth-first to compute node count, leaf count, maximum depth,
     * and the {@link HashSet} of distinct object field names.
     */
    public static TreeMetrics analyze(JsonNode root) {
        Objects.requireNonNull(root, "root");
        int[] counters = new int[3]; // [0]=nodeCount, [1]=leafCount, [2]=maxDepth
        HashSet<String> keys = new HashSet<>();
        analyzeRecursive(root, 1, counters, keys);
        return new TreeMetrics(counters[0], counters[1], counters[2], keys);
    }

    private static void analyzeRecursive(JsonNode node, int depth, int[] counters, HashSet<String> keys) {
        counters[0]++;
        if (depth > counters[2]) {
            counters[2] = depth;
        }
        if (node.isObject()) {
            if (node.isEmpty()) {
                counters[1]++;
                return;
            }
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                keys.add(entry.getKey());
                analyzeRecursive(entry.getValue(), depth + 1, counters, keys);
            }
        } else if (node.isArray()) {
            if (node.isEmpty()) {
                counters[1]++;
                return;
            }
            for (JsonNode child : node) {
                analyzeRecursive(child, depth + 1, counters, keys);
            }
        } else {
            counters[1]++;
        }
    }

    /**
     * Recursively flattens a structured-data element into a deterministic key/value map using dot notation
     * for nested objects (e.g. {@code meta.region -> "ap-south"}).
     */
    public static Map<String, String> flatten(JsonNode element) {
        Map<String, String> out = new LinkedHashMap<>();
        if (element == null || element.isNull()) {
            return out;
        }
        if (element.isObject()) {
            flattenObjectRecursive("", element, out);
        } else {
            out.put("value", scalarText(element));
        }
        return out;
    }

    private static void flattenObjectRecursive(String prefix, JsonNode obj, Map<String, String> out) {
        Iterator<Map.Entry<String, JsonNode>> fields = obj.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> entry = fields.next();
            String key = prefix.isEmpty() ? entry.getKey() : prefix + "." + entry.getKey();
            JsonNode value = entry.getValue();
            if (value.isObject()) {
                flattenObjectRecursive(key, value, out);
            } else if (value.isArray()) {
                out.put(key, value.toString());
            } else {
                out.put(key, scalarText(value));
            }
        }
    }

    /**
     * Recursively reconstructs a nested {@link ObjectNode} tree from a dot-notation flat map
     * (e.g. {@code "user.address.city" -> "Seoul"} becomes {@code {"user":{"address":{"city":"Seoul"}}}}).
     */
    public static ObjectNode unflatten(Map<String, String> flatRow) {
        ObjectNode root = MAPPER.createObjectNode();
        if (flatRow == null) {
            return root;
        }
        for (Map.Entry<String, String> entry : flatRow.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.isBlank()) {
                continue;
            }
            String[] segments = key.split("\\.");
            insertPathRecursive(root, segments, 0, entry.getValue());
        }
        return root;
    }

    private static void insertPathRecursive(ObjectNode current, String[] segments, int index, String value) {
        String segment = segments[index];
        if (index == segments.length - 1) {
            current.put(segment, value == null ? "" : value);
            return;
        }
        JsonNode existing = current.get(segment);
        ObjectNode child;
        if (existing instanceof ObjectNode obj) {
            child = obj;
        } else {
            child = current.putObject(segment);
        }
        insertPathRecursive(child, segments, index + 1, value);
    }

    private static String scalarText(JsonNode node) {
        return node == null || node.isNull() ? "" : node.asText();
    }
}
