package dev.converio.engine.image.strategy;

import dev.converio.engine.model.ConversionModels.ImageOptions;
import dev.converio.engine.model.FormatId;

import java.awt.image.BufferedImage;

/**
 * Concrete {@link ImageTransformStrategy} performing aspect-ratio-preserving studio-grade resizing
 * by percentage, long-edge constraint, or bounding box ({@code maxWidth}/{@code maxHeight}).
 *
 * <p>Implements genuine two-pass separable <b>Lanczos-3</b> windowed sinc resampling:
 * <ul>
 *   <li>Dynamically widens filter support ({@code radius = 3 * max(1, src / dst)}) during downscaling
 *       to eliminate aliasing and moiré patterns completely.</li>
 *   <li>Resamples in premultiplied alpha ({@code (r*a, g*a, b*a, a)}) and un-premultiplies cleanly
 *       afterward so transparent edges never develop dark fringe halos.</li>
 * </ul>
 */
public final class ResizeTransformStrategy implements ImageTransformStrategy {
    private static final double LANCZOS_A = 3.0;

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
        return resampleLanczos3(source, targetW, targetH, hasAlpha);
    }

    /**
     * Two-pass separable Lanczos-3 resampling (horizontal then vertical) in floating-point
     * premultiplied-alpha space for maximum edge sharpness and zero color/alpha fringing.
     */
    public static BufferedImage resampleLanczos3(BufferedImage src, int dstW, int dstH, boolean hasAlpha) {
        int srcW = src.getWidth();
        int srcH = src.getHeight();
        int[] srcPixels = src.getRGB(0, 0, srcW, srcH, null, 0, srcW);

        // Pass 1: Horizontal resample (srcW x srcH -> dstW x srcH) into float RGBA premultiplied buffer.
        KernelTable hTable = buildKernelTable(srcW, dstW);
        float[] horiz = new float[dstW * srcH * 4];
        for (int y = 0; y < srcH; y++) {
            int srcRow = y * srcW;
            int dstRow = y * dstW;
            for (int x = 0; x < dstW; x++) {
                int left = hTable.starts[x];
                int count = hTable.counts[x];
                int wOff = hTable.weightOffsets[x];
                float aAcc = 0f, rAcc = 0f, gAcc = 0f, bAcc = 0f;
                for (int i = 0; i < count; i++) {
                    float w = hTable.weights[wOff + i];
                    int p = srcPixels[srcRow + left + i];
                    float a = hasAlpha ? ((p >>> 24) & 0xFF) / 255.0f : 1.0f;
                    float r = ((p >>> 16) & 0xFF) * a;
                    float g = ((p >>> 8) & 0xFF) * a;
                    float b = (p & 0xFF) * a;
                    aAcc += a * w;
                    rAcc += r * w;
                    gAcc += g * w;
                    bAcc += b * w;
                }
                int idx = (dstRow + x) * 4;
                horiz[idx] = aAcc;
                horiz[idx + 1] = rAcc;
                horiz[idx + 2] = gAcc;
                horiz[idx + 3] = bAcc;
            }
        }

        // Pass 2: Vertical resample (dstW x srcH -> dstW x dstH) and un-premultiply cleanly.
        KernelTable vTable = buildKernelTable(srcH, dstH);
        int[] dstPixels = new int[dstW * dstH];
        for (int y = 0; y < dstH; y++) {
            int top = vTable.starts[y];
            int count = vTable.counts[y];
            int wOff = vTable.weightOffsets[y];
            int dstRow = y * dstW;
            for (int x = 0; x < dstW; x++) {
                float aAcc = 0f, rAcc = 0f, gAcc = 0f, bAcc = 0f;
                for (int i = 0; i < count; i++) {
                    float w = vTable.weights[wOff + i];
                    int idx = ((top + i) * dstW + x) * 4;
                    aAcc += horiz[idx] * w;
                    rAcc += horiz[idx + 1] * w;
                    gAcc += horiz[idx + 2] * w;
                    bAcc += horiz[idx + 3] * w;
                }

                if (hasAlpha) {
                    float clampedA = Math.clamp(aAcc, 0.0f, 1.0f);
                    int outA = Math.round(clampedA * 255.0f);
                    if (outA <= 0) {
                        dstPixels[dstRow + x] = 0;
                    } else {
                        float invA = 1.0f / clampedA;
                        int outR = Math.clamp(Math.round(rAcc * invA), 0, 255);
                        int outG = Math.clamp(Math.round(gAcc * invA), 0, 255);
                        int outB = Math.clamp(Math.round(bAcc * invA), 0, 255);
                        dstPixels[dstRow + x] = (outA << 24) | (outR << 16) | (outG << 8) | outB;
                    }
                } else {
                    int outR = Math.clamp(Math.round(rAcc), 0, 255);
                    int outG = Math.clamp(Math.round(gAcc), 0, 255);
                    int outB = Math.clamp(Math.round(bAcc), 0, 255);
                    dstPixels[dstRow + x] = (0xFF << 24) | (outR << 16) | (outG << 8) | outB;
                }
            }
        }

        BufferedImage dst = new BufferedImage(
                dstW, dstH, hasAlpha ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        dst.setRGB(0, 0, dstW, dstH, dstPixels, 0, dstW);
        return dst;
    }

    private static KernelTable buildKernelTable(int srcSize, int dstSize) {
        double scale = (double) dstSize / srcSize;
        double filterScale = Math.min(1.0, scale);
        double support = LANCZOS_A / filterScale;
        int maxTaps = (int) Math.ceil(support * 2.0) + 2;

        int[] starts = new int[dstSize];
        int[] counts = new int[dstSize];
        int[] offsets = new int[dstSize];
        float[] weights = new float[dstSize * maxTaps];
        int cursor = 0;

        for (int dst = 0; dst < dstSize; dst++) {
            double center = (dst + 0.5) / scale - 0.5;
            int left = Math.max(0, (int) Math.floor(center - support));
            int right = Math.min(srcSize - 1, (int) Math.ceil(center + support));
            int count = right - left + 1;

            starts[dst] = left;
            counts[dst] = count;
            offsets[dst] = cursor;

            double sum = 0.0;
            for (int i = 0; i < count; i++) {
                double x = ((left + i) - center) * filterScale;
                double w = lanczos3(x);
                weights[cursor + i] = (float) w;
                sum += w;
            }

            if (sum != 0.0) {
                float invSum = (float) (1.0 / sum);
                for (int i = 0; i < count; i++) {
                    weights[cursor + i] *= invSum;
                }
            } else if (count > 0) {
                weights[cursor] = 1.0f;
            }
            cursor += count;
        }
        return new KernelTable(starts, counts, offsets, weights);
    }

    private static double lanczos3(double x) {
        double ax = Math.abs(x);
        if (ax == 0.0) {
            return 1.0;
        }
        if (ax >= LANCZOS_A) {
            return 0.0;
        }
        double px = Math.PI * ax;
        return (Math.sin(px) / px) * (Math.sin(px / LANCZOS_A) / (px / LANCZOS_A));
    }

    private record KernelTable(int[] starts, int[] counts, int[] weightOffsets, float[] weights) {
    }
}
