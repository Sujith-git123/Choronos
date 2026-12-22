package io.chronos.domain.exception;

import io.chronos.domain.model.JobStatus;

public class InvalidJobStateTransitionException extends ChronosException {
    private final JobStatus fromStatus;
    private final JobStatus toStatus;

    public InvalidJobStateTransitionException(JobStatus fromStatus, JobStatus toStatus) {
        super(
                "INVALID_STATE_TRANSITION",
                "Illegal job state transition from %s to %s".formatted(fromStatus, toStatus)
        );
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
    }

    public JobStatus fromStatus() {
        return fromStatus;
    }

    public JobStatus toStatus() {
        return toStatus;
    }
}
