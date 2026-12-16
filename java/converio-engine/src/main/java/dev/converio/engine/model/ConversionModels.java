package dev.converio.engine.model;

import java.nio.file.Path;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable domain models for conversion edges, typed options (Java 21 sealed hierarchy),
 * generic requests, and structured conversion results.
 */
public final class ConversionModels {
    private ConversionModels() {
    }

    public record ConversionEdge(FormatId from, FormatId to) {
        public ConversionEdge {
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
        }
    }

    /**
     * Sealed hierarchy of converter-specific options demonstrating Java 21 algebraic data types
     * and defensive invariant enforcement in compact record constructors.
     */
    public sealed interface ConversionOptions
            permits DefaultOptions, ImageOptions, DataOptions {
    }

    public record DefaultOptions() implements ConversionOptions {
        public static final DefaultOptions INSTANCE = new DefaultOptions();
    }

    public record ImageOptions(
            int quality,
            int maxWidth,
            int maxHeight,
            boolean grayscale,
            int backgroundRgb
    ) implements ConversionOptions {
        public static final int DEFAULT_QUALITY = 90;
        public static final int DEFAULT_WHITE_RGB = 0xFFFFFF;

        public ImageOptions {
            if (quality < 1 || quality > 100) {
                throw new IllegalArgumentException("Image quality must be between 1 and 100, got: " + quality);
            }
            if (maxWidth < 0 || maxHeight < 0) {
                throw new IllegalArgumentException("maxWidth and maxHeight must be >= 0.");
            }
            backgroundRgb = backgroundRgb & 0xFFFFFF;
        }

        public static ImageOptions defaults() {
            return new ImageOptions(DEFAULT_QUALITY, 0, 0, false, DEFAULT_WHITE_RGB);
        }
    }

    public record DataOptions(
            boolean pretty,
            String xmlRootName,
            String xmlItemName,
            char csvDelimiter
    ) implements ConversionOptions {
        public DataOptions {
            xmlRootName = (xmlRootName == null || xmlRootName.isBlank()) ? "records" : xmlRootName.trim();
            xmlItemName = (xmlItemName == null || xmlItemName.isBlank()) ? "item" : xmlItemName.trim();
            if (csvDelimiter == '\0' || csvDelimiter == '\r' || csvDelimiter == '\n') {
                throw new IllegalArgumentException("Invalid CSV delimiter.");
            }
        }

        public static DataOptions defaults() {
            return new DataOptions(true, "records", "item", ',');
        }
    }

    /**
     * Generic conversion request parameterized by its strongly-typed {@link ConversionOptions}.
     */
    public record ConversionRequest<O extends ConversionOptions>(
            Path inputPath,
            Path outputPath,
            FormatId from,
            FormatId to,
            O options
    ) {
        public ConversionRequest {
            Objects.requireNonNull(inputPath, "inputPath");
            Objects.requireNonNull(outputPath, "outputPath");
            Objects.requireNonNull(from, "from");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(options, "options");
        }
    }

    public record ConversionResult(
            String converterId,
            String from,
            String to,
            String outputPath,
            long bytesWritten,
            long durationMs,
            String sha256,
            Map<String, Object> metadata
    ) {
        public ConversionResult {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }
    }
}
