package dev.converio.engine.image;

import dev.converio.engine.core.AbstractFormatConverter;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.exception.ConverioException.InvalidInputException;
import dev.converio.engine.factory.ConversionOptionsFactory;
import dev.converio.engine.factory.ConverterFactory;
import dev.converio.engine.image.strategy.ImageTransformStrategy;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Genuine Java ImageIO (+ TwelveMonkeys SPI) raster image converter.
 *
 * <p>Uses the Strategy pattern ({@link ImageTransformStrategy}) for composable orientation, resizing,
 * and color-space/alpha-flattening stages, and {@link ConversionOptionsFactory} for option parsing.
 */
public final class ImageIoConverter extends AbstractFormatConverter<ImageOptions> {
    private static final List<FormatId> READ_FORMATS = List.of(
            FormatId.of("png"),
            FormatId.of("jpg"),
            FormatId.of("bmp"),
            FormatId.of("gif"),
            FormatId.of("tiff"),
            FormatId.of("webp")
    );

    private static final List<FormatId> WRITE_FORMATS = List.of(
            FormatId.of("png"),
            FormatId.of("jpg"),
            FormatId.of("bmp"),
            FormatId.of("gif"),
            FormatId.of("tiff")
    );

    private static final Set<ConversionEdge> EDGES = buildEdges();

    static {
        ImageIO.scanForPlugins();
    }

    private final List<ImageTransformStrategy> strategies;

    public ImageIoConverter() {
        this(ConverterFactory.createDefaultImageStrategies());
    }

    public ImageIoConverter(List<ImageTransformStrategy> strategies) {
        this.strategies = List.copyOf(Objects.requireNonNull(strategies, "strategies"));
    }

    private static Set<ConversionEdge> buildEdges() {
        Set<ConversionEdge> edges = new HashSet<>();
        for (FormatId from : READ_FORMATS) {
            for (FormatId to : WRITE_FORMATS) {
                edges.add(new ConversionEdge(from, to));
            }
        }
        return Set.copyOf(edges);
    }

    public List<ImageTransformStrategy> strategies() {
        return strategies;
    }

    @Override
    public String id() {
        return "java-image";
    }

    @Override
    public String displayName() {
        return "Converio Java ImageIO Converter";
    }

    @Override
    public Class<ImageOptions> optionsType() {
        return ImageOptions.class;
    }

    @Override
    public ImageOptions parseOptions(Map<String, Object> rawOptions) {
        return ConversionOptionsFactory.createImageOptions(rawOptions);
    }

    @Override
    public Set<ConversionEdge> supportedEdges() {
        return EDGES;
    }

    @Override
    protected Map<String, Object> doConvert(Path input, Path stagedOutput, ConversionRequest<ImageOptions> request)
            throws ConverioException, IOException {
        checkCancelled();
        request.progressListener().onProgress(0.20, "decoding", "Decoding " + request.from() + " image");
        BufferedImage source = ImageIO.read(input.toFile());
        if (source == null) {
            throw new InvalidInputException("ImageIO could not decode input image (" + request.from() + "): " + input.getFileName());
        }

        checkCancelled();
        request.progressListener().onProgress(0.55, "transforming", "Applying image transformation strategies");
        ImageOptions opts = request.options();
        BufferedImage processed = source;
        for (ImageTransformStrategy strategy : strategies) {
            checkCancelled();
            processed = strategy.apply(processed, opts, request.to());
        }

        checkCancelled();
        request.progressListener().onProgress(0.80, "encoding", "Encoding " + request.to() + " image");
        writeImage(processed, request.to(), stagedOutput, opts);
        checkCancelled();

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("sourceWidth", source.getWidth());
        meta.put("sourceHeight", source.getHeight());
        meta.put("outputWidth", processed.getWidth());
        meta.put("outputHeight", processed.getHeight());
        meta.put("hasAlpha", processed.getColorModel().hasAlpha());
        meta.put("strategiesApplied", strategies.size());
        return meta;
    }

    private static void writeImage(BufferedImage image, FormatId target, Path stagedOutput, ImageOptions opts)
            throws ConverioException, IOException {
        String writerName = switch (target.value()) {
            case "jpg" -> "jpeg";
            case "tiff" -> "tiff";
            default -> target.value();
        };

        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName(writerName);
        if (!writers.hasNext()) {
            throw new ConversionProcessingException("No ImageIO writer registered for target format: " + target);
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(stagedOutput.toFile())) {
            if (ios == null) {
                throw new ConversionProcessingException("Could not open ImageOutputStream for " + stagedOutput);
            }
            writer.setOutput(ios);
            ImageWriteParam param = writer.getDefaultWriteParam();
            if ("jpeg".equals(writerName) && param.canWriteCompressed()) {
                param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                param.setCompressionQuality(opts.quality() / 100.0f);
            }
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }
}
