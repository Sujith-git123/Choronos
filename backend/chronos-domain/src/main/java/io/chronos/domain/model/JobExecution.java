package io.chronos.domain.model;

import java.time.Instant;
import java.util.UUID;

/**
 * Immutable snapshot of a single execution attempt recorded in {@code job_executions}.
 */
public record JobExecution(
        UUID id,
        UUID jobId,
        String workerId,
        long executionGeneration,
        int attemptNumber,
        JobExecutionStatus status,
        Instant startedAt,
        Instant finishedAt,
        Long durationMs,
        String resultJson,
        String errorClass,
        String errorMessage,
        String errorStacktrace,
        Boolean retryable,
        boolean fencedOut
) {
}
