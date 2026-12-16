package dev.converio.planner.engine;

import dev.converio.planner.model.PlannerModels.RouteEdgeSpec;
import dev.converio.planner.model.PlannerModels.RouteGraphSnapshot;
import dev.converio.planner.model.PlannerModels.RoutePlanQuery;
import dev.converio.planner.model.PlannerModels.RoutePlanResult;
import dev.converio.planner.model.PlannerModels.RoutePlanStep;
import dev.converio.planner.model.PlannerModels.RoutePlanThroughQuery;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Clean-room Java 21 implementation of Filee's bounded multi-hop Dijkstra route planner.
 *
 * <p>Preserves exact parity with {@code Filee.Core.Conversion.RoutePlanner}:
 * <ul>
 *   <li>Maximum {@value #MAX_STEPS} hops per ordinary Dijkstra search.</li>
 *   <li>Deterministic tie-breaking: {@code (cost, hops, insertionOrder)}.</li>
 *   <li>Edge guards: {@code imageSourcesOnly}, {@code notForImageSources}, {@code directOnly},
 *       {@code unshaped}, and {@code sources}.</li>
 *   <li>Specialized modes: metadata-only, OCR (+ {@code ocrThrough}), caption+translate, translate
 *       (direct, e-book via EPUB, self-translate), upscale (+ PNG fallback), frames/motionPhoto/livePhoto/caption,
 *       same-format self-edge, and envelope {@code planThrough}.</li>
 * </ul>
 */
public final class RoutePlannerEngine {
    public static final int MAX_STEPS = 3;

    private static final Set<String> EBOOK_TRANSLATE_SOURCES = Set.of("azw3", "mobi", "azw", "prc");

    private final Map<String, List<RouteEdgeSpec>> edgesFrom;
    private final Set<String> imageFormats;

    public RoutePlannerEngine(RouteGraphSnapshot snapshot) {
        this.edgesFrom = new HashMap<>();
        this.imageFormats = new HashSet<>();
        if (snapshot.imageFormats() != null) {
            for (String fmt : snapshot.imageFormats()) {
                if (fmt != null) {
                    this.imageFormats.add(fmt.toLowerCase(Locale.ROOT));
                }
            }
        }
        if (snapshot.edges() != null) {
            for (RouteEdgeSpec raw : snapshot.edges()) {
                RouteEdgeSpec edge = raw.normalized();
                this.edgesFrom.computeIfAbsent(edge.from(), k -> new ArrayList<>()).add(edge);
            }
        }
    }

    public RoutePlanResult plan(RoutePlanQuery query) {
        return plan(
                query.from(), query.to(),
                query.frames(), query.shaping(), query.motionPhoto(), query.livePhoto(),
                query.ocr(), query.caption(), query.translate(), query.metadata(),
                query.upscale(), query.ocrThrough()
        );
    }

    public RoutePlanResult plan(
            String fromRaw, String toRaw,
            boolean frames, boolean shaping, boolean motionPhoto, boolean livePhoto,
            boolean ocr, boolean caption, boolean translate, boolean metadata,
            boolean upscale, String ocrThrough
    ) {
        String from = fromRaw.toLowerCase(Locale.ROOT);
        String to = toRaw.toLowerCase(Locale.ROOT);

        // Metadata-only route: exact self-edge marked metadata, no other engine may re-encode.
        if (metadata) {
            if (!from.equals(to)) {
                return null;
            }
            RouteEdgeSpec writer = minByCost(edgesFrom(from).stream()
                    .filter(e -> e.to().equals(to) && e.metadata())
                    .toList());
            if (writer == null) {
                return null;
            }
            return new RoutePlanResult(List.of(new RoutePlanStep(
                    writer.converterIndex(), writer.converterId(), from, to,
                    false, false, false, false, false, false, true, false
            )), writer.cost());
        }

        if (ocr) {
            return planWithOcr(from, to, shaping, ocrThrough);
        }

        // Captions, then translated: Whisper writes SRT/TXT, then translator rewrites same format.
        if (caption && translate) {
            RoutePlanResult captioned = plan(from, to, false, false, false, false, false, true, false, false, false, null);
            RouteEdgeSpec translator = minByCost(edgesFrom(to).stream()
                    .filter(e -> e.to().equals(to) && e.translate())
                    .toList());
            if (captioned == null || translator == null) {
                return null;
            }
            List<RoutePlanStep> combined = new ArrayList<>(captioned.steps());
            combined.add(new RoutePlanStep(
                    translator.converterIndex(), translator.converterId(), to, to,
                    false, false, false, false, false, true, false, false
            ));
            return new RoutePlanResult(combined, captioned.cost() + translator.cost());
        }

        if (translate) {
            return planWithTranslate(from, to, shaping);
        }

        if (upscale) {
            RouteEdgeSpec direct = minByCost(edgesFrom(from).stream()
                    .filter(e -> e.to().equals(to) && e.upscale())
                    .toList());
            if (direct != null) {
                return new RoutePlanResult(List.of(new RoutePlanStep(
                        direct.converterIndex(), direct.converterId(), from, to,
                        false, false, false, false, false, false, false, true
                )), direct.cost());
            }

            RoutePlanResult toPng = plan(from, "png", false, shaping, false, false, false, false, false, false, false, null);
            if (toPng != null) {
                RouteEdgeSpec fromPng = minByCost(edgesFrom("png").stream()
                        .filter(e -> e.to().equals(to) && e.upscale())
                        .toList());
                if (fromPng != null) {
                    List<RoutePlanStep> combined = new ArrayList<>(toPng.steps());
                    combined.add(new RoutePlanStep(
                            fromPng.converterIndex(), fromPng.converterId(), "png", to,
                            false, false, false, false, false, false, false, true
                    ));
                    return new RoutePlanResult(combined, toPng.cost() + fromPng.cost());
                }
            }
            return null;
        }

        if (frames || motionPhoto || livePhoto || caption) {
            boolean useMotion = motionPhoto && !frames;
            boolean useLive = livePhoto && !frames && !useMotion;
            boolean useCaption = caption && !frames && !useMotion && !useLive;

            RouteEdgeSpec special = minByCost(edgesFrom(from).stream()
                    .filter(e -> e.to().equals(to) && (frames ? e.frameSequence()
                            : useMotion ? e.motionPhoto()
                            : useLive ? e.livePhoto()
                            : useCaption && e.caption()))
                    .toList());
            if (special == null) {
                return null;
            }
            return new RoutePlanResult(List.of(new RoutePlanStep(
                    special.converterIndex(), special.converterId(), from, to,
                    frames, false, useMotion, useLive, useCaption, false, false, false
            )), special.cost());
        }

        // Same-format conversions require an explicit ordinary self-edge.
        if (from.equals(to)) {
            RouteEdgeSpec best = minByCost(edgesFrom(from).stream()
                    .filter(e -> e.to().equals(to)
                            && !e.frameSequence() && !e.motionPhoto() && !e.livePhoto()
                            && !e.ocr() && !e.caption() && !e.translate()
                            && !e.metadata() && !e.upscale())
                    .toList());
            if (best == null) {
                return null;
            }
            return new RoutePlanResult(List.of(new RoutePlanStep(
                    best.converterIndex(), best.converterId(), from, to,
                    false, false, false, false, false, false, false, false
            )), best.cost());
        }

        boolean imageSource = imageFormats.contains(from);

        record State(String format, int hops) {
        }
        record Prev(String format, int hops, RoutePlanStep step) {
        }
        record QueueEntry(State state, int cost, int hops, int order) implements Comparable<QueueEntry> {
            @Override
            public int compareTo(QueueEntry other) {
                int c = Integer.compare(this.cost, other.cost);
                if (c != 0) return c;
                c = Integer.compare(this.hops, other.hops);
                if (c != 0) return c;
                return Integer.compare(this.order, other.order);
            }
        }

        State start = new State(from, 0);
        Map<State, Integer> dist = new HashMap<>();
        dist.put(start, 0);
        Map<State, Prev> prev = new HashMap<>();
        PriorityQueue<QueueEntry> queue = new PriorityQueue<>();
        queue.add(new QueueEntry(start, 0, 0, 0));
        int order = 0;
        State end = null;
        Map<String, Integer> settled = new HashMap<>();

        while (!queue.isEmpty()) {
            QueueEntry entry = queue.poll();
            State state = entry.state();
            if (entry.cost() > dist.get(state)) {
                continue;
            }
            String node = state.format();
            int used = state.hops();
            if (node.equals(to)) {
                end = state;
                break;
            }
            Integer fewest = settled.get(node);
            if (used >= MAX_STEPS || (fewest != null && fewest <= used)) {
                continue;
            }
            settled.put(node, used);

            boolean last = used + 1 == MAX_STEPS;
            for (RouteEdgeSpec edge : edgesFrom(node)) {
                if (last && !edge.to().equals(to)) {
                    continue;
                }
                if (edge.to().equals(edge.from())
                        || edge.frameSequence() || edge.motionPhoto() || edge.livePhoto()
                        || edge.ocr() || edge.translate() || edge.caption() || edge.upscale()
                        || (edge.imageSourcesOnly() && !imageSource)
                        || (edge.notForImageSources() && imageSource)
                        || (edge.unshaped() && shaping)
                        || (edge.sources() != null && !edge.sources().contains(from))
                        || (edge.directOnly() && (!node.equals(from) || !edge.to().equals(to)))) {
                    continue;
                }
                int nextCost = entry.cost() + edge.cost();
                State next = new State(edge.to(), used + 1);
                Integer reached = settled.get(edge.to());
                if (reached != null && reached <= used + 1) {
                    continue;
                }
                Integer known = dist.get(next);
                if (known != null && known <= nextCost) {
                    continue;
                }
                dist.put(next, nextCost);
                RoutePlanStep step = new RoutePlanStep(
                        edge.converterIndex(), edge.converterId(), edge.from(), edge.to(),
                        false, edge.unshaped(), false, false, false, false, false, false
                );
                prev.put(next, new Prev(node, used, step));
                queue.add(new QueueEntry(next, nextCost, next.hops(), ++order));
            }
        }

        if (end == null) {
            return null;
        }

        List<RoutePlanStep> steps = new ArrayList<>();
        State cursor = end;
        while (!cursor.equals(start)) {
            Prev p = prev.get(cursor);
            steps.add(p.step());
            cursor = new State(p.format(), p.hops());
        }
        Collections.reverse(steps);
        return new RoutePlanResult(steps, dist.get(end));
    }

    public RoutePlanResult planThrough(RoutePlanThroughQuery query) {
        String from = query.from().toLowerCase(Locale.ROOT);
        String through = query.through().toLowerCase(Locale.ROOT);
        String to = query.to().toLowerCase(Locale.ROOT);

        RouteEdgeSpec open = minByCost(edgesFrom(from).stream()
                .filter(e -> e.to().equals(through) && !e.to().equals(from))
                .toList());
        if (open == null) {
            return null;
        }
        RoutePlanStep step = new RoutePlanStep(
                open.converterIndex(), open.converterId(), from, through,
                false, false, false, false, false, false, false, false
        );
        if (through.equals(to)
                && !(query.frames() || query.motionPhoto() || query.livePhoto()
                || query.ocr() || query.caption() || query.translate()
                || query.upscale() || query.reprocess())) {
            return new RoutePlanResult(List.of(step), open.cost());
        }
        RoutePlanResult rest = plan(
                through, to,
                query.frames(), query.shaping(), query.motionPhoto(), query.livePhoto(),
                query.ocr(), query.caption(), query.translate(), false,
                query.upscale(), null
        );
        if (rest == null) {
            return null;
        }
        List<RoutePlanStep> combined = new ArrayList<>(1 + rest.steps().size());
        combined.add(step);
        combined.addAll(rest.steps());
        return new RoutePlanResult(combined, open.cost() + rest.cost());
    }

    private RoutePlanResult planWithTranslate(String from, String to, boolean shaping) {
        RouteEdgeSpec direct = minByCost(edgesFrom(from).stream()
                .filter(e -> e.to().equals(to) && e.translate())
                .toList());
        if (direct != null) {
            return new RoutePlanResult(List.of(new RoutePlanStep(
                    direct.converterIndex(), direct.converterId(), from, to,
                    false, false, false, false, false, true, false, false
            )), direct.cost());
        }

        if (EBOOK_TRANSLATE_SOURCES.contains(from)) {
            RouteEdgeSpec toEpub = minByCost(edgesFrom(from).stream()
                    .filter(e -> e.to().equals("epub") && e.translate())
                    .toList());
            if (toEpub == null) {
                return null;
            }
            RoutePlanStep translateStep = new RoutePlanStep(
                    toEpub.converterIndex(), toEpub.converterId(), from, "epub",
                    false, false, false, false, false, true, false, false
            );
            if ("epub".equals(to)) {
                return new RoutePlanResult(List.of(translateStep), toEpub.cost());
            }
            RoutePlanResult rest = plan("epub", to, false, shaping, false, false, false, false, false, false, false, null);
            if (rest == null) {
                return null;
            }
            List<RoutePlanStep> combined = new ArrayList<>(1 + rest.steps().size());
            combined.add(translateStep);
            combined.addAll(rest.steps());
            return new RoutePlanResult(combined, toEpub.cost() + rest.cost());
        }

        RouteEdgeSpec selfTranslate = minByCost(edgesFrom(from).stream()
                .filter(e -> e.to().equals(from) && e.translate())
                .toList());
        if (selfTranslate != null) {
            RoutePlanStep translateStep = new RoutePlanStep(
                    selfTranslate.converterIndex(), selfTranslate.converterId(), from, from,
                    false, false, false, false, false, true, false, false
            );
            RoutePlanResult rest = plan(from, to, false, shaping, false, false, false, false, false, false, false, null);
            if (rest != null) {
                List<RoutePlanStep> combined = new ArrayList<>(1 + rest.steps().size());
                combined.add(translateStep);
                combined.addAll(rest.steps());
                return new RoutePlanResult(combined, selfTranslate.cost() + rest.cost());
            }
        }

        return null;
    }

    private RoutePlanResult planWithOcr(String from, String to, boolean shaping, String throughRaw) {
        List<RoutePlanStep> steps = new ArrayList<>();
        int cost = 0;
        String source = from;
        String through = throughRaw != null ? throughRaw.toLowerCase(Locale.ROOT)
                : (ocrEdge(from) == null ? "png" : null);

        if (through != null) {
            if (!imageFormats.contains(from)) {
                return null;
            }
            RoutePlanResult first = plan(from, through, false, shaping, false, false, false, false, false, false, false, null);
            if (first == null) {
                return null;
            }
            steps.addAll(first.steps());
            cost += first.cost();
            source = through;
        }

        RouteEdgeSpec ocr = ocrEdge(source);
        if (ocr == null) {
            return null;
        }
        steps.add(new RoutePlanStep(
                ocr.converterIndex(), ocr.converterId(), source, "pdf",
                false, false, false, false, false, false, false, false
        ));
        cost += ocr.cost();

        if (!"pdf".equals(to)) {
            RoutePlanResult rest = plan("pdf", to, false, shaping, false, false, false, false, false, false, false, null);
            if (rest == null) {
                return null;
            }
            steps.addAll(rest.steps());
            cost += rest.cost();
        }
        return new RoutePlanResult(steps, cost);
    }

    private RouteEdgeSpec ocrEdge(String from) {
        return minByCost(edgesFrom(from).stream()
                .filter(e -> e.ocr() && "pdf".equals(e.to()))
                .toList());
    }

    private List<RouteEdgeSpec> edgesFrom(String format) {
        return edgesFrom.getOrDefault(format, List.of());
    }

    private static RouteEdgeSpec minByCost(List<RouteEdgeSpec> candidates) {
        return candidates.stream()
                .min(Comparator.comparingInt(RouteEdgeSpec::cost))
                .orElse(null);
    }
}
