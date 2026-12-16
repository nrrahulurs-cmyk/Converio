package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.image.BufferedImage;

/**
 * Strategy pattern interface for composable raster image processing stages executed by
 * {@link dev.converio.engine.image.ImageIoConverter}.
 */
@FunctionalInterface
public interface ImageTransformStrategy {
    /**
     * Applies this transformation stage to {@code image} according to {@code options} and {@code targetFormat}.
     */
    BufferedImage apply(BufferedImage image, ImageOptions options, FormatId targetFormat);
}
