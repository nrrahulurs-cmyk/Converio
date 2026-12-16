package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Concrete {@link ImageTransformStrategy} performing aspect-ratio-preserving bicubic resizing
 * by percentage, long-edge constraint, or bounding box ({@code maxWidth}/{@code maxHeight}).
 */
public final class ResizeTransformStrategy implements ImageTransformStrategy {
    @Override
    public BufferedImage apply(BufferedImage source, ImageOptions opts, FormatId targetFormat) {
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        int targetW = srcW;
        int targetH = srcH;

        if (opts.resizePercent() > 0 && opts.resizePercent() != 100) {
            double scale = opts.resizePercent() / 100.0;
            targetW = Math.max(1, (int) Math.round(srcW * scale));
            targetH = Math.max(1, (int) Math.round(srcH * scale));
        } else if (opts.longEdge() > 0) {
            int currentLong = Math.max(srcW, srcH);
            if (currentLong > opts.longEdge()) {
                double scale = (double) opts.longEdge() / currentLong;
                targetW = Math.max(1, (int) Math.round(srcW * scale));
                targetH = Math.max(1, (int) Math.round(srcH * scale));
            }
        } else if (opts.maxWidth() > 0 || opts.maxHeight() > 0) {
            double scaleW = opts.maxWidth() > 0 ? (double) opts.maxWidth() / srcW : Double.POSITIVE_INFINITY;
            double scaleH = opts.maxHeight() > 0 ? (double) opts.maxHeight() / srcH : Double.POSITIVE_INFINITY;
            double scale = Math.min(1.0, Math.min(scaleW, scaleH));
            if (scale < 1.0) {
                targetW = Math.max(1, (int) Math.round(srcW * scale));
                targetH = Math.max(1, (int) Math.round(srcH * scale));
            }
        }

        if (targetW == srcW && targetH == srcH) {
            return source;
        }

        int type = source.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage resized = new BufferedImage(targetW, targetH, type);
        Graphics2D g = resized.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(source, 0, 0, targetW, targetH, null);
        } finally {
            g.dispose();
        }
        return resized;
    }
}
