package io.chronos.domain.exception;

import io.chronos.domain.model.CancelReason;

public class JobCancelledException extends ChronosException {
    private final CancelReason reason;

    public JobCancelledException(CancelReason reason) {
        super("JOB_CANCELLED", "Job execution cancelled: " + reason);
        this.reason = reason;
    }

    public CancelReason reason() {
        return reason;
    }
}
