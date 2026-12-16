package dev.converio.engine;

import dev.converio.engine.data.StructuredDataConverter;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.FormatId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class StructuredDataConverterTest {
    private final StructuredDataConverter converter = new StructuredDataConverter();

    @Test
    void fullMatrixJsonYamlXmlCsvConversionsPreserveData(@TempDir Path tmp) throws Exception {
        Path json = tmp.resolve("users.json");
        Files.writeString(json, """
                [
                  {"name": "Ada", "role": "Engineer", "city": "London"},
                  {"name": "Minji 한글", "role": "Architect", "city": "Seoul"}
                ]
                """);

        // JSON -> YAML -> XML -> CSV -> JSON full round-trip chain
        Path yaml = tmp.resolve("users.yaml");
        Path xml = tmp.resolve("users.xml");
        Path csv = tmp.resolve("users.csv");
        Path jsonBack = tmp.resolve("users-back.json");

        ConversionResult r1 = converter.convert(new ConversionRequest<>(json, yaml, FormatId.of("json"), FormatId.of("yaml"), DataOptions.defaults()));
        ConversionResult r2 = converter.convert(new ConversionRequest<>(yaml, xml, FormatId.of("yaml"), FormatId.of("xml"), DataOptions.defaults()));
        ConversionResult r3 = converter.convert(new ConversionRequest<>(xml, csv, FormatId.of("xml"), FormatId.of("csv"), DataOptions.defaults()));
        ConversionResult r4 = converter.convert(new ConversionRequest<>(csv, jsonBack, FormatId.of("csv"), FormatId.of("json"), DataOptions.defaults()));

        assertEquals("java-data", r1.converterId());
        assertTrue(r1.bytesWritten() > 0 && r2.bytesWritten() > 0 && r3.bytesWritten() > 0 && r4.bytesWritten() > 0);

        String yamlText = Files.readString(yaml);
        assertTrue(yamlText.contains("Ada") && yamlText.contains("Minji 한글"));

        String xmlText = Files.readString(xml);
        assertTrue(xmlText.contains("<records>") && xmlText.contains("<item>") && xmlText.contains("Seoul"));

        String csvText = Files.readString(csv);
        List<String> lines = csvText.lines().filter(l -> !l.isBlank()).toList();
        assertEquals(3, lines.size());
        assertEquals("name,role,city", lines.get(0));
        assertTrue(csvText.contains("Minji 한글"));

        String roundTrippedJson = Files.readString(jsonBack);
        assertTrue(roundTrippedJson.contains("Ada") && roundTrippedJson.contains("Minji 한글") && roundTrippedJson.contains("London"));
    }

    @Test
    void nestedJsonFlattensDeterministicallyToCsv(@TempDir Path tmp) throws Exception {
        Path src = tmp.resolve("nested.json");
        Files.writeString(src, """
                [
                  {"id": 1, "meta": {"env": "prod", "region": "ap-south"}},
                  {"id": 2, "meta": {"env": "dev"}, "extra": "ok"}
                ]
                """);
        Path dst = tmp.resolve("nested.csv");

        converter.convert(new ConversionRequest<>(src, dst, FormatId.of("json"), FormatId.of("csv"), DataOptions.defaults()));
        List<String> lines = Files.readString(dst).lines().filter(l -> !l.isBlank()).toList();
        assertEquals("id,meta.env,meta.region,extra", lines.get(0));
        assertEquals("1,prod,ap-south,", lines.get(1));
        assertEquals("2,dev,,ok", lines.get(2));
    }

    @Test
    void malformedJsonThrowsConversionProcessingException(@TempDir Path tmp) throws Exception {
        Path bad = tmp.resolve("broken.json");
        Files.writeString(bad, "{ not valid json");
        Path dst = tmp.resolve("out.yaml");

        ConversionProcessingException ex = assertThrows(ConversionProcessingException.class, () ->
                converter.convert(new ConversionRequest<>(bad, dst, FormatId.of("json"), FormatId.of("yaml"), DataOptions.defaults())));
        assertEquals(ErrorCode.CONVERSION_FAILED, ex.getErrorCode());
        assertFalse(Files.exists(dst));
    }
}
