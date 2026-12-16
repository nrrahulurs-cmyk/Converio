package dev.converio.engine.image;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Pure-Java EXIF Orientation (TIFF IFD0 tag {@code 0x0112}) reader and lossless pixel orientation applier.
 *
 * <p>Supports JPEG APP1 ({@code Exif\0\0}) and TIFF ({@code II}/{@code MM}) files in both little-endian
 * (Intel) and big-endian (Motorola) byte order so smartphone portrait photos are always oriented accurately
 * before user rotations, resizing, or re-encoding.
 */
public final class ExifOrientationReader {
    private static final int MAX_HEADER_BYTES = 131_072;
    private static final int TAG_ORIENTATION = 0x0112;

    private ExifOrientationReader() {
    }

    /**
     * Reads EXIF Orientation value ({@code 1..8}) from {@code path}, returning {@code 1} (normal)
     * when the format has no EXIF orientation tag or the header is absent/malformed.
     */
    public static int readOrientation(Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buf = in.readNBytes(MAX_HEADER_BYTES);
            if (buf.length < 12) {
                return 1;
            }
            // JPEG: SOI (FF D8)
            if ((buf[0] & 0xFF) == 0xFF && (buf[1] & 0xFF) == 0xD8) {
                return readJpegOrientation(buf);
            }
            // TIFF: II 42 or MM 42
            if ((buf[0] == 'I' && buf[1] == 'I') || (buf[0] == 'M' && buf[1] == 'M')) {
                return readTiffOrientation(buf, 0, buf.length);
            }
            return 1;
        } catch (IOException ex) {
            return 1;
        }
    }

    /**
     * Applies EXIF orientation ({@code 1..8}) directly to the pixel grid so the resulting image
     * renders right-side-up in every viewer even after format conversion (e.g., JPEG → PNG/BMP/TIFF).
     */
    public static BufferedImage applyOrientation(BufferedImage source, int orientation) {
        if (orientation <= 1 || orientation > 8) {
            return source;
        }
        int srcW = source.getWidth();
        int srcH = source.getHeight();
        boolean swapAxes = orientation >= 5;
        int dstW = swapAxes ? srcH : srcW;
        int dstH = swapAxes ? srcW : srcH;

        AffineTransform tx = new AffineTransform();
        switch (orientation) {
            case 2 -> { // Flip horizontal
                tx.scale(-1.0, 1.0);
                tx.translate(-srcW, 0);
            }
            case 3 -> { // Rotate 180
                tx.translate(srcW, srcH);
                tx.rotate(Math.PI);
            }
            case 4 -> { // Flip vertical
                tx.scale(1.0, -1.0);
                tx.translate(0, -srcH);
            }
            case 5 -> { // Transpose (rotate 90 CW + flip horizontal)
                tx.rotate(Math.PI / 2.0);
                tx.scale(1.0, -1.0);
            }
            case 6 -> { // Rotate 90 CW
                tx.translate(srcH, 0);
                tx.rotate(Math.PI / 2.0);
            }
            case 7 -> { // Transverse (rotate 270 CW + flip horizontal)
                tx.scale(-1.0, 1.0);
                tx.translate(-srcH, 0);
                tx.translate(0, srcW);
                tx.rotate(3.0 * Math.PI / 2.0);
            }
            case 8 -> { // Rotate 270 CW (90 CCW)
                tx.translate(0, srcW);
                tx.rotate(3.0 * Math.PI / 2.0);
            }
            default -> {
                return source;
            }
        }

        int imageType = source.getColorModel().hasAlpha()
                ? BufferedImage.TYPE_INT_ARGB
                : BufferedImage.TYPE_INT_RGB;
        BufferedImage oriented = new BufferedImage(dstW, dstH, imageType);
        Graphics2D g = oriented.createGraphics();
        try {
            g.drawImage(source, tx, null);
        } finally {
            g.dispose();
        }
        return oriented;
    }

    private static int readJpegOrientation(byte[] buf) {
        int pos = 2;
        while (pos + 4 <= buf.length) {
            // Skip padding 0xFF bytes
            while (pos < buf.length && (buf[pos] & 0xFF) == 0xFF) {
                pos++;
            }
            if (pos >= buf.length) {
                return 1;
            }
            int marker = buf[pos++] & 0xFF;
            // SOS (DA) or EOI (D9): image data starts, stop scanning metadata segments
            if (marker == 0xDA || marker == 0xD9) {
                return 1;
            }
            // Standalone markers without length
            if (marker == 0x01 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (pos + 2 > buf.length) {
                return 1;
            }
            int segmentLen = ((buf[pos] & 0xFF) << 8) | (buf[pos + 1] & 0xFF);
            if (segmentLen < 2 || pos + segmentLen > buf.length) {
                return 1;
            }
            // APP1 (0xE1) with "Exif\0\0"
            if (marker == 0xE1 && segmentLen >= 8
                    && buf[pos + 2] == 'E' && buf[pos + 3] == 'x'
                    && buf[pos + 4] == 'i' && buf[pos + 5] == 'f'
                    && buf[pos + 6] == 0 && buf[pos + 7] == 0) {
                int tiffStart = pos + 8;
                int tiffLen = segmentLen - 8;
                int orientation = readTiffOrientation(buf, tiffStart, tiffLen);
                if (orientation >= 1 && orientation <= 8) {
                    return orientation;
                }
            }
            pos += segmentLen;
        }
        return 1;
    }

    private static int readTiffOrientation(byte[] buf, int base, int len) {
        if (len < 8 || base + len > buf.length) {
            return 1;
        }
        boolean littleEndian;
        if (buf[base] == 'I' && buf[base + 1] == 'I') {
            littleEndian = true;
        } else if (buf[base] == 'M' && buf[base + 1] == 'M') {
            littleEndian = false;
        } else {
            return 1;
        }

        int magic = readU16(buf, base + 2, littleEndian);
        if (magic != 42) {
            return 1;
        }
        long ifdOffset = readU32(buf, base + 4, littleEndian);
        if (ifdOffset < 8 || ifdOffset + 2 > len) {
            return 1;
        }

        int ifdPos = base + (int) ifdOffset;
        int entryCount = readU16(buf, ifdPos, littleEndian);
        int entriesStart = ifdPos + 2;
        for (int i = 0; i < entryCount; i++) {
            int entryPos = entriesStart + i * 12;
            if (entryPos + 12 > base + len) {
                break;
            }
            int tag = readU16(buf, entryPos, littleEndian);
            if (tag == TAG_ORIENTATION) {
                int value = readU16(buf, entryPos + 8, littleEndian);
                if (value >= 1 && value <= 8) {
                    return value;
                }
                return 1;
            }
        }
        return 1;
    }

    private static int readU16(byte[] buf, int offset, boolean littleEndian) {
        if (littleEndian) {
            return (buf[offset] & 0xFF) | ((buf[offset + 1] & 0xFF) << 8);
        }
        return ((buf[offset] & 0xFF) << 8) | (buf[offset + 1] & 0xFF);
    }

    private static long readU32(byte[] buf, int offset, boolean littleEndian) {
        if (littleEndian) {
            return (buf[offset] & 0xFFL)
                    | ((buf[offset + 1] & 0xFFL) << 8)
                    | ((buf[offset + 2] & 0xFFL) << 16)
                    | ((buf[offset + 3] & 0xFFL) << 24);
        }
        return ((buf[offset] & 0xFFL) << 24)
                | ((buf[offset + 1] & 0xFFL) << 16)
                | ((buf[offset + 2] & 0xFFL) << 8)
                | (buf[offset + 3] & 0xFFL);
    }
}
