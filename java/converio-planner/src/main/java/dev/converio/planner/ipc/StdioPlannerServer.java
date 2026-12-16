package dev.converio.planner.ipc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.planner.engine.RoutePlannerEngine;
import dev.converio.planner.model.PlannerModels.RouteGraphSnapshot;
import dev.converio.planner.model.PlannerModels.RoutePlanQuery;
import dev.converio.planner.model.PlannerModels.RoutePlanResult;
import dev.converio.planner.model.PlannerModels.RoutePlanThroughQuery;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Zero-network line-delimited JSON (NDJSON) stdio worker for the Converio hybrid planning seam.
 *
 * <p>Supported operations:
 * <ul>
 *   <li>{@code ping} — returns protocol version and Java runtime metadata.</li>
 *   <li>{@code loadGraph} — registers and caches a converter edge graph under {@code graphId}.</li>
 *   <li>{@code plan} — plans a route against a cached {@code graphId}.</li>
 *   <li>{@code planThrough} — plans an envelope route against a cached {@code graphId}.</li>
 *   <li>{@code shutdown} — acknowledges and terminates the worker loop cleanly.</li>
 * </ul>
 */
public final class StdioPlannerServer {
    public static final int PROTOCOL_VERSION = 1;
    private static final int MAX_CACHED_GRAPHS = 64;

    private final ObjectMapper mapper = new ObjectMapper();
    private final Map<String, RoutePlannerEngine> graphCache = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, RoutePlannerEngine> eldest) {
            return size() > MAX_CACHED_GRAPHS;
        }
    };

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
            String op = req.path("op").asText("");
            return switch (op) {
                case "ping" -> handlePing();
                case "loadGraph" -> handleLoadGraph(req);
                case "plan" -> handlePlan(req);
                case "planThrough" -> handlePlanThrough(req);
                case "shutdown" -> {
                    ObjectNode ok = mapper.createObjectNode();
                    ok.put("ok", true);
                    ok.put("shutdown", true);
                    yield ok;
                }
                default -> error("unknown_op", "Unsupported operation: " + op);
            };
        } catch (Exception ex) {
            return error("protocol_error", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
    }

    private ObjectNode handlePing() {
        ObjectNode ok = mapper.createObjectNode();
        ok.put("ok", true);
        ok.put("protocolVersion", PROTOCOL_VERSION);
        ok.put("engine", "converio-java-planner");
        ok.put("javaVersion", System.getProperty("java.version", "unknown"));
        return ok;
    }

    private ObjectNode handleLoadGraph(JsonNode req) throws IOException {
        RouteGraphSnapshot snapshot = mapper.treeToValue(req, RouteGraphSnapshot.class);
        if (snapshot.graphId() == null || snapshot.graphId().isBlank()) {
            return error("invalid_graph", "graphId is required");
        }
        graphCache.put(snapshot.graphId(), new RoutePlannerEngine(snapshot));
        ObjectNode ok = mapper.createObjectNode();
        ok.put("ok", true);
        ok.put("graphId", snapshot.graphId());
        ok.put("edgeCount", snapshot.edges() == null ? 0 : snapshot.edges().size());
        return ok;
    }

    private ObjectNode handlePlan(JsonNode req) throws IOException {
        String graphId = req.path("graphId").asText("");
        RoutePlannerEngine engine = graphCache.get(graphId);
        if (engine == null) {
            return error("graph_not_loaded", "Graph not loaded: " + graphId);
        }
        RoutePlanQuery query = mapper.treeToValue(req, RoutePlanQuery.class);
        RoutePlanResult result = engine.plan(query);
        return routeResponse(result);
    }

    private ObjectNode handlePlanThrough(JsonNode req) throws IOException {
        String graphId = req.path("graphId").asText("");
        RoutePlannerEngine engine = graphCache.get(graphId);
        if (engine == null) {
            return error("graph_not_loaded", "Graph not loaded: " + graphId);
        }
        RoutePlanThroughQuery query = mapper.treeToValue(req, RoutePlanThroughQuery.class);
        RoutePlanResult result = engine.planThrough(query);
        return routeResponse(result);
    }

    private ObjectNode routeResponse(RoutePlanResult result) {
        ObjectNode ok = mapper.createObjectNode();
        ok.put("ok", true);
        ok.put("found", result != null);
        if (result != null) {
            ok.set("route", mapper.valueToTree(result));
        }
        return ok;
    }

    private ObjectNode error(String code, String message) {
        ObjectNode err = mapper.createObjectNode();
        err.put("ok", false);
        err.put("errorCode", code);
        err.put("error", message);
        return err;
    }
}
