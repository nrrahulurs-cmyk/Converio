package dev.converio.planner.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Immutable Java 21 DTO contracts shared between the .NET 10 host and the Java 21 planning engine
 * over line-delimited JSON (NDJSON) stdio IPC.
 */
public final class PlannerModels {
    private PlannerModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RouteEdgeSpec(
            int converterIndex,
            String converterId,
            String from,
            String to,
            int cost,
            boolean imageSourcesOnly,
            boolean notForImageSources,
            boolean directOnly,
            boolean frameSequence,
            boolean unshaped,
            boolean motionPhoto,
            boolean livePhoto,
            boolean ocr,
            boolean caption,
            boolean translate,
            boolean metadata,
            boolean upscale,
            List<String> sources
    ) {
        public RouteEdgeSpec normalized() {
            String normFrom = from == null ? "" : from.toLowerCase(Locale.ROOT);
            String normTo = to == null ? "" : to.toLowerCase(Locale.ROOT);
            List<String> normSources = sources == null
                    ? null
                    : sources.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
            return new RouteEdgeSpec(
                    converterIndex, converterId, normFrom, normTo, cost,
                    imageSourcesOnly, notForImageSources, directOnly, frameSequence,
                    unshaped, motionPhoto, livePhoto, ocr, caption, translate, metadata, upscale,
                    normSources
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RouteGraphSnapshot(
            String graphId,
            Set<String> imageFormats,
            List<RouteEdgeSpec> edges
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoutePlanQuery(
            String from,
            String to,
            boolean frames,
            boolean shaping,
            boolean motionPhoto,
            boolean livePhoto,
            boolean ocr,
            boolean caption,
            boolean translate,
            boolean metadata,
            boolean upscale,
            String ocrThrough
    ) {
        public static RoutePlanQuery simple(String from, String to) {
            return new RoutePlanQuery(from, to, false, false, false, false, false, false, false, false, false, null);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoutePlanThroughQuery(
            String from,
            String through,
            String to,
            boolean frames,
            boolean shaping,
            boolean motionPhoto,
            boolean livePhoto,
            boolean ocr,
            boolean caption,
            boolean translate,
            boolean upscale,
            boolean reprocess
    ) {
    }

    public record RoutePlanStep(
            int converterIndex,
            String converterId,
            String from,
            String to,
            boolean frameSequence,
            boolean unshaped,
            boolean motionPhoto,
            boolean livePhoto,
            boolean caption,
            boolean translate,
            boolean metadata,
            boolean upscale
    ) {
        public static RoutePlanStep plain(RouteEdgeSpec edge) {
            return new RoutePlanStep(
                    edge.converterIndex(), edge.converterId(), edge.from(), edge.to(),
                    false, false, false, false, false, false, false, false
            );
        }
    }

    public record RoutePlanResult(
            List<RoutePlanStep> steps,
            int cost
    ) {
    }
}
