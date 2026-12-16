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
import java.awt.geom.AffineTransform;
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
        int rotationDegrees = intOpt(rawOptions, "rotationDegrees", 0);
        boolean flipHorizontal = boolOpt(rawOptions, "flipHorizontal", false);
        boolean flipVertical = boolOpt(rawOptions, "flipVertical", false);
        int resizePercent = intOpt(rawOptions, "resizePercent", 0);
        int longEdge = intOpt(rawOptions, "longEdge", 0);
        return new ImageOptions(quality, maxWidth, maxHeight, grayscale, bgRgb,
                rotationDegrees, flipHorizontal, flipVertical, resizePercent, longEdge);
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
        request.progressListener().onProgress(0.55, "transforming", "Applying image transformations");
        ImageOptions opts = request.options();
        BufferedImage processed = applyTransformations(source, opts, request.to());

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
        return meta;
    }

    private static BufferedImage applyTransformations(BufferedImage source, ImageOptions opts, FormatId target) {
        BufferedImage oriented = applyOrientation(source, opts.rotationDegrees(), opts.flipHorizontal(), opts.flipVertical());

        int targetW = oriented.getWidth();
        int targetH = oriented.getHeight();
        if (opts.resizePercent() > 0 && opts.resizePercent() != 100) {
            double scale = opts.resizePercent() / 100.0;
            targetW = Math.max(1, (int) Math.round(targetW * scale));
            targetH = Math.max(1, (int) Math.round(targetH * scale));
        } else if (opts.longEdge() > 0) {
            int currentLong = Math.max(targetW, targetH);
            if (currentLong > opts.longEdge()) {
                double scale = (double) opts.longEdge() / currentLong;
                targetW = Math.max(1, (int) Math.round(targetW * scale));
                targetH = Math.max(1, (int) Math.round(targetH * scale));
            }
        } else if (opts.maxWidth() > 0 || opts.maxHeight() > 0) {
            double scaleW = opts.maxWidth() > 0 ? (double) opts.maxWidth() / targetW : Double.POSITIVE_INFINITY;
            double scaleH = opts.maxHeight() > 0 ? (double) opts.maxHeight() / targetH : Double.POSITIVE_INFINITY;
            double scale = Math.min(1.0, Math.min(scaleW, scaleH));
            if (scale < 1.0) {
                targetW = Math.max(1, (int) Math.round(targetW * scale));
                targetH = Math.max(1, (int) Math.round(targetH * scale));
            }
        }

        boolean needsOpaque = OPAQUE_TARGETS.contains(target);
        boolean hasAlpha = oriented.getColorModel().hasAlpha();
        int destType;
        if (opts.grayscale()) {
            destType = BufferedImage.TYPE_BYTE_GRAY;
        } else if (needsOpaque) {
            destType = BufferedImage.TYPE_INT_RGB;
        } else {
            destType = hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        }

        if (targetW == oriented.getWidth() && targetH == oriented.getHeight() && oriented.getType() == destType && !(needsOpaque && hasAlpha)) {
            return oriented;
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
            g.drawImage(oriented, 0, 0, targetW, targetH, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    private static BufferedImage applyOrientation(BufferedImage source, int rotationDegrees, boolean flipH, boolean flipV) {
        if (rotationDegrees == 0 && !flipH && !flipV) {
            return source;
        }
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        boolean swapsAxes = (rotationDegrees == 90 || rotationDegrees == 270);
        int dstW = swapsAxes ? srcH : srcW;
        int dstH = swapsAxes ? srcW : srcH;
        int type = source.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;

        BufferedImage out = new BufferedImage(dstW, dstH, type);
        Graphics2D g = out.createGraphics();
        try {
            AffineTransform tx = new AffineTransform();
            tx.translate(dstW / 2.0, dstH / 2.0);
            if (flipH || flipV) {
                tx.scale(flipH ? -1.0 : 1.0, flipV ? -1.0 : 1.0);
            }
            if (rotationDegrees != 0) {
                tx.rotate(Math.toRadians(rotationDegrees));
            }
            tx.translate(-srcW / 2.0, -srcH / 2.0);
            g.drawImage(source, tx, null);
        } finally {
            g.dispose();
        }
        return out;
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
