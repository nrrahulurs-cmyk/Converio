package dev.converio.engine.model;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Encapsulated, canonical file format identifier (e.g. {@code jpeg -> jpg}, {@code yml -> yaml}, {@code tif -> tiff}).
 */
public record FormatId(String value) implements Comparable<FormatId> {
    private static final Map<String, String> ALIASES = Map.of(
            "jpeg", "jpg",
            "jpe", "jpg",
            "tif", "tiff",
            "yml", "yaml"
    );

    public FormatId {
        Objects.requireNonNull(value, "format value");
        String cleaned = value.trim().toLowerCase(Locale.ROOT);
        if (cleaned.startsWith(".")) {
            cleaned = cleaned.substring(1);
        }
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("Format id must not be blank.");
        }
        value = ALIASES.getOrDefault(cleaned, cleaned);
    }

    public static FormatId of(String raw) {
        return new FormatId(raw);
    }

    @Override
    public int compareTo(FormatId other) {
        return this.value.compareTo(other.value);
    }

    @Override
    public String toString() {
        return value;
    }
}
