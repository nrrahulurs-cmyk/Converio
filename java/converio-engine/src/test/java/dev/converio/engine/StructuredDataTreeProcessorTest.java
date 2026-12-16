package dev.converio.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.engine.data.StructuredDataConverter;
import dev.converio.engine.data.StructuredDataTreeProcessor;
import dev.converio.engine.data.StructuredDataTreeProcessor.TreeMetrics;
import dev.converio.engine.exception.ConverioException.InvalidInputException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Demonstrates and verifies recursive tree processing in {@link StructuredDataTreeProcessor}
 * and its active participation in {@link StructuredDataConverter} conversions.
 */
class StructuredDataTreeProcessorTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void recursiveAnalysisComputesExactNodeCountLeafCountDepthAndDistinctKeys() throws Exception {
        JsonNode tree = mapper.readTree("""
                {
                  "service": "Converio",
                  "engine": {
                    "runtime": "Java 21",
                    "modules": ["planner", "engine"]
                  }
                }
                """);

        TreeMetrics metrics = StructuredDataTreeProcessor.analyze(tree);
        assertEquals(4, metrics.maxDepth());
        assertEquals(4, metrics.leafCount()); // "Converio", "Java 21", "planner", "engine"
        assertEquals(7, metrics.nodeCount()); // root + engine + modules + 4 leaves
        assertEquals(Set.of("service", "engine", "runtime", "modules"), metrics.distinctKeys());
    }

    @Test
    void recursiveFlattenAndUnflattenRoundTripArbitraryNesting() throws Exception {
        JsonNode nested = mapper.readTree("""
                {
                  "id": "42",
                  "user": {
                    "name": "Ada",
                    "address": {
                      "city": "London",
                      "country": "UK"
                    }
                  }
                }
                """);

        Map<String, String> flat = StructuredDataTreeProcessor.flatten(nested);
        assertEquals("42", flat.get("id"));
        assertEquals("Ada", flat.get("user.name"));
        assertEquals("London", flat.get("user.address.city"));
        assertEquals("UK", flat.get("user.address.country"));

        ObjectNode reconstructed = StructuredDataTreeProcessor.unflatten(flat);
        assertEquals("Ada", reconstructed.at("/user/name").asText());
        assertEquals("London", reconstructed.at("/user/address/city").asText());
        assertEquals("UK", reconstructed.at("/user/address/country").asText());
    }

    @Test
    void recursiveDepthGuardRejectsExcessivelyDeepTreesAndConverterPublishesTreeMetrics(@TempDir Path tmp) throws Exception {
        // Build a 10-level nested tree and verify maxDepth = 5 rejects it cleanly.
        ObjectNode root = mapper.createObjectNode();
        ObjectNode cursor = root;
        for (int i = 0; i < 10; i++) {
            cursor = cursor.putObject("level" + i);
        }
        cursor.put("leaf", "deep");

        InvalidInputException ex = assertThrows(InvalidInputException.class,
                () -> StructuredDataTreeProcessor.validateDepth(root, 5));
        assertEquals(ErrorCode.INVALID_INPUT, ex.getErrorCode());

        // Verify StructuredDataConverter actively populates recursive tree metrics on real file conversions.
        Path src = tmp.resolve("metrics.json");
        Path dst = tmp.resolve("metrics.yaml");
        Files.writeString(src, """
                {"app": "Converio", "nested": {"tier": "hybrid", "version": 21}}
                """);
        StructuredDataConverter converter = new StructuredDataConverter();
        ConversionResult result = converter.convert(new ConversionRequest<>(
                src, dst, FormatId.of("json"), FormatId.of("yaml"), DataOptions.defaults()));

        assertEquals(3, result.metadata().get("treeMaxDepth"));
        assertEquals(3, result.metadata().get("treeLeafCount"));
        assertEquals(4, result.metadata().get("distinctFieldCount"));
    }
}
