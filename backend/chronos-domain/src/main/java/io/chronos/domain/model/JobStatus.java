package io.chronos.domain.model;

/**
 * Strict lifecycle states for a Chronos job.
 * Legal transitions are enforced exclusively by {@link io.chronos.domain.policy.JobStateMachine}.
 */
public enum JobStatus {
    CREATED,
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED,
    RETRY_WAIT,
    CANCEL_REQUESTED,
    CANCELLED,
    DEAD_LETTER;

    public boolean isTerminal() {
        return this == COMPLETED || this == CANCELLED;
    }

    public boolean isClaimable() {
        return this == QUEUED || this == RETRY_WAIT;
    }

    public boolean isActiveLease() {
        return this == RUNNING || this == CANCEL_REQUESTED;
    }
}
