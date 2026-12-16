package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;

/**
 * Concrete {@link ImageTransformStrategy} performing aspect-ratio-preserving high-fidelity resizing
 * by percentage, long-edge constraint, or bounding box ({@code maxWidth}/{@code maxHeight}).
 *
 * <p>Uses progressive multi-step halving for >2× downscales to eliminate aliasing/moiré artifacts,
 * and resamples alpha images in premultiplied alpha ({@link BufferedImage#TYPE_INT_ARGB_PRE}) to
 * prevent dark edge halos around transparent shapes.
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

        boolean hasAlpha = source.getColorModel().hasAlpha();
        // Work in premultiplied alpha while resampling so transparent (0,0,0,0) pixels never bleed dark fringes.
        int workType = hasAlpha ? BufferedImage.TYPE_INT_ARGB_PRE : BufferedImage.TYPE_INT_RGB;
        BufferedImage current = (hasAlpha && source.getType() != BufferedImage.TYPE_INT_ARGB_PRE)
                ? convertType(source, BufferedImage.TYPE_INT_ARGB_PRE)
                : source;

        int curW = srcW;
        int curH = srcH;

        // Progressive halving passes when downscaling by more than 2x in either dimension.
        while (curW > targetW * 2 || curH > targetH * 2) {
            int nextW = Math.max(targetW, (curW + 1) / 2);
            int nextH = Math.max(targetH, (curH + 1) / 2);
            current = scaleStep(current, nextW, nextH, workType, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            curW = nextW;
            curH = nextH;
        }

        // Final high-quality bicubic pass to exact target dimensions.
        BufferedImage result = scaleStep(current, targetW, targetH, workType, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        return hasAlpha ? convertType(result, BufferedImage.TYPE_INT_ARGB) : result;
    }

    private static BufferedImage scaleStep(BufferedImage src, int width, int height, int type, Object interpolation) {
        BufferedImage dst = new BufferedImage(width, height, type);
        Graphics2D g = dst.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.drawImage(src, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return dst;
    }

    private static BufferedImage convertType(BufferedImage src, int targetType) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), targetType);
        Graphics2D g = out.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.drawImage(src, 0, 0, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}
