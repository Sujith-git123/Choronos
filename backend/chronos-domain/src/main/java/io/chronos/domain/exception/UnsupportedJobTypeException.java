package io.chronos.domain.exception;

public class UnsupportedJobTypeException extends ChronosException {
    private final String jobType;

    public UnsupportedJobTypeException(String jobType) {
        super("UNSUPPORTED_JOB_TYPE", "Unsupported job type: " + jobType);
        this.jobType = jobType;
    }

    public String jobType() {
        return jobType;
    }
}
