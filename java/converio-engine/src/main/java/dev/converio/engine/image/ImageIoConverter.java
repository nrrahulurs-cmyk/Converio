package dev.converio.engine.image;

import dev.converio.engine.core.AbstractFormatConverter;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.exception.ConverioException.InvalidInputException;
import dev.converio.engine.factory.ConversionOptionsFactory;
import dev.converio.engine.factory.ConverterFactory;
import dev.converio.engine.image.strategy.ColorSpaceTransformStrategy;
import dev.converio.engine.image.strategy.ImageTransformStrategy;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.plugins.jpeg.JPEGImageWriteParam;
import javax.imageio.stream.ImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Studio-grade Java ImageIO (+ TwelveMonkeys SPI) raster image converter.
 *
 * <p>Applies EXIF auto-orientation ({@link ExifOrientationReader}), accurate ICC-to-sRGB color
 * normalization, composable {@link ImageTransformStrategy} stages (orientation, separable Lanczos-3
 * anti-halo resampling, Rec. 709 alpha-preserving grayscale/flattening), and studio-tuned encoding:
 * <ul>
 *   <li>JPEG: 4:4:4 full chroma subsampling at {@code quality >= 90} (zero colored-text/UI blur) + optimized Huffman tables.</li>
 *   <li>TIFF: lossless LZW/Deflate compression by default.</li>
 *   <li>GIF: adaptive Median-Cut 256-color palette + Floyd-Steinberg error-diffusion dithering ({@link GifQuantizer}).</li>
 *   <li>PNG: lossless RGB / RGBA / true 2-channel Grayscale+Alpha.</li>
 * </ul>
 */
public final class ImageIoConverter extends AbstractFormatConverter<ImageOptions> {
    private static final String JPEG_META_FORMAT = "javax_imageio_jpeg_image_1.0";
    private static final int FULL_CHROMA_QUALITY_THRESHOLD = 90;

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
        request.progressListener().onProgress(0.18, "decoding", "Decoding " + request.from() + " image");
        int exifOrientation = ExifOrientationReader.readOrientation(input);
        BufferedImage raw = ImageIO.read(input.toFile());
        if (raw == null) {
            throw new InvalidInputException("ImageIO could not decode input image (" + request.from() + "): " + input.getFileName());
        }

        // Normalize wide-gamut / CMYK ICC profiles to sRGB and apply EXIF orientation before transforms.
        BufferedImage source = ColorSpaceTransformStrategy.normalizeToSrgbIfNeeded(raw);
        if (exifOrientation > 1) {
            source = ExifOrientationReader.applyOrientation(source, exifOrientation);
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
        meta.put("exifOrientation", exifOrientation);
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

        BufferedImage toEncode = "gif".equals(writerName)
                ? GifQuantizer.quantize(image)
                : image;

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
            configureWriteParam(writerName, param, opts);
            IIOMetadata metadata = buildWriteMetadata(writer, writerName, toEncode, param, opts);
            writer.write(null, new IIOImage(toEncode, null, metadata), param);
        } finally {
            writer.dispose();
        }
    }

    private static void configureWriteParam(String writerName, ImageWriteParam param, ImageOptions opts) {
        if ("jpeg".equals(writerName) && param.canWriteCompressed()) {
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(opts.quality() / 100.0f);
            if (param instanceof JPEGImageWriteParam jpegParam) {
                jpegParam.setOptimizeHuffmanTables(true);
            }
            return;
        }

        if ("tiff".equals(writerName) && param.canWriteCompressed()) {
            String desired = opts.tiffCompression();
            if ("none".equals(desired)) {
                param.setCompressionMode(ImageWriteParam.MODE_DISABLED);
                return;
            }
            String[] supported = param.getCompressionTypes();
            if (supported != null) {
                String match = matchTiffCompression(supported, desired);
                if (match != null) {
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionType(match);
                }
            }
        }
    }

    /**
     * Enables full 4:4:4 chroma subsampling on high-quality JPEGs ({@code quality >= 90}) so sharp
     * colored edges, text, and UI screenshots remain razor-crisp without chroma bleed.
     */
    private static IIOMetadata buildWriteMetadata(
            ImageWriter writer, String writerName, BufferedImage image, ImageWriteParam param, ImageOptions opts) {
        if (!"jpeg".equals(writerName) || opts.quality() < FULL_CHROMA_QUALITY_THRESHOLD) {
            return null;
        }
        try {
            IIOMetadata metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), param);
            if (metadata == null || metadata.isReadOnly() || !JPEG_META_FORMAT.equals(metadata.getNativeMetadataFormatName())) {
                return null;
            }
            IIOMetadataNode root = (IIOMetadataNode) metadata.getAsTree(JPEG_META_FORMAT);
            NodeList specs = root.getElementsByTagName("componentSpec");
            for (int i = 0; i < specs.getLength(); i++) {
                if (specs.item(i) instanceof Element spec) {
                    spec.setAttribute("HsamplingFactor", "1");
                    spec.setAttribute("VsamplingFactor", "1");
                }
            }
            metadata.setFromTree(JPEG_META_FORMAT, root);
            return metadata;
        } catch (RuntimeException | IOException ex) {
            return null;
        }
    }

    private static String matchTiffCompression(String[] supported, String desired) {
        String[] candidates = switch (desired) {
            case "zip", "deflate", "zlib" -> new String[]{"Deflate", "ZLib", "LZW"};
            default -> new String[]{"LZW", "Deflate", "ZLib"};
        };
        for (String candidate : candidates) {
            for (String type : supported) {
                if (type != null && type.equalsIgnoreCase(candidate)) {
                    return type;
                }
            }
        }
        for (String type : supported) {
            if (type != null && type.toLowerCase(Locale.ROOT).contains("lzw")) {
                return type;
            }
        }
        return null;
    }
}
