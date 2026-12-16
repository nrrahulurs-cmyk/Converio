package dev.converio.engine.image;

import java.awt.image.BufferedImage;
import java.awt.image.IndexColorModel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Adaptive Median-Cut 256-color quantizer with Floyd-Steinberg error-diffusion dithering and
 * dedicated 1-bit transparency index for studio-grade GIF encoding.
 */
public final class GifQuantizer {
    private static final int MAX_PALETTE_SIZE = 256;

    private GifQuantizer() {
    }

    /**
     * Quantizes any 24-bit RGB or 32-bit RGBA {@link BufferedImage} into an indexed 8-bit
     * {@link BufferedImage#TYPE_BYTE_INDEXED} image with an optimal adaptive color palette and
     * Floyd-Steinberg dithering.
     */
    public static BufferedImage quantize(BufferedImage src) {
        int w = src.getWidth();
        int h = src.getHeight();
        int[] argb = src.getRGB(0, 0, w, h, null, 0, w);

        boolean hasTransparency = false;
        Map<Integer, Integer> histogram = new HashMap<>();
        for (int p : argb) {
            int a = (p >>> 24) & 0xFF;
            if (a < 128) {
                hasTransparency = true;
            } else {
                int rgb = p & 0xFFFFFF;
                histogram.merge(rgb, 1, Integer::sum);
            }
        }

        int maxColors = hasTransparency ? MAX_PALETTE_SIZE - 1 : MAX_PALETTE_SIZE;
        int[][] palette = buildMedianCutPalette(histogram, maxColors);
        int colorCount = Math.max(1, palette.length);
        int totalEntries = hasTransparency ? colorCount + 1 : colorCount;
        int transparentIdx = hasTransparency ? colorCount : -1;

        byte[] reds = new byte[totalEntries];
        byte[] greens = new byte[totalEntries];
        byte[] blues = new byte[totalEntries];
        for (int i = 0; i < colorCount; i++) {
            reds[i] = (byte) palette[i][0];
            greens[i] = (byte) palette[i][1];
            blues[i] = (byte) palette[i][2];
        }
        if (hasTransparency) {
            reds[transparentIdx] = 0;
            greens[transparentIdx] = 0;
            blues[transparentIdx] = 0;
        }

        IndexColorModel icm = hasTransparency
                ? new IndexColorModel(8, totalEntries, reds, greens, blues, transparentIdx)
                : new IndexColorModel(8, totalEntries, reds, greens, blues);

        BufferedImage indexed = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_INDEXED, icm);
        byte[] outIndices = new byte[w * h];

        // Working RGB buffers for Floyd-Steinberg error diffusion (skipping transparent pixels).
        float[] rBuf = new float[w * h];
        float[] gBuf = new float[w * h];
        float[] bBuf = new float[w * h];
        boolean[] transparent = new boolean[w * h];
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            if (hasTransparency && ((p >>> 24) & 0xFF) < 128) {
                transparent[i] = true;
            } else {
                rBuf[i] = (p >>> 16) & 0xFF;
                gBuf[i] = (p >>> 8) & 0xFF;
                bBuf[i] = p & 0xFF;
            }
        }

        boolean shouldDither = histogram.size() > colorCount;
        for (int y = 0; y < h; y++) {
            int rowOff = y * w;
            for (int x = 0; x < w; x++) {
                int idx = rowOff + x;
                if (transparent[idx]) {
                    outIndices[idx] = (byte) transparentIdx;
                    continue;
                }
                int r = Math.clamp(Math.round(rBuf[idx]), 0, 255);
                int g = Math.clamp(Math.round(gBuf[idx]), 0, 255);
                int b = Math.clamp(Math.round(bBuf[idx]), 0, 255);
                int nearest = findNearestColor(palette, colorCount, r, g, b);
                outIndices[idx] = (byte) nearest;

                if (shouldDither) {
                    float errR = r - palette[nearest][0];
                    float errG = g - palette[nearest][1];
                    float errB = b - palette[nearest][2];
                    diffuse(rBuf, gBuf, bBuf, transparent, w, h, x + 1, y, errR, errG, errB, 7f / 16f);
                    diffuse(rBuf, gBuf, bBuf, transparent, w, h, x - 1, y + 1, errR, errG, errB, 3f / 16f);
                    diffuse(rBuf, gBuf, bBuf, transparent, w, h, x, y + 1, errR, errG, errB, 5f / 16f);
                    diffuse(rBuf, gBuf, bBuf, transparent, w, h, x + 1, y + 1, errR, errG, errB, 1f / 16f);
                }
            }
        }

        indexed.getRaster().setDataElements(0, 0, w, h, outIndices);
        return indexed;
    }

    private static void diffuse(
            float[] rBuf, float[] gBuf, float[] bBuf, boolean[] transparent,
            int w, int h, int x, int y, float errR, float errG, float errB, float factor) {
        if (x < 0 || x >= w || y < 0 || y >= h) {
            return;
        }
        int idx = y * w + x;
        if (transparent[idx]) {
            return;
        }
        rBuf[idx] = Math.clamp(rBuf[idx] + errR * factor, 0f, 255f);
        gBuf[idx] = Math.clamp(gBuf[idx] + errG * factor, 0f, 255f);
        bBuf[idx] = Math.clamp(bBuf[idx] + errB * factor, 0f, 255f);
    }

    private static int findNearestColor(int[][] palette, int count, int r, int g, int b) {
        int bestIdx = 0;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < count; i++) {
            int dr = r - palette[i][0];
            int dg = g - palette[i][1];
            int db = b - palette[i][2];
            // Perceptually weighted Euclidean distance (green weighted highest).
            int dist = 2 * dr * dr + 4 * dg * dg + db * db;
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
                if (dist == 0) {
                    break;
                }
            }
        }
        return bestIdx;
    }

    private static int[][] buildMedianCutPalette(Map<Integer, Integer> histogram, int maxColors) {
        if (histogram.isEmpty()) {
            return new int[][]{{0, 0, 0}};
        }
        if (histogram.size() <= maxColors) {
            int[][] exact = new int[histogram.size()][3];
            int i = 0;
            for (int rgb : histogram.keySet()) {
                exact[i][0] = (rgb >>> 16) & 0xFF;
                exact[i][1] = (rgb >>> 8) & 0xFF;
                exact[i][2] = rgb & 0xFF;
                i++;
            }
            return exact;
        }

        ColorEntry[] entries = new ColorEntry[histogram.size()];
        int idx = 0;
        for (Map.Entry<Integer, Integer> e : histogram.entrySet()) {
            int rgb = e.getKey();
            entries[idx++] = new ColorEntry((rgb >>> 16) & 0xFF, (rgb >>> 8) & 0xFF, rgb & 0xFF, e.getValue());
        }

        PriorityQueue<ColorBox> queue = new PriorityQueue<>(
                Comparator.comparingLong(ColorBox::priority).reversed());
        queue.add(new ColorBox(entries, 0, entries.length));

        while (queue.size() < maxColors) {
            ColorBox box = queue.poll();
            if (box == null || box.count <= 1) {
                if (box != null) {
                    queue.add(box);
                }
                break;
            }
            ColorBox[] split = box.split();
            if (split == null) {
                queue.add(box);
                break;
            }
            queue.add(split[0]);
            queue.add(split[1]);
        }

        List<int[]> result = new ArrayList<>(queue.size());
        for (ColorBox box : queue) {
            result.add(box.weightedAverage());
        }
        return result.toArray(new int[0][]);
    }

    private record ColorEntry(int r, int g, int b, int weight) {
    }

    private static final class ColorBox {
        private final ColorEntry[] entries;
        private final int start;
        private final int end;
        private final int count;
        private final int rangeR;
        private final int rangeG;
        private final int rangeB;
        private final long totalWeight;

        ColorBox(ColorEntry[] entries, int start, int end) {
            this.entries = entries;
            this.start = start;
            this.end = end;
            this.count = end - start;
            int minR = 255, maxR = 0, minG = 255, maxG = 0, minB = 255, maxB = 0;
            long weight = 0;
            for (int i = start; i < end; i++) {
                ColorEntry c = entries[i];
                minR = Math.min(minR, c.r);
                maxR = Math.max(maxR, c.r);
                minG = Math.min(minG, c.g);
                maxG = Math.max(maxG, c.g);
                minB = Math.min(minB, c.b);
                maxB = Math.max(maxB, c.b);
                weight += c.weight;
            }
            this.rangeR = maxR - minR;
            this.rangeG = maxG - minG;
            this.rangeB = maxB - minB;
            this.totalWeight = weight;
        }

        long priority() {
            int maxRange = Math.max(rangeR, Math.max(rangeG, rangeB));
            return (long) maxRange * totalWeight;
        }

        ColorBox[] split() {
            if (count <= 1) {
                return null;
            }
            Comparator<ColorEntry> cmp;
            if (rangeG >= rangeR && rangeG >= rangeB) {
                cmp = Comparator.comparingInt(ColorEntry::g);
            } else if (rangeR >= rangeB) {
                cmp = Comparator.comparingInt(ColorEntry::r);
            } else {
                cmp = Comparator.comparingInt(ColorEntry::b);
            }
            Arrays.sort(entries, start, end, cmp);

            long half = totalWeight / 2;
            long acc = 0;
            int mid = start + 1;
            for (int i = start; i < end - 1; i++) {
                acc += entries[i].weight;
                mid = i + 1;
                if (acc >= half) {
                    break;
                }
            }
            if (mid <= start || mid >= end) {
                mid = start + count / 2;
            }
            return new ColorBox[]{
                    new ColorBox(entries, start, mid),
                    new ColorBox(entries, mid, end)
            };
        }

        int[] weightedAverage() {
            long rSum = 0, gSum = 0, bSum = 0, wSum = 0;
            for (int i = start; i < end; i++) {
                ColorEntry c = entries[i];
                rSum += (long) c.r * c.weight;
                gSum += (long) c.g * c.weight;
                bSum += (long) c.b * c.weight;
                wSum += c.weight;
            }
            if (wSum == 0) {
                return new int[]{0, 0, 0};
            }
            return new int[]{
                    (int) Math.round((double) rSum / wSum),
                    (int) Math.round((double) gSum / wSum),
                    (int) Math.round((double) bSum / wSum)
            };
        }
    }
}
