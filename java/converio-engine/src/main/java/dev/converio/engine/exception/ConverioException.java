package dev.converio.engine.exception;

import java.util.Objects;

/**
 * Base checked domain exception for all Converio Java engine failures.
 * Encapsulates a stable {@link ErrorCode} for structured JSON protocol reporting.
 */
public class ConverioException extends Exception {
    private final ErrorCode errorCode;

    public ConverioException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public ConverioException(ErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode");
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public static final class UnsupportedConversionException extends ConverioException {
        public UnsupportedConversionException(String from, String to) {
            super(ErrorCode.UNSUPPORTED_CONVERSION, "Unsupported conversion: " + from + " -> " + to);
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

    public static final class ProtocolException extends ConverioException {
        public ProtocolException(ErrorCode code, String message) {
            super(code, message);
        }

        public ProtocolException(String message, Throwable cause) {
            super(ErrorCode.PROTOCOL_ERROR, message, cause);
        }
    }
}
