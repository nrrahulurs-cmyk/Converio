package dev.converio.engine.factory;

import dev.converio.engine.model.ConversionModels.ConversionOptions;
import dev.converio.engine.model.ConversionModels.DataOptions;
import dev.converio.engine.model.ConversionModels.DefaultOptions;
import dev.converio.engine.model.ConversionModels.ImageOptions;

import java.util.Map;
import java.util.Objects;

/**
 * Factory pattern materializing validated, strongly-typed {@link ConversionOptions} records
 * from raw protocol key-value maps.
 */
public final class ConversionOptionsFactory {
    private ConversionOptionsFactory() {
    }

    public static ImageOptions createImageOptions(Map<String, Object> rawOptions) {
        if (rawOptions == null || rawOptions.isEmpty()) {
            return ImageOptions.defaults();
        }
        int quality = intOpt(rawOptions, "quality", ImageOptions.DEFAULT_QUALITY);
        int maxWidth = intOpt(rawOptions, "maxWidth", 0);
        int maxHeight = intOpt(rawOptions, "maxHeight", 0);
        boolean grayscale = boolOpt(rawOptions, "grayscale", false);
        int bgRgb = intOpt(rawOptions, "backgroundRgb", ImageOptions.DEFAULT_WHITE_RGB);
        int rotationDegrees = intOpt(rawOptions, "rotationDegrees", 0);
        boolean flipHorizontal = boolOpt(rawOptions, "flipHorizontal", false);
        boolean flipVertical = boolOpt(rawOptions, "flipVertical", false);
        int resizePercent = intOpt(rawOptions, "resizePercent", 0);
        int longEdge = intOpt(rawOptions, "longEdge", 0);
        String tiffCompression = rawOptions.get("tiffCompression") instanceof String s
                ? s : ImageOptions.DEFAULT_TIFF_COMPRESSION;
        return new ImageOptions(quality, maxWidth, maxHeight, grayscale, bgRgb,
                rotationDegrees, flipHorizontal, flipVertical, resizePercent, longEdge, tiffCompression);
    }

    public static DataOptions createDataOptions(Map<String, Object> rawOptions) {
        if (rawOptions == null || rawOptions.isEmpty()) {
            return DataOptions.defaults();
        }
        boolean pretty = boolOpt(rawOptions, "pretty", true);
        String rootName = rawOptions.get("xmlRootName") instanceof String s ? s : "records";
        String itemName = rawOptions.get("xmlItemName") instanceof String s ? s : "item";
        char delimiter = ',';
        if (rawOptions.get("csvDelimiter") instanceof String d && !d.isEmpty()) {
            delimiter = d.charAt(0);
        }
        return new DataOptions(pretty, rootName, itemName, delimiter);
    }

    @SuppressWarnings("unchecked")
    public static <O extends ConversionOptions> O create(Class<O> optionsType, Map<String, Object> rawOptions) {
        Objects.requireNonNull(optionsType, "optionsType");
        if (optionsType == ImageOptions.class) {
            return (O) createImageOptions(rawOptions);
        }
        if (optionsType == DataOptions.class) {
            return (O) createDataOptions(rawOptions);
        }
        if (optionsType == DefaultOptions.class) {
            return (O) DefaultOptions.INSTANCE;
        }
        throw new IllegalArgumentException("Unsupported ConversionOptions subtype: " + optionsType.getName());
    }

    private static int intOpt(Map<String, Object> map, String key, int fallback) {
        Object val = map.get(key);
        if (val instanceof Number n) {
            return n.intValue();
        }
        if (val instanceof String s && !s.isBlank()) {
            return Integer.parseInt(s.trim());
        }
        return fallback;
    }

    private static boolean boolOpt(Map<String, Object> map, String key, boolean fallback) {
        Object val = map.get(key);
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof String s && !s.isBlank()) {
            return Boolean.parseBoolean(s.trim());
        }
        return fallback;
    }
}
