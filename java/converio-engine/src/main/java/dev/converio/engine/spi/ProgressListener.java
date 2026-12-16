package dev.converio.engine.spi;

/**
 * Functional callback for monotonic conversion progress reporting ({@code 0.0} to {@code 1.0}).
 */
@FunctionalInterface
public interface ProgressListener {
    ProgressListener NOOP = (fraction, stage, message) -> {
    };

    void onProgress(double fraction, String stage, String message);
}
