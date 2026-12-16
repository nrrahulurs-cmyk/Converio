package dev.converio.engine.ipc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ProtocolException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.registry.ConverterRegistry;
import dev.converio.engine.spi.FormatConverter;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;

/**
 * Versioned zero-network NDJSON (line-delimited JSON) stdin/stdout server for the Converio Java 21 engine.
 *
 * <p>Protocol {@value #PROTOCOL_VERSION}:
 * Every request JSON object must declare {@code "op"} and (when specified) {@code "protocolVersion": 1}.
 * Every response echoes {@code "protocolVersion": 1}, {@code "ok": boolean}, and either payload fields or
 * structured {@code "errorCode"} + {@code "error"} details.
 */
public final class StdioEngineServer {
    public static final int PROTOCOL_VERSION = 1;
    public static final String ENGINE_NAME = "converio-java-engine";
    public static final String ENGINE_VERSION = "1.0.0";

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ConverterRegistry registry;
    private final ObjectMapper mapper = new ObjectMapper();

    public StdioEngineServer(ConverterRegistry registry) {
        this.registry = registry;
    }

    public void serve(InputStream in, OutputStream out) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                ObjectNode response = handleLine(line);
                writer.write(mapper.writeValueAsString(response));
                writer.newLine();
                writer.flush();
                if (response.path("shutdown").asBoolean(false)) {
                    break;
                }
            }
        }
    }

    public ObjectNode handleLine(String jsonLine) {
        try {
            JsonNode req = mapper.readTree(jsonLine);
            if (req == null || !req.isObject()) {
                throw new ProtocolException(ErrorCode.PROTOCOL_ERROR, "Request must be a JSON object.");
            }
            if (req.has("protocolVersion")) {
                int version = req.path("protocolVersion").asInt(-1);
                if (version != PROTOCOL_VERSION) {
                    throw new ProtocolException(
                            ErrorCode.PROTOCOL_VERSION_UNSUPPORTED,
                            "Unsupported protocolVersion " + version + " (expected " + PROTOCOL_VERSION + ")."
                    );
                }
            }
            String op = req.path("op").asText("");
            return switch (op) {
                case "ping" -> handlePing();
                case "capabilities" -> handleCapabilities();
                case "convert" -> handleConvert(req);
                case "shutdown" -> {
                    ObjectNode ok = okBase();
                    ok.put("shutdown", true);
                    yield ok;
                }
                default -> error(ErrorCode.PROTOCOL_ERROR, "Unsupported operation: " + op);
            };
        } catch (ConverioException ex) {
            return error(ex.getErrorCode(), ex.getMessage());
        } catch (IllegalArgumentException ex) {
            return error(ErrorCode.INVALID_INPUT, ex.getMessage());
        } catch (Exception ex) {
            return error(ErrorCode.PROTOCOL_ERROR, ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    public ObjectNode handleCapabilities() {
        ObjectNode ok = okBase();
        ArrayNode converters = mapper.createArrayNode();
        for (FormatConverter<?> converter : registry.converters()) {
            ObjectNode cNode = mapper.createObjectNode();
            cNode.put("id", converter.id());
            cNode.put("displayName", converter.displayName());
            ArrayNode edges = mapper.createArrayNode();
            for (ConversionEdge edge : converter.supportedEdges()) {
                ObjectNode eNode = mapper.createObjectNode();
                eNode.put("from", edge.from().value());
                eNode.put("to", edge.to().value());
                edges.add(eNode);
            }
            cNode.set("edges", edges);
            converters.add(cNode);
        }
        ok.set("converters", converters);
        ok.put("totalEdges", registry.edgeIndex().size());
        return ok;
    }

    private ObjectNode handlePing() {
        ObjectNode ok = okBase();
        ok.put("engine", ENGINE_NAME);
        ok.put("version", ENGINE_VERSION);
        ok.put("javaVersion", System.getProperty("java.version", "unknown"));
        ArrayNode ids = mapper.createArrayNode();
        for (FormatConverter<?> converter : registry.converters()) {
            ids.add(converter.id());
        }
        ok.set("converters", ids);
        return ok;
    }

    private ObjectNode handleConvert(JsonNode req) throws ConverioException {
        String inputPath = requireText(req, "inputPath");
        String outputPath = requireText(req, "outputPath");
        FormatId from = FormatId.of(requireText(req, "from"));
        FormatId to = FormatId.of(requireText(req, "to"));

        Map<String, Object> rawOptions = Map.of();
        if (req.has("options") && req.get("options").isObject()) {
            rawOptions = mapper.convertValue(req.get("options"), MAP_TYPE);
        }

        ConversionResult result = registry.dispatch(Path.of(inputPath), Path.of(outputPath), from, to, rawOptions);
        ObjectNode ok = okBase();
        ok.put("converterId", result.converterId());
        ok.put("from", result.from());
        ok.put("to", result.to());
        ok.put("outputPath", result.outputPath());
        ok.put("bytesWritten", result.bytesWritten());
        ok.put("durationMs", result.durationMs());
        ok.put("sha256", result.sha256());
        ok.set("metadata", mapper.valueToTree(result.metadata()));
        return ok;
    }

    private static String requireText(JsonNode req, String field) throws ProtocolException {
        JsonNode node = req.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new ProtocolException(ErrorCode.PROTOCOL_ERROR, "Missing required string field: " + field);
        }
        return node.asText();
    }

    private ObjectNode okBase() {
        ObjectNode node = mapper.createObjectNode();
        node.put("protocolVersion", PROTOCOL_VERSION);
        node.put("ok", true);
        return node;
    }

    private ObjectNode error(ErrorCode code, String message) {
        ObjectNode node = mapper.createObjectNode();
        node.put("protocolVersion", PROTOCOL_VERSION);
        node.put("ok", false);
        node.put("errorCode", code.name());
        node.put("error", message == null ? code.name() : message);
        return node;
    }
}
