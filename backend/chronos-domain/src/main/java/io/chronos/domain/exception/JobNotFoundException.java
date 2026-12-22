package io.chronos.domain.exception;

import java.util.UUID;

public class JobNotFoundException extends ChronosException {
    private final UUID jobId;

    public JobNotFoundException(UUID jobId) {
        super("JOB_NOT_FOUND", "Job not found: " + jobId);
        this.jobId = jobId;
    }

    public UUID jobId() {
        return jobId;
    }
}
