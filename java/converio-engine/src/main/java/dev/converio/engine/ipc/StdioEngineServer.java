package dev.converio.engine.ipc;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.engine.concurrency.BoundedConversionExecutor;
import dev.converio.engine.concurrency.BoundedConversionExecutor.ExecutorSnapshot;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.EngineOverloadedException;
import dev.converio.engine.exception.ConverioException.ProtocolException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.registry.ConverterRegistry;
import dev.converio.engine.spi.FormatConverter;
import dev.converio.engine.spi.ProgressListener;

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
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Versioned zero-network NDJSON (line-delimited JSON) stdin/stdout server for the Converio Java 21 engine.
 *
 * <p>Protocol {@value #PROTOCOL_VERSION}:
 * Uses {@link BoundedConversionExecutor} (bounded {@code ArrayBlockingQueue}, {@code Semaphore},
 * {@code ConcurrentHashMap}, {@code ConcurrentLinkedDeque}) for backpressure and safe cancellation,
 * and {@link ReentrantLock} to serialize NDJSON frames onto stdout.
 */
public final class StdioEngineServer {
    public static final int PROTOCOL_VERSION = 1;
    public static final String ENGINE_NAME = "converio-java-engine";
    public static final String ENGINE_VERSION = "1.0.0";

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final ConverterRegistry registry;
    private final ObjectMapper mapper = new ObjectMapper();

    public StdioEngineServer(ConverterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry");
    }

    public void serve(InputStream in, OutputStream out) throws IOException {
        try (BoundedConversionExecutor executor = new BoundedConversionExecutor()) {
            serve(in, out, executor);
        }
    }

    public void serve(InputStream in, OutputStream out, BoundedConversionExecutor executor) throws IOException {
        ReentrantLock writeLock = new ReentrantLock();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
             BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode parsed = tryParseObject(line);
                if (parsed == null) {
                    writeJsonLine(writer, writeLock, error(ErrorCode.PROTOCOL_ERROR, "Request must be a JSON object.", null, Map.of()));
                    continue;
                }

                String requestId = textOrNull(parsed, "requestId");
                String op = parsed.path("op").asText("");
                boolean streamProgress = parsed.path("streamProgress").asBoolean(false);

                if ("cancel".equals(op)) {
                    boolean cancelled = executor.cancel(requestId);
                    ObjectNode ack = okBase(requestId);
                    ack.put("type", "cancelAck");
                    ack.put("cancelled", cancelled);
                    writeJsonLine(writer, writeLock, ack);
                    continue;
                }

                if ("stats".equals(op)) {
                    writeJsonLine(writer, writeLock, handleStats(requestId, executor.snapshot()));
                    continue;
                }

                if ("convert".equals(op) && streamProgress) {
                    final String rawLine = line;
                    final String reqKey = requestId != null ? requestId : ("req-" + System.nanoTime());
                    ProgressListener listener = (fraction, stage, message) -> {
                        ObjectNode prog = mapper.createObjectNode();
                        prog.put("protocolVersion", PROTOCOL_VERSION);
                        prog.put("type", "progress");
                        if (requestId != null) {
                            prog.put("requestId", requestId);
                        }
                        prog.put("progress", Math.max(0.0, Math.min(1.0, fraction)));
                        prog.put("stage", stage);
                        if (message != null) {
                            prog.put("message", message);
                        }
                        try {
                            writeJsonLine(writer, writeLock, prog);
                        } catch (IOException ignored) {
                            Thread.currentThread().interrupt();
                        }
                    };
                    try {
                        executor.submit(reqKey, () -> {
                            ObjectNode response = handleLine(rawLine, listener);
                            response.put("type", "result");
                            writeJsonLine(writer, writeLock, response);
                            return null;
                        });
                    } catch (EngineOverloadedException ex) {
                        ObjectNode overloaded = error(ex.getErrorCode(), ex.getMessage(), requestId, ex.getDetails());
                        overloaded.put("type", "result");
                        writeJsonLine(writer, writeLock, overloaded);
                    }
                    continue;
                }

                if ("shutdown".equals(op)) {
                    executor.awaitInFlight();
                    ObjectNode ok = okBase(requestId);
                    ok.put("shutdown", true);
                    writeJsonLine(writer, writeLock, ok);
                    break;
                }

                ObjectNode response = handleLine(line, ProgressListener.NOOP);
                writeJsonLine(writer, writeLock, response);
            }
        }
    }

    public ObjectNode handleLine(String jsonLine) {
        return handleLine(jsonLine, ProgressListener.NOOP);
    }

    public ObjectNode handleLine(String jsonLine, ProgressListener progressListener) {
        String requestId = null;
        try {
            JsonNode req = mapper.readTree(jsonLine);
            if (req == null || !req.isObject()) {
                throw new ProtocolException(ErrorCode.PROTOCOL_ERROR, "Request must be a JSON object.");
            }
            requestId = textOrNull(req, "requestId");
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
                case "ping" -> handlePing(requestId);
                case "capabilities" -> handleCapabilities(requestId);
                case "convert" -> handleConvert(req, requestId, progressListener);
                case "shutdown" -> {
                    ObjectNode ok = okBase(requestId);
                    ok.put("shutdown", true);
                    yield ok;
                }
                default -> error(ErrorCode.PROTOCOL_ERROR, "Unsupported operation: " + op, requestId, Map.of("op", op));
            };
        } catch (ConverioException ex) {
            return error(ex.getErrorCode(), ex.getMessage(), requestId, ex.getDetails());
        } catch (IllegalArgumentException ex) {
            return error(ErrorCode.INVALID_INPUT, ex.getMessage(), requestId, Map.of());
        } catch (Exception ex) {
            return error(ErrorCode.PROTOCOL_ERROR,
                    ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage(),
                    requestId, Map.of());
        }
    }

    public ObjectNode handleCapabilities() {
        return handleCapabilities(null);
    }

    private ObjectNode handleCapabilities(String requestId) {
        ObjectNode ok = okBase(requestId);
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

        ObjectNode adjacency = mapper.createObjectNode();
        for (FormatId source : registry.supportedSourceFormats()) {
            ArrayNode targets = mapper.createArrayNode();
            for (FormatId target : registry.supportedTargets(source)) {
                targets.add(target.value());
            }
            adjacency.set(source.value(), targets);
        }
        ok.set("adjacency", adjacency);
        ok.put("totalFormats", registry.supportedFormats().size());
        ok.put("totalEdges", registry.edgeIndex().size());
        return ok;
    }

    private ObjectNode handlePing(String requestId) {
        ObjectNode ok = okBase(requestId);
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

    private ObjectNode handleStats(String requestId, ExecutorSnapshot snapshot) {
        ObjectNode ok = okBase(requestId);
        ok.set("executor", mapper.valueToTree(snapshot));
        return ok;
    }

    private ObjectNode handleConvert(JsonNode req, String requestId, ProgressListener progressListener) throws ConverioException {
        String inputPath = requireText(req, "inputPath");
        String outputPath = requireText(req, "outputPath");
        FormatId from = FormatId.of(requireText(req, "from"));
        FormatId to = FormatId.of(requireText(req, "to"));

        Map<String, Object> rawOptions = Map.of();
        if (req.has("options") && req.get("options").isObject()) {
            rawOptions = mapper.convertValue(req.get("options"), MAP_TYPE);
        }

        ConversionResult result = registry.dispatch(Path.of(inputPath), Path.of(outputPath), from, to, rawOptions, progressListener);
        ObjectNode ok = okBase(requestId);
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

    private JsonNode tryParseObject(String line) {
        try {
            JsonNode node = mapper.readTree(line);
            return (node != null && node.isObject()) ? node : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private void writeJsonLine(BufferedWriter writer, ReentrantLock lock, ObjectNode node) throws IOException {
        String serialized = mapper.writeValueAsString(node);
        lock.lock();
        try {
            writer.write(serialized);
            writer.newLine();
            writer.flush();
        } finally {
            lock.unlock();
        }
    }

    private static String textOrNull(JsonNode req, String field) {
        JsonNode node = req.get(field);
        return (node != null && node.isTextual() && !node.asText().isBlank()) ? node.asText() : null;
    }

    private static String requireText(JsonNode req, String field) throws ProtocolException {
        JsonNode node = req.get(field);
        if (node == null || !node.isTextual() || node.asText().isBlank()) {
            throw new ProtocolException(ErrorCode.PROTOCOL_ERROR, "Missing required string field: " + field);
        }
        return node.asText();
    }

    private ObjectNode okBase(String requestId) {
        ObjectNode node = mapper.createObjectNode();
        node.put("protocolVersion", PROTOCOL_VERSION);
        node.put("ok", true);
        if (requestId != null) {
            node.put("requestId", requestId);
        }
        return node;
    }

    private ObjectNode error(ErrorCode code, String message, String requestId, Map<String, Object> details) {
        ObjectNode node = mapper.createObjectNode();
        node.put("protocolVersion", PROTOCOL_VERSION);
        node.put("ok", false);
        if (requestId != null) {
            node.put("requestId", requestId);
        }
        node.put("errorCode", code.name());
        node.put("error", message == null ? code.name() : message);
        if (details != null && !details.isEmpty()) {
            node.set("details", mapper.valueToTree(details));
        }
        return node;
    }
}
