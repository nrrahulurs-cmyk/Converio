package dev.converio.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.converio.engine.data.StructuredDataConverter;
import dev.converio.engine.image.ImageIoConverter;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Strict conversion accuracy and fidelity tests covering real-world edge cases across
 * raster images (EXIF orientation, alpha-preserving grayscale, progressive downscale, TIFF LZW)
 * and structured data (XML repeated siblings & QName escaping, CSV BOM/types/minimal quoting,
 * multi-document YAML, exact JSON decimals).
 */
class ConversionFidelityTest {
    private final ImageIoConverter imageConverter = new ImageIoConverter();
    private final StructuredDataConverter dataConverter = new StructuredDataConverter();
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void exifOrientation6JpegAutoOrientsToPortraitWithCorrectPixels(@TempDir Path tmp) throws Exception {
        // Landscape 120x60 JPEG: left half bright red, right half bright blue, tagged EXIF Orientation=6 (90 CW).
        BufferedImage img = new BufferedImage(120, 60, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.RED);
        g.fillRect(0, 0, 60, 60);
        g.setColor(Color.BLUE);
        g.fillRect(60, 0, 60, 60);
        g.dispose();

        ByteArrayOutputStream rawJpg = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(img, "jpeg", rawJpg));
        byte[] withExif = injectExifOrientation(rawJpg.toByteArray(), 6);

        Path src = tmp.resolve("portrait-exif6.jpg");
        Files.write(src, withExif);
        Path dst = tmp.resolve("portrait.png");

        ConversionResult res = imageConverter.convert(new ConversionRequest<>(
                src, dst, FormatId.of("jpg"), FormatId.of("png"), ImageOptions.defaults()));

        assertEquals(6, res.metadata().get("exifOrientation"));
        BufferedImage out = ImageIO.read(dst.toFile());
        assertNotNull(out);
        assertEquals(60, out.getWidth());
        assertEquals(120, out.getHeight());

        // After 90 CW rotation, left (red) becomes TOP, right (blue) becomes BOTTOM.
        Color topPixel = new Color(out.getRGB(30, 15));
        Color bottomPixel = new Color(out.getRGB(30, 105));
        assertTrue(topPixel.getRed() > 200 && topPixel.getBlue() < 60, "Expected red top, got " + topPixel);
        assertTrue(bottomPixel.getBlue() > 200 && bottomPixel.getRed() < 60, "Expected blue bottom, got " + bottomPixel);
    }

    @Test
    void grayscaleRgbaPngPreservesAlphaChannelAndTrueGrayscaleColorModel(@TempDir Path tmp) throws Exception {
        BufferedImage rgba = new BufferedImage(80, 80, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = rgba.createGraphics();
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0, 0, 80, 80);
        g.setComposite(AlphaComposite.SrcOver);
        g.setColor(new Color(200, 100, 50, 255));
        g.fillRect(20, 20, 40, 40);
        g.dispose();

        Path src = tmp.resolve("rgba.png");
        assertTrue(ImageIO.write(rgba, "png", src.toFile()));
        Path dst = tmp.resolve("rgba-gray.png");

        imageConverter.convert(new ConversionRequest<>(
                src, dst, FormatId.of("png"), FormatId.of("png"),
                new ImageOptions(90, 0, 0, true, 0xFFFFFF)));

        BufferedImage out = ImageIO.read(dst.toFile());
        assertNotNull(out);
        assertEquals(1, out.getColorModel().getNumColorComponents());
        assertTrue(out.getColorModel().hasAlpha(), "Grayscale PNG must preserve transparency");
        int cornerAlpha = (out.getRGB(4, 4) >>> 24) & 0xFF;
        int centerAlpha = (out.getRGB(40, 40) >>> 24) & 0xFF;
        assertEquals(0, cornerAlpha, "Transparent corner must remain fully transparent");
        assertEquals(255, centerAlpha, "Opaque center must remain fully opaque");
    }

    @Test
    void tiffUsesLosslessLzwCompressionByDefaultAndProgressiveDownscaleAvoidsHalos(@TempDir Path tmp) throws Exception {
        BufferedImage large = new BufferedImage(640, 640, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = large.createGraphics();
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0, 0, 640, 640);
        g.setComposite(AlphaComposite.SrcOver);
        g.setColor(new Color(255, 255, 255, 255));
        g.fillRect(160, 160, 320, 320);
        g.dispose();

        Path src = tmp.resolve("large.png");
        assertTrue(ImageIO.write(large, "png", src.toFile()));

        Path lzwTiff = tmp.resolve("out-lzw.tiff");
        Path rawTiff = tmp.resolve("out-none.tiff");
        ConversionResult lzwRes = imageConverter.convert(new ConversionRequest<>(
                src, lzwTiff, FormatId.of("png"), FormatId.of("tiff"), ImageOptions.defaults()));
        ConversionResult rawRes = imageConverter.convert(new ConversionRequest<>(
                src, rawTiff, FormatId.of("png"), FormatId.of("tiff"),
                new ImageOptions(90, 0, 0, false, 0xFFFFFF, 0, false, false, 0, 0, "none")));
        assertTrue(lzwRes.bytesWritten() * 4 < rawRes.bytesWritten(),
                "LZW TIFF (" + lzwRes.bytesWritten() + ") should be much smaller than uncompressed (" + rawRes.bytesWritten() + ")");

        // 4x progressive downscale of white square on transparent background: edge pixels must stay bright white (no black halo).
        Path smallPng = tmp.resolve("small.png");
        imageConverter.convert(new ConversionRequest<>(
                src, smallPng, FormatId.of("png"), FormatId.of("png"),
                new ImageOptions(90, 160, 160, false, 0xFFFFFF)));
        BufferedImage small = ImageIO.read(smallPng.toFile());
        assertEquals(160, small.getWidth());
        assertEquals(160, small.getHeight());
        for (int y = 0; y < 160; y++) {
            for (int x = 0; x < 160; x++) {
                int argb = small.getRGB(x, y);
                int a = (argb >>> 24) & 0xFF;
                if (a > 10) {
                    int r = (argb >>> 16) & 0xFF;
                    assertTrue(r > 230, "Semi-transparent edge pixel at (" + x + "," + y + ") darkened to R=" + r);
                }
            }
        }
    }

    @Test
    void xmlPreservesRepeatedSiblingsAttributesAndReversibleInvalidKeys(@TempDir Path tmp) throws Exception {
        Path jsonIn = tmp.resolve("tricky.json");
        Files.writeString(jsonIn, """
                {
                  "First Name": "Alice",
                  "2026Score": 99,
                  "tags": ["java", "csharp", "xml"]
                }
                """);
        Path xmlOut = tmp.resolve("tricky.xml");
        Path jsonBack = tmp.resolve("tricky-back.json");

        dataConverter.convert(new ConversionRequest<>(jsonIn, xmlOut, FormatId.of("json"), FormatId.of("xml"), DataOptions.defaults()));
        String xmlText = Files.readString(xmlOut);
        assertTrue(xmlText.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"));
        assertFalse(xmlText.contains("<First Name>"), "Spaces in XML tag names must be escaped");
        assertFalse(xmlText.contains("<2026Score>"), "Leading digits in XML tag names must be escaped");

        dataConverter.convert(new ConversionRequest<>(xmlOut, jsonBack, FormatId.of("xml"), FormatId.of("json"), DataOptions.defaults()));
        JsonNode root = json.readTree(jsonBack.toFile()).get("records");
        assertNotNull(root);
        assertEquals("Alice", root.get("First Name").asText());
        assertEquals("99", root.get("2026Score").asText());
        assertTrue(root.get("tags").isArray());
        assertEquals(3, root.get("tags").size());
        assertEquals("xml", root.get("tags").get(2).asText());

        // Attributes and repeated sibling elements never collide or drop items.
        Path catalogXml = tmp.resolve("catalog.xml");
        Files.writeString(catalogXml, """
                <?xml version="1.0" encoding="UTF-8"?>
                <catalog version="2">
                  <book id="101"><title>Algorithms</title></book>
                  <book id="102"><title>Compilers</title></book>
                </catalog>
                """);
        Path catalogJson = tmp.resolve("catalog.json");
        dataConverter.convert(new ConversionRequest<>(catalogXml, catalogJson, FormatId.of("xml"), FormatId.of("json"), DataOptions.defaults()));
        JsonNode cat = json.readTree(catalogJson.toFile()).get("catalog");
        assertEquals("2", cat.get("@version").asText());
        assertEquals(2, cat.get("book").size());
        assertEquals("101", cat.get("book").get(0).get("@id").asText());
        assertEquals("Compilers", cat.get("book").get(1).get("title").asText());
    }

    @Test
    void csvStripsUtf8BomParsesTypedScalarsPreservesLeadingZerosAndUsesMinimalQuoting(@TempDir Path tmp) throws Exception {
        Path bomCsv = tmp.resolve("excel-bom.csv");
        byte[] content = ("\uFEFFid,name,score,active,zip,notes\n1,Alice Smith,98.5,true,00701,\n2,Bob,100,false,01234,hello\n")
                .getBytes(StandardCharsets.UTF_8);
        Files.write(bomCsv, content);

        Path jsonOut = tmp.resolve("excel-bom.json");
        dataConverter.convert(new ConversionRequest<>(bomCsv, jsonOut, FormatId.of("csv"), FormatId.of("json"), DataOptions.defaults()));
        JsonNode rows = json.readTree(jsonOut.toFile());
        assertEquals(2, rows.size());
        JsonNode row0 = rows.get(0);
        assertTrue(row0.has("id"), "UTF-8 BOM must be stripped from first column header");
        assertTrue(row0.get("id").isIntegralNumber());
        assertEquals(1L, row0.get("id").asLong());
        assertTrue(row0.get("score").isNumber());
        assertEquals("98.5", row0.get("score").asText());
        assertTrue(row0.get("active").isBoolean());
        assertTrue(row0.get("active").asBoolean());
        assertTrue(row0.get("zip").isTextual(), "Leading-zero code must stay text");
        assertEquals("00701", row0.get("zip").asText());

        // Minimal quoting check on JSON -> CSV: "Alice Smith" must NOT be wrapped in quotes.
        Path csvBack = tmp.resolve("minimal.csv");
        dataConverter.convert(new ConversionRequest<>(jsonOut, csvBack, FormatId.of("json"), FormatId.of("csv"), DataOptions.defaults()));
        String csvText = Files.readString(csvBack);
        assertTrue(csvText.contains("1,Alice Smith,98.5,true,00701,"), "Expected minimal quoting, got:\n" + csvText);
    }

    @Test
    void yamlReadsAllDocumentsFromMultiDocumentStream(@TempDir Path tmp) throws Exception {
        Path multiYaml = tmp.resolve("multi.yaml");
        Files.writeString(multiYaml, """
                ---
                kind: Service
                name: api
                ---
                kind: Deployment
                name: worker
                """);
        Path jsonOut = tmp.resolve("multi.json");
        dataConverter.convert(new ConversionRequest<>(multiYaml, jsonOut, FormatId.of("yaml"), FormatId.of("json"), DataOptions.defaults()));
        JsonNode arr = json.readTree(jsonOut.toFile());
        assertTrue(arr.isArray());
        assertEquals(2, arr.size());
        assertEquals("api", arr.get(0).get("name").asText());
        assertEquals("worker", arr.get(1).get("name").asText());
    }

    @Test
    void highQualityJpegUses444ChromaAndGifQuantizerPreservesRichAdaptivePalette(@TempDir Path tmp) throws Exception {
        // 1. Sharp red/blue alternating 2px vertical bars: 4:4:4 chroma keeps vivid separation without 4:2:0 smearing.
        BufferedImage chromaTest = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 64; x++) {
                chromaTest.setRGB(x, y, ((x / 2) % 2 == 0) ? 0xFFFF0000 : 0xFF0000FF);
            }
        }
        Path chromaPng = tmp.resolve("chroma.png");
        assertTrue(ImageIO.write(chromaTest, "png", chromaPng.toFile()));
        Path chromaJpg = tmp.resolve("chroma-q95.jpg");
        imageConverter.convert(new ConversionRequest<>(
                chromaPng, chromaJpg, FormatId.of("png"), FormatId.of("jpg"),
                new ImageOptions(95, 0, 0, false, 0xFFFFFF)));
        BufferedImage decodedJpg = ImageIO.read(chromaJpg.toFile());
        assertNotNull(decodedJpg);
        Color redBar = new Color(decodedJpg.getRGB(4, 32));
        Color blueBar = new Color(decodedJpg.getRGB(6, 32));
        assertTrue(redBar.getRed() > 210 && redBar.getBlue() < 50, "4:4:4 JPEG should preserve crisp red bar, got " + redBar);
        assertTrue(blueBar.getBlue() > 210 && blueBar.getRed() < 50, "4:4:4 JPEG should preserve crisp blue bar, got " + blueBar);

        // 2. Smooth 256x128 RGB gradient + transparent margin -> GIF with Median-Cut + Floyd-Steinberg dithering.
        BufferedImage gradient = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 128; y++) {
            for (int x = 0; x < 128; x++) {
                if (x < 16) {
                    gradient.setRGB(x, y, 0x00000000);
                } else {
                    int r = (x * 255) / 127;
                    int g = (y * 255) / 127;
                    int b = ((255 - x) * 255) / 255;
                    gradient.setRGB(x, y, (0xFF << 24) | (r << 16) | (g << 8) | b);
                }
            }
        }
        Path gradPng = tmp.resolve("gradient.png");
        assertTrue(ImageIO.write(gradient, "png", gradPng.toFile()));
        Path gradGif = tmp.resolve("gradient.gif");
        imageConverter.convert(new ConversionRequest<>(
                gradPng, gradGif, FormatId.of("png"), FormatId.of("gif"), ImageOptions.defaults()));
        BufferedImage decodedGif = ImageIO.read(gradGif.toFile());
        assertNotNull(decodedGif);
        assertEquals(0, (decodedGif.getRGB(4, 64) >>> 24) & 0xFF, "Transparent margin must stay transparent in GIF");
        java.util.Set<Integer> uniqueColors = new java.util.HashSet<>();
        for (int y = 0; y < 128; y++) {
            for (int x = 16; x < 128; x++) {
                uniqueColors.add(decodedGif.getRGB(x, y) & 0xFFFFFF);
            }
        }
        assertTrue(uniqueColors.size() >= 100, "Adaptive Median-Cut GIF palette should preserve rich colors, got " + uniqueColors.size());
    }

    /**
     * Inserts a minimal valid APP1 EXIF segment containing IFD0 Orientation tag (0x0112) right after JPEG SOI.
     */
    private static byte[] injectExifOrientation(byte[] jpegBytes, int orientation) {
        // TIFF header (big-endian MM): "MM", 0x002A, IFD0 offset=8, 1 entry: tag 0x0112, type SHORT(3), count 1, value
        byte[] tiff = new byte[]{
                'M', 'M', 0x00, 0x2A,
                0x00, 0x00, 0x00, 0x08,
                0x00, 0x01,
                0x01, 0x12, 0x00, 0x03, 0x00, 0x00, 0x00, 0x01, (byte) ((orientation >> 8) & 0xFF), (byte) (orientation & 0xFF), 0x00, 0x00,
                0x00, 0x00, 0x00, 0x00
        };
        int segLen = 2 + 6 + tiff.length;
        ByteArrayOutputStream out = new ByteArrayOutputStream(jpegBytes.length + segLen + 2);
        out.write(jpegBytes, 0, 2); // SOI (FF D8)
        out.write(0xFF);
        out.write(0xE1); // APP1
        out.write((segLen >> 8) & 0xFF);
        out.write(segLen & 0xFF);
        out.write(new byte[]{'E', 'x', 'i', 'f', 0, 0}, 0, 6);
        out.write(tiff, 0, tiff.length);
        out.write(jpegBytes, 2, jpegBytes.length - 2);
        return out.toByteArray();
    }
}
