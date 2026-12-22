package io.chronos.domain.exception;

/**
 * Thrown by job handlers for permanent failures (e.g. invalid payload) that must go directly to FAILED/DEAD_LETTER.
 */
public class NonRetryableJobException extends ChronosException {
    public NonRetryableJobException(String errorCode, String message) {
        super(errorCode, message);
    }

    public NonRetryableJobException(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
