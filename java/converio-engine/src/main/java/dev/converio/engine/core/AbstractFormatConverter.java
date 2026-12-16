package dev.converio.engine.core;

import dev.converio.engine.exception.ConverioException;
import dev.converio.engine.exception.ConverioException.ConversionCancelledException;
import dev.converio.engine.exception.ConverioException.ConversionIoException;
import dev.converio.engine.exception.ConverioException.InvalidInputException;
import dev.converio.engine.exception.ConverioException.UnsupportedConversionException;
import dev.converio.engine.model.ConversionModels.ConversionOptions;
import dev.converio.engine.model.ConversionModels.ConversionRequest;
import dev.converio.engine.model.ConversionModels.ConversionResult;
import dev.converio.engine.spi.FormatConverter;
import dev.converio.engine.spi.ProgressListener;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;

/**
 * Abstract Template Method base class encapsulating common file validation, staging, atomic replacement,
 * SHA-256 verification digesting, cleanup on error, and execution timing across all Converio Java converters.
 *
 * @param <O> strongly-typed options subtype
 */
public abstract class AbstractFormatConverter<O extends ConversionOptions> implements FormatConverter<O> {

    @Override
    public final ConversionResult convert(ConversionRequest<O> request) throws ConverioException {
        if (!supports(request.from(), request.to())) {
            throw new UnsupportedConversionException(request.from().value(), request.to().value());
        }

        ProgressListener progress = request.progressListener();
        checkCancelled();
        progress.onProgress(0.05, "validating", "Validating input file");

        Path input = request.inputPath().toAbsolutePath().normalize();
        Path output = request.outputPath().toAbsolutePath().normalize();
        validateInputFile(input);

        long startNanos = System.nanoTime();
        Path staged = null;
        try {
            Path parent = output.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            staged = Files.createTempFile(parent != null ? parent : Path.of("."), ".converio-stage-", "." + request.to().value());

            checkCancelled();
            Map<String, Object> metadata = doConvert(input, staged, request);
            checkCancelled();

            if (!Files.exists(staged) || Files.size(staged) == 0) {
                throw new ConverioException.ConversionProcessingException(
                        "Converter '" + id() + "' produced an empty output file for " + request.from() + " -> " + request.to());
            }

            progress.onProgress(0.92, "finalizing", "Committing converted output");
            moveAtomically(staged, output);
            staged = null;

            long bytes = Files.size(output);
            String sha256 = computeSha256(output);
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
            progress.onProgress(1.0, "done", "Conversion complete");

            return new ConversionResult(
                    id(),
                    request.from().value(),
                    request.to().value(),
                    output.toString(),
                    bytes,
                    durationMs,
                    sha256,
                    metadata
            );
        } catch (ConverioException ex) {
            throw ex;
        } catch (IOException ex) {
            throw new ConversionIoException("File I/O failed during " + request.from() + " -> " + request.to() + ": " + ex.getMessage(), ex);
        } finally {
            if (staged != null) {
                try {
                    Files.deleteIfExists(staged);
                } catch (IOException ignored) {
                    // Best-effort cleanup of failed staging file.
                }
            }
        }
    }

    /**
     * Checks thread interruption state and throws a structured {@link ConversionCancelledException} if cancelled.
     */
    protected static void checkCancelled() throws ConversionCancelledException {
        if (Thread.currentThread().isInterrupted()) {
            throw new ConversionCancelledException("Conversion was cancelled.");
        }
    }

    /**
     * Concrete subclasses implement format-specific conversion from {@code input} into {@code stagedOutput}.
     *
     * @return optional converter-specific metadata (e.g. image dimensions, record count)
     */
    protected abstract Map<String, Object> doConvert(Path input, Path stagedOutput, ConversionRequest<O> request)
            throws ConverioException, IOException;

    private static void validateInputFile(Path input) throws ConverioException {
        if (!Files.exists(input)) {
            throw new InvalidInputException("Input file does not exist: " + input);
        }
        if (!Files.isRegularFile(input)) {
            throw new InvalidInputException("Input path is not a regular file: " + input);
        }
        if (!Files.isReadable(input)) {
            throw new InvalidInputException("Input file is not readable: " + input);
        }
        try {
            if (Files.size(input) == 0) {
                throw new InvalidInputException("Input file is empty: " + input);
            }
        } catch (IOException ex) {
            throw new ConversionIoException("Could not inspect input file size: " + input, ex);
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static String computeSha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = Files.newInputStream(file);
                 DigestInputStream dis = new DigestInputStream(in, digest)) {
                byte[] buffer = new byte[8192];
                while (dis.read(buffer) != -1) {
                    // stream through digest
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable in JDK", ex);
        }
    }
}
