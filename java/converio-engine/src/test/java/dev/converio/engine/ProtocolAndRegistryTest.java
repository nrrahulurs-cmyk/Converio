package dev.converio.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.converio.engine.exception.ConverioException.UnsupportedConversionException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.ipc.StdioEngineServer;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;
import dev.converio.engine.registry.ConverterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ProtocolAndRegistryTest {
    private final ConverterRegistry registry = ConverterRegistry.createDefault();
    private final StdioEngineServer server = new StdioEngineServer(registry);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void formatAliasesNormalizeAndUnsupportedFormatsFailCleanly(@TempDir Path tmp) throws Exception {
        assertEquals(FormatId.of("jpg"), FormatId.of(".JPEG"));
        assertEquals(FormatId.of("yaml"), FormatId.of("YML"));
        assertEquals(FormatId.of("tiff"), FormatId.of("TIF"));

        assertThrows(IllegalArgumentException.class, () -> new ImageOptions(0, 0, 0, false, 0xFFFFFF));
        assertThrows(IllegalArgumentException.class, () -> new ImageOptions(101, 0, 0, false, 0xFFFFFF));

        Path pdf = tmp.resolve("doc.pdf");
        Files.writeString(pdf, "%PDF-1.7");
        UnsupportedConversionException ex = assertThrows(UnsupportedConversionException.class, () ->
                registry.dispatch(pdf, tmp.resolve("doc.docx"), FormatId.of("pdf"), FormatId.of("docx"), Map.of()));
        assertEquals(ErrorCode.UNSUPPORTED_CONVERSION, ex.getErrorCode());
    }

    @Test
    void versionedJsonProtocolHandlesPingCapabilitiesConvertErrorsAndShutdown(@TempDir Path tmp) throws Exception {
        ObjectNode ping = server.handleLine("{\"protocolVersion\":1,\"op\":\"ping\"}");
        assertTrue(ping.path("ok").asBoolean());
        assertEquals(1, ping.path("protocolVersion").asInt());
        assertEquals("converio-java-engine", ping.path("engine").asText());

        ObjectNode badVer = server.handleLine("{\"protocolVersion\":99,\"op\":\"ping\"}");
        assertFalse(badVer.path("ok").asBoolean());
        assertEquals("PROTOCOL_VERSION_UNSUPPORTED", badVer.path("errorCode").asText());

        ObjectNode caps = server.handleLine("{\"protocolVersion\":1,\"op\":\"capabilities\"}");
        assertTrue(caps.path("ok").asBoolean());
        assertTrue(caps.path("totalEdges").asInt() >= 40);

        Path src = tmp.resolve("config.yaml");
        Files.writeString(src, "app: Converio\njava: 21\n");
        Path dst = tmp.resolve("config.json");

        ObjectNode req = mapper.createObjectNode();
        req.put("protocolVersion", 1);
        req.put("op", "convert");
        req.put("inputPath", src.toString());
        req.put("outputPath", dst.toString());
        req.put("from", "yml");
        req.put("to", "json");

        String ndjsonIn = mapper.writeValueAsString(req) + "\n{\"protocolVersion\":1,\"op\":\"shutdown\"}\n";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        server.serve(new ByteArrayInputStream(ndjsonIn.getBytes(StandardCharsets.UTF_8)), out);

        List<String> lines = out.toString(StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).toList();
        assertEquals(2, lines.size());
        ObjectNode convResp = (ObjectNode) mapper.readTree(lines.get(0));
        assertTrue(convResp.path("ok").asBoolean());
        assertEquals("java-data", convResp.path("converterId").asText());
        assertTrue(Files.readString(dst).contains("\"Converio\""));

        ObjectNode shutResp = (ObjectNode) mapper.readTree(lines.get(1));
        assertTrue(shutResp.path("ok").asBoolean());
        assertTrue(shutResp.path("shutdown").asBoolean());
    }
}
