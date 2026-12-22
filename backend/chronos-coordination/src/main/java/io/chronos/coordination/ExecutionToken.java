package io.chronos.coordination;

import java.util.UUID;

/**
 * Pair identifying a specific job execution lease for fencing checks and pairwise renewal.
 */
public record ExecutionToken(UUID jobId, long executionGeneration) {
}
