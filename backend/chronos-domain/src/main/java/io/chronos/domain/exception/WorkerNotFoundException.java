package io.chronos.domain.exception;

public class WorkerNotFoundException extends ChronosException {
    private final String workerId;

    public WorkerNotFoundException(String workerId) {
        super("WORKER_NOT_FOUND", "Worker not found: " + workerId);
        this.workerId = workerId;
    }

    public String workerId() {
        return workerId;
    }
}
