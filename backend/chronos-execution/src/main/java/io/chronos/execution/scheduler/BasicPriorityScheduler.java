package io.chronos.execution.scheduler;

import io.chronos.domain.model.Job;
import io.chronos.domain.policy.AgingPolicy;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Pure priority + anti-starvation aging scheduler independent of Spring controllers.
 * Selects eligible jobs up to available worker capacity in deterministic order.
 */
public final class BasicPriorityScheduler {
    private final AgingPolicy agingPolicy;
    private final Clock clock;

    public BasicPriorityScheduler(AgingPolicy agingPolicy, Clock clock) {
        this.agingPolicy = Objects.requireNonNull(agingPolicy, "agingPolicy must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public Comparator<Job> comparatorAt(Instant now) {
        return (a, b) -> {
            int scoreA = agingPolicy.effectiveScore(a.priority(), a.availableAt(), now);
            int scoreB = agingPolicy.effectiveScore(b.priority(), b.availableAt(), now);
            int scoreCmp = Integer.compare(scoreB, scoreA); // higher score first
            if (scoreCmp != 0) {
                return scoreCmp;
            }
            int availCmp = a.availableAt().compareTo(b.availableAt()); // older availableAt first
            if (availCmp != 0) {
                return availCmp;
            }
            return a.createdAt().compareTo(b.createdAt());
        };
    }

    /**
     * Selects up to {@code availableCapacity} claimable jobs whose {@code availableAt <= now},
     * ordered by effective aging priority score descending.
     */
    public List<Job> selectNextJobs(List<Job> candidates, int availableCapacity) {
        Objects.requireNonNull(candidates, "candidates must not be null");
        if (availableCapacity <= 0) {
            return List.of();
        }
        Instant now = clock.instant();
        return candidates.stream()
                .filter(job -> job.status().isClaimable())
                .filter(job -> !job.availableAt().isAfter(now))
                .sorted(comparatorAt(now))
                .limit(availableCapacity)
                .toList();
    }
}
