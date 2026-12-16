package dev.converio.engine.exception;

/**
 * Machine-readable error codes emitted across Converio's versioned JSON IPC protocol.
 */
public enum ErrorCode {
    UNSUPPORTED_CONVERSION,
    INVALID_INPUT,
    IO_ERROR,
    CONVERSION_FAILED,
    PROTOCOL_ERROR,
    PROTOCOL_VERSION_UNSUPPORTED
}
