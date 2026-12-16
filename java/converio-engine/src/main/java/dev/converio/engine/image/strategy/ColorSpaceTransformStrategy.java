package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Set;

/**
 * Concrete {@link ImageTransformStrategy} normalizing image color space for the target format:
 * grayscale conversion ({@link BufferedImage#TYPE_BYTE_GRAY}) and alpha-channel flattening onto
 * {@link ImageOptions#backgroundRgb()} for opaque targets ({@code jpg}, {@code bmp}).
 */
public final class ColorSpaceTransformStrategy implements ImageTransformStrategy {
    private static final Set<FormatId> OPAQUE_TARGETS = Set.of(
            FormatId.of("jpg"),
            FormatId.of("bmp")
    );

    @Override
    public BufferedImage apply(BufferedImage source, ImageOptions opts, FormatId targetFormat) {
        boolean needsOpaque = OPAQUE_TARGETS.contains(targetFormat);
        boolean hasAlpha = source.getColorModel().hasAlpha();

        int destType;
        if (opts.grayscale()) {
            destType = BufferedImage.TYPE_BYTE_GRAY;
        } else if (needsOpaque) {
            destType = BufferedImage.TYPE_INT_RGB;
        } else {
            destType = hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        }

        if (source.getType() == destType && !(needsOpaque && hasAlpha)) {
            return source;
        }

        BufferedImage canvas = new BufferedImage(source.getWidth(), source.getHeight(), destType);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            if (needsOpaque || opts.grayscale()) {
                g.setColor(new Color(opts.backgroundRgb()));
                g.fillRect(0, 0, source.getWidth(), source.getHeight());
            }
            g.drawImage(source, 0, 0, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }
}
