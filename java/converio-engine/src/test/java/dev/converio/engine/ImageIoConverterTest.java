package dev.converio.engine;

import dev.converio.engine.exception.ConverioException.InvalidInputException;
import dev.converio.engine.exception.ErrorCode;
import dev.converio.engine.image.ImageIoConverter;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class ImageIoConverterTest {
    private final ImageIoConverter converter = new ImageIoConverter();

    private static Path createRgbaPng(Path dir, String name, int w, int h) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        // Transparent background with a cobalt square in the center
        g.setColor(new Color(0, 0, 0, 0));
        g.fillRect(0, 0, w, h);
        g.setColor(new Color(37, 99, 235, 255));
        g.fillRect(w / 4, h / 4, w / 2, h / 2);
        g.dispose();
        Path file = dir.resolve(name);
        assertTrue(ImageIO.write(img, "png", file.toFile()));
        return file;
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpg", "bmp", "gif", "tiff"})
    void pngConvertsGenuinelyToAllWritableImageFormats(String target, @TempDir Path tmp) throws Exception {
        Path src = createRgbaPng(tmp, "sample.png", 64, 48);
        Path dst = tmp.resolve("out." + target);

        ConversionResult result = converter.convert(new ConversionRequest<>(
                src, dst, FormatId.of("png"), FormatId.of(target), ImageOptions.defaults()));

        assertEquals("java-image", result.converterId());
        assertTrue(Files.exists(dst));
        assertTrue(result.bytesWritten() > 0);
        assertEquals(64, result.sha256().length());

        BufferedImage decoded = ImageIO.read(dst.toFile());
        assertNotNull(decoded, "Output image should decode cleanly for format " + target);
        assertEquals(64, decoded.getWidth());
        assertEquals(48, decoded.getHeight());
    }

    @Test
    void rgbaPngFlattensAlphaOntoWhiteBackgroundForJpeg(@TempDir Path tmp) throws Exception {
        Path src = createRgbaPng(tmp, "alpha.png", 60, 60);
        Path dst = tmp.resolve("alpha.jpg");

        converter.convert(new ConversionRequest<>(
                src, dst, FormatId.of("png"), FormatId.of("jpg"), ImageOptions.defaults()));

        BufferedImage decoded = ImageIO.read(dst.toFile());
        assertNotNull(decoded);
        assertFalse(decoded.getColorModel().hasAlpha());
        // Corner pixel was transparent and must flatten to near-white (not black/magenta)
        Color corner = new Color(decoded.getRGB(2, 2));
        assertTrue(corner.getRed() > 240 && corner.getGreen() > 240 && corner.getBlue() > 240,
                "Expected white flattened corner, got: " + corner);
    }

    @Test
    void resizeGrayscaleAndQualityOptionsWork(@TempDir Path tmp) throws Exception {
        Path src = createRgbaPng(tmp, "wide.png", 120, 60);
        Path highQ = tmp.resolve("high.jpg");
        Path lowQ = tmp.resolve("low.jpg");
        Path resizedGray = tmp.resolve("small-gray.png");

        ConversionResult hi = converter.convert(new ConversionRequest<>(
                src, highQ, FormatId.of("png"), FormatId.of("jpg"), new ImageOptions(95, 0, 0, false, 0xFFFFFF)));
        ConversionResult lo = converter.convert(new ConversionRequest<>(
                src, lowQ, FormatId.of("png"), FormatId.of("jpg"), new ImageOptions(15, 0, 0, false, 0xFFFFFF)));
        assertTrue(lo.bytesWritten() < hi.bytesWritten(), "Lower JPEG quality should produce smaller output");

        converter.convert(new ConversionRequest<>(
                src, resizedGray, FormatId.of("png"), FormatId.of("png"), new ImageOptions(90, 40, 40, true, 0xFFFFFF)));
        BufferedImage grayImg = ImageIO.read(resizedGray.toFile());
        assertNotNull(grayImg);
        assertEquals(40, grayImg.getWidth());
        assertEquals(20, grayImg.getHeight());
        assertEquals(1, grayImg.getColorModel().getNumColorComponents());
    }

    @Test
    void corruptImageThrowsInvalidInputExceptionAndLeavesNoStagedOutput(@TempDir Path tmp) throws Exception {
        Path corrupt = tmp.resolve("bad.png");
        Files.writeString(corrupt, "not a real png file");
        Path dst = tmp.resolve("out.jpg");

        InvalidInputException ex = assertThrows(InvalidInputException.class, () ->
                converter.convert(new ConversionRequest<>(
                        corrupt, dst, FormatId.of("png"), FormatId.of("jpg"), ImageOptions.defaults())));
        assertEquals(ErrorCode.INVALID_INPUT, ex.getErrorCode());
        assertFalse(Files.exists(dst));
    }
}
