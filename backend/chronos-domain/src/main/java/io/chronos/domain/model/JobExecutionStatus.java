package io.chronos.domain.model;

/**
 * Outcome status of a single execution attempt inside {@code job_executions}.
 */
public enum JobExecutionStatus {
    RUNNING,
    COMPLETED,
    FAILED,
    TIMED_OUT,
    CANCELLED,
    ABANDONED,
    FENCED_OUT
}
