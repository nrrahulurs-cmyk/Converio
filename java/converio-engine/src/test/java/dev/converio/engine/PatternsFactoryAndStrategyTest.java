package dev.converio.engine;

import dev.converio.engine.data.StructuredDataConverter;
import dev.converio.engine.factory.CodecFactory;
import dev.converio.engine.factory.ConversionOptionsFactory;
import dev.converio.engine.factory.ConverterFactory;
import dev.converio.engine.image.ImageIoConverter;
import dev.converio.engine.image.strategy.ColorSpaceTransformStrategy;
import dev.converio.engine.image.strategy.ImageTransformStrategy;
import dev.converio.engine.image.strategy.OrientationTransformStrategy;
import dev.converio.engine.image.strategy.ResizeTransformStrategy;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Demonstrates and verifies the Factory pattern ({@link ConverterFactory}, {@link CodecFactory},
 * {@link ConversionOptionsFactory}) and Strategy pattern ({@link ImageTransformStrategy} pipeline
 * and {@link dev.converio.engine.spi.StructuredDataCodec} strategies).
 */
class PatternsFactoryAndStrategyTest {

    @Test
    void factoryPatternBuildsTypedConvertersCodecsAndValidatedOptions() {
        assertInstanceOf(ImageIoConverter.class, ConverterFactory.createById("java-image"));
        assertInstanceOf(StructuredDataConverter.class, ConverterFactory.createById("java-data"));
        assertThrows(IllegalArgumentException.class, () -> ConverterFactory.createById("nonexistent"));

        assertEquals(4, CodecFactory.createDefaultCodecs().size());
        assertEquals(FormatId.of("yaml"), CodecFactory.create(FormatId.of("yml")).format());
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create(FormatId.of("toml")));

        ImageOptions imgOpts = ConversionOptionsFactory.create(ImageOptions.class, Map.of(
                "quality", 80,
                "rotationDegrees", 90,
                "flipHorizontal", true,
                "resizePercent", 50,
                "grayscale", true
        ));
        assertEquals(80, imgOpts.quality());
        assertEquals(90, imgOpts.rotationDegrees());
        assertTrue(imgOpts.flipHorizontal());
        assertEquals(50, imgOpts.resizePercent());
        assertTrue(imgOpts.grayscale());

        DataOptions dataOpts = ConversionOptionsFactory.create(DataOptions.class, Map.of(
                "pretty", false,
                "xmlRootName", "rows",
                "csvDelimiter", ";"
        ));
        assertFalse(dataOpts.pretty());
        assertEquals("rows", dataOpts.xmlRootName());
        assertEquals(';', dataOpts.csvDelimiter());
    }

    @Test
    void strategyPatternComposesOrientationResizeColorSpaceAndCustomStages(@TempDir Path tmp) throws Exception {
        BufferedImage src = new BufferedImage(40, 20, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = src.createGraphics();
        g.setColor(new Color(0, 0, 0, 0));
        g.fillRect(0, 0, 40, 20);
        g.setColor(Color.RED);
        g.fillRect(0, 0, 10, 20);
        g.dispose();

        ImageOptions opts = new ImageOptions(90, 0, 0, true, 0xFFFFFF, 90, true, false, 50, 0);

        // Execute concrete strategies sequentially.
        BufferedImage oriented = new OrientationTransformStrategy().apply(src, opts, FormatId.of("jpg"));
        assertEquals(20, oriented.getWidth());
        assertEquals(40, oriented.getHeight());

        BufferedImage resized = new ResizeTransformStrategy().apply(oriented, opts, FormatId.of("jpg"));
        assertEquals(10, resized.getWidth());
        assertEquals(20, resized.getHeight());

        BufferedImage colorConverted = new ColorSpaceTransformStrategy().apply(resized, opts, FormatId.of("jpg"));
        assertEquals(BufferedImage.TYPE_BYTE_GRAY, colorConverted.getType());

        // Inject custom strategy into ImageIoConverter to confirm Strategy polymorphism in live conversion.
        Path pngIn = tmp.resolve("strategy-in.png");
        Path jpgOut = tmp.resolve("strategy-out.jpg");
        ImageIO.write(src, "png", pngIn.toFile());

        AtomicInteger customStageInvocations = new AtomicInteger();
        ImageTransformStrategy auditStrategy = (image, options, target) -> {
            customStageInvocations.incrementAndGet();
            return image;
        };

        ImageIoConverter customPipeline = new ImageIoConverter(List.of(
                new OrientationTransformStrategy(),
                new ResizeTransformStrategy(),
                auditStrategy,
                new ColorSpaceTransformStrategy()
        ));

        ConversionResult result = customPipeline.convert(new ConversionRequest<>(
                pngIn, jpgOut, FormatId.of("png"), FormatId.of("jpg"), opts));
        assertEquals(1, customStageInvocations.get());
        assertEquals(4, result.metadata().get("strategiesApplied"));
        assertEquals(10, result.metadata().get("outputWidth"));
        assertEquals(20, result.metadata().get("outputHeight"));
    }
}
