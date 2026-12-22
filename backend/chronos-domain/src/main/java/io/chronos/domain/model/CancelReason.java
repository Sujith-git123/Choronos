package io.chronos.domain.model;

/**
 * Reason for a cooperative cancellation signal delivered to a running job.
 */
public enum CancelReason {
    OPERATOR,
    TIMEOUT,
    SHUTDOWN
}
