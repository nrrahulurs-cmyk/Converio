package dev.converio.engine.image;

import dev.converio.engine.core.AbstractFormatConverter;
import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionProcessingException;
import dev.converio.engine.exception.ConverioException.InvalidInputException;
import dev.converio.engine.model.ConversionModels.ConversionEdge;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Genuine Java ImageIO (+ TwelveMonkeys SPI) raster image converter.
 *
 * <p>Supports reading {@code png}, {@code jpg}, {@code bmp}, {@code gif}, {@code tiff}, and {@code webp},
 * and writing {@code png}, {@code jpg}, {@code bmp}, {@code gif}, and {@code tiff} with proper alpha-channel
 * flattening, configurable JPEG compression quality, aspect-ratio-preserving bicubic resizing, and grayscale mode.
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

    private static final Set<FormatId> OPAQUE_TARGETS = Set.of(
            FormatId.of("jpg"),
            FormatId.of("bmp")
    );

    private static final Set<ConversionEdge> EDGES = buildEdges();

    static {
        ImageIO.scanForPlugins();
    }

    private static Set<ConversionEdge> buildEdges() {
        Set<ConversionEdge> edges = new LinkedHashSet<>();
        for (FormatId from : READ_FORMATS) {
            for (FormatId to : WRITE_FORMATS) {
                edges.add(new ConversionEdge(from, to));
            }
        }
        return Set.copyOf(edges);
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
        if (rawOptions == null || rawOptions.isEmpty()) {
            return ImageOptions.defaults();
        }
        int quality = intOpt(rawOptions, "quality", ImageOptions.DEFAULT_QUALITY);
        int maxWidth = intOpt(rawOptions, "maxWidth", 0);
        int maxHeight = intOpt(rawOptions, "maxHeight", 0);
        boolean grayscale = boolOpt(rawOptions, "grayscale", false);
        int bgRgb = intOpt(rawOptions, "backgroundRgb", ImageOptions.DEFAULT_WHITE_RGB);
        return new ImageOptions(quality, maxWidth, maxHeight, grayscale, bgRgb);
    }

    @Override
    public Set<ConversionEdge> supportedEdges() {
        return EDGES;
    }

    @Override
    protected Map<String, Object> doConvert(Path input, Path stagedOutput, ConversionRequest<ImageOptions> request)
            throws ConverioException, IOException {
        BufferedImage source = ImageIO.read(input.toFile());
        if (source == null) {
            throw new InvalidInputException("ImageIO could not decode input image (" + request.from() + "): " + input.getFileName());
        }

        ImageOptions opts = request.options();
        BufferedImage processed = applyTransformations(source, opts, request.to());
        writeImage(processed, request.to(), stagedOutput, opts);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("sourceWidth", source.getWidth());
        meta.put("sourceHeight", source.getHeight());
        meta.put("outputWidth", processed.getWidth());
        meta.put("outputHeight", processed.getHeight());
        meta.put("hasAlpha", processed.getColorModel().hasAlpha());
        return meta;
    }

    private static BufferedImage applyTransformations(BufferedImage source, ImageOptions opts, FormatId target) {
        int targetW = source.getWidth();
        int targetH = source.getHeight();
        if (opts.maxWidth() > 0 || opts.maxHeight() > 0) {
            double scaleW = opts.maxWidth() > 0 ? (double) opts.maxWidth() / targetW : Double.POSITIVE_INFINITY;
            double scaleH = opts.maxHeight() > 0 ? (double) opts.maxHeight() / targetH : Double.POSITIVE_INFINITY;
            double scale = Math.min(1.0, Math.min(scaleW, scaleH));
            if (scale < 1.0) {
                targetW = Math.max(1, (int) Math.round(targetW * scale));
                targetH = Math.max(1, (int) Math.round(targetH * scale));
            }
        }

        boolean needsOpaque = OPAQUE_TARGETS.contains(target);
        boolean hasAlpha = source.getColorModel().hasAlpha();
        int destType;
        if (opts.grayscale()) {
            destType = BufferedImage.TYPE_BYTE_GRAY;
        } else if (needsOpaque) {
            destType = BufferedImage.TYPE_INT_RGB;
        } else {
            destType = hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        }

        if (targetW == source.getWidth() && targetH == source.getHeight() && source.getType() == destType && !(needsOpaque && hasAlpha)) {
            return source;
        }

        BufferedImage canvas = new BufferedImage(targetW, targetH, destType);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (needsOpaque || opts.grayscale()) {
                g.setColor(new Color(opts.backgroundRgb()));
                g.fillRect(0, 0, targetW, targetH);
            }
            g.drawImage(source, 0, 0, targetW, targetH, null);
        } finally {
            g.dispose();
        }
        return canvas;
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

    private static int intOpt(Map<String, Object> map, String key, int fallback) {
        Object val = map.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            return Integer.parseInt(s.trim());
        }
        return fallback;
    }

    private static boolean boolOpt(Map<String, Object> map, String key, boolean fallback) {
        Object val = map.get(key);
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s && !s.isBlank()) {
            return Boolean.parseBoolean(s.trim());
        }
        return fallback;
    }
}
