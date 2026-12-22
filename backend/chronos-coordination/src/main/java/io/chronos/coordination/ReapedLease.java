package io.chronos.coordination;

import io.chronos.domain.model.JobStatus;

import java.util.UUID;

/**
 * Summary of an expired lease reclaimed by the lease reaper.
 */
public record ReapedLease(
        UUID jobId,
        String oldWorkerId,
        long oldGeneration,
        JobStatus newStatus
) {
}
