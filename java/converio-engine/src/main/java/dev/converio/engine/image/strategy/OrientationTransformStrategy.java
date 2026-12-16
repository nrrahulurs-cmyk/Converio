package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;

/**
 * Concrete {@link ImageTransformStrategy} applying 90°/180°/270° rotation and horizontal/vertical flips
 * using Java 2D {@link AffineTransform}.
 */
public final class OrientationTransformStrategy implements ImageTransformStrategy {
    @Override
    public BufferedImage apply(BufferedImage source, ImageOptions opts, FormatId targetFormat) {
        int rotationDegrees = opts.rotationDegrees();
        boolean flipH = opts.flipHorizontal();
        boolean flipV = opts.flipVertical();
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
}
