package io.chronos.domain.exception;

/**
 * Thrown by job handlers for transient failures that should be retried with backoff.
 */
public class RetryableJobException extends ChronosException {
    public RetryableJobException(String errorCode, String message) {
        super(errorCode, message);
    }

    public RetryableJobException(String errorCode, String message, Throwable cause) {
        super(errorCode, message, cause);
    }
}
