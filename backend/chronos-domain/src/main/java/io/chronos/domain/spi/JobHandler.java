package io.chronos.domain.spi;

/**
 * Pluggable execution contract for built-in Chronos job types.
 * Implementations must be thread-safe and check {@link JobContext#isCancelled()} cooperatively.
 */
public interface JobHandler {
    /**
     * Unique job type identifier (e.g. {@code EMAIL_SIMULATION}).
     */
    String jobType();

    /**
     * Executes the job using the provided context. Must not execute arbitrary untrusted code.
     */
    JobResult execute(JobContext context);
}
