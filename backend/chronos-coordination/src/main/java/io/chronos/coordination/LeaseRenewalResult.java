package io.chronos.coordination;

import java.util.Set;
import java.util.UUID;

/**
 * Result of a batch lease renewal heartbeat.
 *
 * @param renewedJobIds   jobs whose leases were extended cleanly
 * @param cancelledJobIds active jobs where the control plane requested cooperative cancellation
 * @param fencedOutJobIds jobs whose lease is no longer held by this worker/generation
 */
public record LeaseRenewalResult(
        Set<UUID> renewedJobIds,
        Set<UUID> cancelledJobIds,
        Set<UUID> fencedOutJobIds
) {
}
