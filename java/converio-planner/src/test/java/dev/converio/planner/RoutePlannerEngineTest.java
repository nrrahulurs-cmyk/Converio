package dev.converio.planner;

import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.planner.engine.RoutePlannerEngine;
import dev.converio.planner.ipc.StdioPlannerServer;
import dev.converio.planner.model.PlannerModels.RouteEdgeSpec;
import dev.converio.planner.model.PlannerModels.RouteGraphSnapshot;
import dev.converio.planner.model.PlannerModels.RoutePlanQuery;
import dev.converio.planner.model.PlannerModels.RoutePlanResult;
import dev.converio.planner.model.PlannerModels.RoutePlanStep;
import dev.converio.planner.model.PlannerModels.RoutePlanThroughQuery;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class RoutePlannerEngineTest {
    private static final Set<String> IMAGE_FORMATS = Set.of("png", "jpg", "webp", "heic", "icns");

    private static RouteEdgeSpec edge(int idx, String id, String from, String to, int cost) {
        return new RouteEdgeSpec(idx, id, from, to, cost,
                false, false, false, false, false, false, false, false, false, false, false, false, null);
    }

    @Test
    void directAndMultiHopRoutesRespectMaxStepsAndCost() {
        RouteGraphSnapshot snap = new RouteGraphSnapshot("g1", IMAGE_FORMATS, List.of(
                edge(0, "rhwp", "hwpx", "pdf", 10),
                edge(1, "pdfium", "pdf", "png", 10),
                edge(2, "magick", "png", "webp", 10),
                edge(3, "extra", "webp", "avif", 10)
        ));
        RoutePlannerEngine engine = new RoutePlannerEngine(snap);

        RoutePlanResult twoHop = engine.plan(RoutePlanQuery.simple("hwpx", "png"));
        assertNotNull(twoHop);
        assertEquals(20, twoHop.cost());
        assertEquals(List.of("hwpx->pdf", "pdf->png"),
                twoHop.steps().stream().map(s -> s.from() + "->" + s.to()).toList());

        RoutePlanResult threeHop = engine.plan(RoutePlanQuery.simple("hwpx", "webp"));
        assertNotNull(threeHop);
        assertEquals(3, threeHop.steps().size());

        // 4 hops exceeds MAX_STEPS = 3
        assertNull(engine.plan(RoutePlanQuery.simple("hwpx", "avif")));
    }

    @Test
    void imageSourceAndDirectOnlyGuardsAreEnforced() {
        RouteEdgeSpec trace = new RouteEdgeSpec(0, "trace", "png", "svg", 40,
                true, false, false, false, false, false, false, false, false, false, false, false, null);
        RouteEdgeSpec renderPdf = edge(1, "render", "pdf", "png", 10);
        RouteEdgeSpec renderIcns = edge(1, "render", "icns", "png", 10);
        RouteEdgeSpec slides = new RouteEdgeSpec(2, "slides", "pdf", "pptx", 10,
                false, false, true, false, false, false, false, false, false, false, false, false, null);
        RouteEdgeSpec docxToPdf = edge(3, "word", "docx", "pdf", 10);

        RoutePlannerEngine engine = new RoutePlannerEngine(
                new RouteGraphSnapshot("g2", IMAGE_FORMATS, List.of(trace, renderPdf, renderIcns, slides, docxToPdf)));

        assertNotNull(engine.plan(RoutePlanQuery.simple("icns", "svg")));
        assertNull(engine.plan(RoutePlanQuery.simple("pdf", "svg")));
        assertNotNull(engine.plan(RoutePlanQuery.simple("pdf", "pptx")));
        assertNull(engine.plan(RoutePlanQuery.simple("docx", "pptx")));
    }

    @Test
    void unshapedAndOcrAndTranslateAndUpscaleModesMatchFilee() {
        RouteEdgeSpec hwpxWrite = edge(0, "hwpx-writer", "docx", "hwpx", 10);
        RouteEdgeSpec rhwpUnshaped = new RouteEdgeSpec(1, "rhwp", "hwpx", "pdf", 10,
                false, false, false, false, true, false, false, false, false, false, false, false, null);
        RouteEdgeSpec office = edge(2, "libreoffice", "docx", "pdf", 25);
        RouteEdgeSpec ocrPng = new RouteEdgeSpec(3, "tesseract", "png", "pdf", 10,
                false, false, false, false, false, false, false, true, false, false, false, false, null);
        RouteEdgeSpec heicToPng = edge(4, "magick", "heic", "png", 10);
        RouteEdgeSpec pdfToDocx = edge(5, "docx", "pdf", "docx", 10);
        RouteEdgeSpec captionMp4 = new RouteEdgeSpec(6, "whisper", "mp4", "srt", 10,
                false, false, false, false, false, false, false, false, true, false, false, false, null);
        RouteEdgeSpec translateSrt = new RouteEdgeSpec(7, "translator", "srt", "srt", 10,
                false, false, false, false, false, false, false, false, false, true, false, false, null);
        RouteEdgeSpec upscalePng = new RouteEdgeSpec(8, "upscaler", "png", "png", 900,
                false, false, true, false, false, false, false, false, false, false, false, true, null);

        RoutePlannerEngine engine = new RoutePlannerEngine(new RouteGraphSnapshot("g3", IMAGE_FORMATS,
                List.of(hwpxWrite, rhwpUnshaped, office, ocrPng, heicToPng, pdfToDocx, captionMp4, translateSrt, upscalePng)));

        // Unshaped fallback
        RoutePlanResult normal = engine.plan(RoutePlanQuery.simple("docx", "pdf"));
        assertNotNull(normal);
        assertEquals(List.of("hwpx-writer", "rhwp"), normal.steps().stream().map(RoutePlanStep::converterId).toList());
        assertTrue(normal.steps().get(1).unshaped());

        RoutePlanResult shaped = engine.plan(new RoutePlanQuery("docx", "pdf", false, true, false, false, false, false, false, false, false, null));
        assertNotNull(shaped);
        assertEquals(List.of("libreoffice"), shaped.steps().stream().map(RoutePlanStep::converterId).toList());

        // OCR from HEIC -> PNG -> PDF -> DOCX
        RoutePlanResult ocr = engine.plan(new RoutePlanQuery("heic", "docx", false, false, false, false, true, false, false, false, false, null));
        assertNotNull(ocr);
        assertEquals(List.of("magick", "tesseract", "docx"), ocr.steps().stream().map(RoutePlanStep::converterId).toList());

        // Caption + Translate
        RoutePlanResult capTrans = engine.plan(new RoutePlanQuery("mp4", "srt", false, false, false, false, false, true, true, false, false, null));
        assertNotNull(capTrans);
        assertEquals(List.of("whisper", "translator"), capTrans.steps().stream().map(RoutePlanStep::converterId).toList());
        assertTrue(capTrans.steps().get(0).caption());
        assertTrue(capTrans.steps().get(1).translate());

        // Upscale fallback via PNG
        RoutePlanResult up = engine.plan(new RoutePlanQuery("heic", "png", false, false, false, false, false, false, false, false, true, null));
        assertNotNull(up);
        assertEquals(List.of("magick", "upscaler"), up.steps().stream().map(RoutePlanStep::converterId).toList());
        assertTrue(up.steps().get(1).upscale());
    }

    @Test
    void envelopePlanThroughAndStdioServerProtocolWork() {
        RouteGraphSnapshot snap = new RouteGraphSnapshot("g-env", IMAGE_FORMATS, List.of(
                edge(0, "p7m", "p7m", "pdf", 10),
                edge(1, "pdfium", "pdf", "png", 10)
        ));
        RoutePlannerEngine engine = new RoutePlannerEngine(snap);
        RoutePlanResult res = engine.planThrough(new RoutePlanThroughQuery(
                "p7m", "pdf", "png", false, false, false, false, false, false, false, false, false));
        assertNotNull(res);
        assertEquals(List.of("p7m", "pdfium"), res.steps().stream().map(RoutePlanStep::converterId).toList());

        StdioPlannerServer server = new StdioPlannerServer();
        ObjectNode ping = server.handleLine("{\"op\":\"ping\"}");
        assertTrue(ping.path("ok").asBoolean());
        assertEquals(1, ping.path("protocolVersion").asInt());

        ObjectNode load = server.handleLine("""
                {"op":"loadGraph","graphId":"g-ipc","imageFormats":["png","jpg"],"edges":[
                  {"converterIndex":0,"converterId":"magick","from":"jpg","to":"png","cost":10}
                ]}
                """);
        assertTrue(load.path("ok").asBoolean());
        assertEquals(1, load.path("edgeCount").asInt());

        ObjectNode planned = server.handleLine("""
                {"op":"plan","graphId":"g-ipc","from":"jpg","to":"png"}
                """);
        assertTrue(planned.path("ok").asBoolean());
        assertTrue(planned.path("found").asBoolean());
        assertEquals("magick", planned.path("route").path("steps").get(0).path("converterId").asText());
    }
}
