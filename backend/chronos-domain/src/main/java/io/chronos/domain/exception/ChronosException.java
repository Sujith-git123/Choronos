package io.chronos.domain.exception;

/**
 * Base class for all Chronos domain exceptions with stable machine-readable error codes.
 */
public abstract class ChronosException extends RuntimeException {
    private final String errorCode;

    protected ChronosException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    protected ChronosException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
