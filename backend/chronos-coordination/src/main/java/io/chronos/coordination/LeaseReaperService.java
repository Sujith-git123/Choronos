package io.chronos.coordination;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Objects;

/**
 * Recovers jobs stranded by crashed or network-partitioned workers whose leases have expired.
 */
public class LeaseReaperService {
    private static final Logger log = LoggerFactory.getLogger(LeaseReaperService.class);

    private final CoordinationRepository coordinationRepository;
    private final int reapBatchSize;
    private final int staleWorkerSeconds;

    public LeaseReaperService(CoordinationRepository coordinationRepository, int reapBatchSize, int staleWorkerSeconds) {
        this.coordinationRepository = Objects.requireNonNull(coordinationRepository, "coordinationRepository must not be null");
        this.reapBatchSize = Math.max(1, reapBatchSize);
        this.staleWorkerSeconds = Math.max(5, staleWorkerSeconds);
    }

    public List<ReapedLease> reapOnce() {
        try {
            return coordinationRepository.reapExpiredLeases(reapBatchSize, staleWorkerSeconds);
        } catch (RuntimeException e) {
            log.error("Lease reaper cycle failed; will retry on next tick", e);
            return List.of();
        }
    }
}
