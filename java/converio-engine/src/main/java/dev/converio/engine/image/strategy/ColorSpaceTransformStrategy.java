package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorConvertOp;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.WritableRaster;
import java.util.Set;

/**
 * Concrete {@link ImageTransformStrategy} normalizing image color space for the target format:
 * <ul>
 *   <li>Accurate ICC / wide-gamut / CMYK to sRGB conversion via {@link ColorConvertOp}.</li>
 *   <li>Rec. 709 perceptual luminance grayscale that preserves full alpha ({@code Gray+Alpha},
 *       1 color component + alpha) for alpha-capable targets ({@code png}, {@code tiff}, {@code gif}),
 *       and flattens cleanly onto {@link ImageOptions#backgroundRgb()} for opaque targets.</li>
 *   <li>Clean alpha-channel compositing onto {@link ImageOptions#backgroundRgb()} for opaque targets
 *       ({@code jpg}, {@code bmp}).</li>
 * </ul>
 */
public final class ColorSpaceTransformStrategy implements ImageTransformStrategy {
    private static final Set<FormatId> OPAQUE_TARGETS = Set.of(
            FormatId.of("jpg"),
            FormatId.of("bmp")
    );

    @Override
    public BufferedImage apply(BufferedImage source, ImageOptions opts, FormatId targetFormat) {
        BufferedImage normalized = normalizeToSrgbIfNeeded(source);
        boolean needsOpaque = OPAQUE_TARGETS.contains(targetFormat);
        boolean hasAlpha = normalized.getColorModel().hasAlpha();

        if (opts.grayscale()) {
            if (!needsOpaque && hasAlpha && !"gif".equals(targetFormat.value())) {
                return toGrayscalePreservingAlpha(normalized);
            }
            return toOpaqueGrayscale(normalized, opts.backgroundRgb(), hasAlpha);
        }

        if (needsOpaque) {
            if (!hasAlpha && normalized.getType() == BufferedImage.TYPE_INT_RGB) {
                return normalized;
            }
            return flattenToRgb(normalized, opts.backgroundRgb());
        }

        if (hasAlpha) {
            if ("gif".equals(targetFormat.value())) {
                return prepareForGif(normalized, opts.backgroundRgb());
            }
            if (normalized.getType() == BufferedImage.TYPE_INT_ARGB) {
                return normalized;
            }
            return copyAs(normalized, BufferedImage.TYPE_INT_ARGB);
        }

        if (normalized.getType() == BufferedImage.TYPE_INT_RGB || normalized.getType() == BufferedImage.TYPE_BYTE_GRAY) {
            return normalized;
        }
        return copyAs(normalized, BufferedImage.TYPE_INT_RGB);
    }

    /**
     * Converts non-sRGB ICC profiles (e.g. Display P3, Adobe RGB, CMYK) into standard sRGB
     * so downstream encoders never wash out or invert colors.
     */
    public static BufferedImage normalizeToSrgbIfNeeded(BufferedImage source) {
        ColorSpace cs = source.getColorModel().getColorSpace();
        if (cs.isCS_sRGB() || cs.getType() == ColorSpace.TYPE_GRAY) {
            return source;
        }
        try {
            int destType = source.getColorModel().hasAlpha()
                    ? BufferedImage.TYPE_INT_ARGB
                    : BufferedImage.TYPE_INT_RGB;
            BufferedImage dest = new BufferedImage(source.getWidth(), source.getHeight(), destType);
            RenderingHints hints = new RenderingHints(
                    RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
            ColorConvertOp op = new ColorConvertOp(ColorSpace.getInstance(ColorSpace.CS_sRGB), hints);
            return op.filter(source, dest);
        } catch (RuntimeException ex) {
            // Fall back to standard Java 2D draw if an unusual ICC profile cannot be converted directly.
            int destType = source.getColorModel().hasAlpha()
                    ? BufferedImage.TYPE_INT_ARGB
                    : BufferedImage.TYPE_INT_RGB;
            return copyAs(source, destType);
        }
    }

    /**
     * Converts an RGBA image to true 2-channel 8-bit Grayscale+Alpha (PNG Color Type 4,
     * 1 color component + 1 alpha component) using ITU-R BT.709 perceptual luminance weights.
     */
    private static BufferedImage toGrayscalePreservingAlpha(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        ComponentColorModel cm = new ComponentColorModel(
                ColorSpace.getInstance(ColorSpace.CS_GRAY),
                new int[]{8, 8},
                true,
                false,
                Transparency.TRANSLUCENT,
                DataBuffer.TYPE_BYTE);
        WritableRaster raster = cm.createCompatibleWritableRaster(w, h);
        BufferedImage out = new BufferedImage(cm, raster, false, null);

        int[] argb = src.getRGB(0, 0, w, h, null, 0, w);
        byte[] pixel = new byte[2];
        for (int y = 0; y < h; y++) {
            int rowOffset = y * w;
            for (int x = 0; x < w; x++) {
                int p = argb[rowOffset + x];
                int a = (p >>> 24) & 0xFF;
                int r = (p >>> 16) & 0xFF;
                int g = (p >>> 8) & 0xFF;
                int b = p & 0xFF;
                int luma = (int) Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
                pixel[0] = (byte) Math.clamp(luma, 0, 255);
                pixel[1] = (byte) a;
                raster.setDataElements(x, y, pixel);
            }
        }
        return out;
    }

    private static BufferedImage toOpaqueGrayscale(BufferedImage src, int backgroundRgb, boolean hasAlpha) {
        BufferedImage flat = hasAlpha ? flattenToRgb(src, backgroundRgb) : copyAs(src, BufferedImage.TYPE_INT_RGB);
        int w = flat.getWidth();
        int h = flat.getHeight();
        BufferedImage gray = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
        WritableRaster raster = gray.getRaster();
        int[] rgb = flat.getRGB(0, 0, w, h, null, 0, w);
        byte[] row = new byte[w];
        for (int y = 0; y < h; y++) {
            int rowOffset = y * w;
            for (int x = 0; x < w; x++) {
                int p = rgb[rowOffset + x];
                int r = (p >>> 16) & 0xFF;
                int g = (p >>> 8) & 0xFF;
                int b = p & 0xFF;
                int luma = (int) Math.round(0.2126 * r + 0.7152 * g + 0.0722 * b);
                row[x] = (byte) Math.clamp(luma, 0, 255);
            }
            raster.setDataElements(0, y, w, 1, row);
        }
        return gray;
    }

    private static BufferedImage flattenToRgb(BufferedImage src, int backgroundRgb) {
        BufferedImage canvas = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
            g.setColor(new Color(backgroundRgb));
            g.fillRect(0, 0, src.getWidth(), src.getHeight());
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    /**
     * GIF only supports 1-bit binary transparency; pre-compositing semi-transparent edge pixels
     * onto the configured background avoids harsh dark halos in GIF encoders.
     */
    private static BufferedImage prepareForGif(BufferedImage src, int backgroundRgb) {
        int w = src.getWidth();
        int h = src.getHeight();
        int bgR = (backgroundRgb >>> 16) & 0xFF;
        int bgG = (backgroundRgb >>> 8) & 0xFF;
        int bgB = backgroundRgb & 0xFF;

        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = src.getRGB(0, 0, w, h, null, 0, w);
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int a = (p >>> 24) & 0xFF;
            if (a < 128) {
                pixels[i] = 0x00000000;
            } else if (a < 255) {
                int r = ((p >>> 16) & 0xFF);
                int g = ((p >>> 8) & 0xFF);
                int b = (p & 0xFF);
                int outR = (r * a + bgR * (255 - a) + 127) / 255;
                int outG = (g * a + bgG * (255 - a) + 127) / 255;
                int outB = (b * a + bgB * (255 - a) + 127) / 255;
                pixels[i] = (0xFF << 24) | (outR << 16) | (outG << 8) | outB;
            }
        }
        out.setRGB(0, 0, w, h, pixels, 0, w);
        return out;
    }

    private static BufferedImage copyAs(BufferedImage src, int destType) {
        BufferedImage canvas = new BufferedImage(src.getWidth(), src.getHeight(), destType);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }
}
