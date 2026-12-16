package dev.converio.engine.exception;

import java.util.Map;
import java.util.Objects;

/**
 * Base checked domain exception for all Converio Java engine failures.
 * Encapsulates a stable {@link ErrorCode} and optional structured details for JSON protocol reporting.
 */
public class ConverioException extends Exception {
    private final ErrorCode errorCode;
    private final Map<String, Object> details;

    public ConverioException(ErrorCode errorCode, String message) {
        this(errorCode, message, null, Map.of());
    }

    public ConverioException(ErrorCode errorCode, String message, Throwable cause) {
        this(errorCode, message, cause, Map.of());
    }

    public ConverioException(ErrorCode errorCode, String message, Throwable cause, Map<String, Object> details) {
        super(message, cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
        this.details = details == null ? Map.of() : Map.copyOf(details);
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public Map<String, Object> getDetails() {
        return details;
    }

    public static final class UnsupportedConversionException extends ConverioException {
        public UnsupportedConversionException(String from, String to) {
            super(ErrorCode.UNSUPPORTED_CONVERSION, "Unsupported conversion: " + from + " -> " + to,
                    null, Map.of("from", from, "to", to));
        }
    }

    public static final class InvalidInputException extends ConverioException {
        public InvalidInputException(String message) {
            super(ErrorCode.INVALID_INPUT, message);
        }

        public InvalidInputException(String message, Throwable cause) {
            super(ErrorCode.INVALID_INPUT, message, cause);
        }
    }

    public static final class ConversionIoException extends ConverioException {
        public ConversionIoException(String message, Throwable cause) {
            super(ErrorCode.IO_ERROR, message, cause);
        }
    }

    public static final class ConversionProcessingException extends ConverioException {
        public ConversionProcessingException(String message) {
            super(ErrorCode.CONVERSION_FAILED, message);
        }

        public ConversionProcessingException(String message, Throwable cause) {
            super(ErrorCode.CONVERSION_FAILED, message, cause);
        }
    }

    public static final class ConversionCancelledException extends ConverioException {
        public ConversionCancelledException(String message) {
            super(ErrorCode.CANCELLED, message);
        }
    }

    public static final class EngineOverloadedException extends ConverioException {
        public EngineOverloadedException(int queueCapacity) {
            super(ErrorCode.ENGINE_OVERLOADED,
                    "Java conversion worker queue is full (capacity=" + queueCapacity + ").",
                    null,
                    Map.of("queueCapacity", queueCapacity));
        }
    }

    public static final class ProtocolException extends ConverioException {
        public ProtocolException(ErrorCode code, String message) {
            super(code, message);
        }

        public ProtocolException(String message, Throwable cause) {
            super(ErrorCode.PROTOCOL_ERROR, message, cause);
        }
    }
}
