package io.chronos.domain.policy;

import io.chronos.domain.model.JobPriority;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Computes effective scheduling priority using anti-starvation aging.
 *
 * <p>Formula: {@code baseWeight(priority) + min(maxBoost, floor(ageSeconds / agingIntervalSeconds) * agingBoost)}.
 * Matches the SQL expression in {@code docs/DATABASE_DESIGN.md} so database claiming and
 * in-memory priority queues rank jobs consistently.
 */
public final class AgingPolicy {
    public static final AgingPolicy DEFAULT = new AgingPolicy(Duration.ofSeconds(15), 15, 200);

    private final Duration agingInterval;
    private final int agingBoost;
    private final int maxBoost;

    public AgingPolicy(Duration agingInterval, int agingBoost, int maxBoost) {
        Objects.requireNonNull(agingInterval, "agingInterval must not be null");
        if (agingInterval.isZero() || agingInterval.isNegative()) {
            throw new IllegalArgumentException("agingInterval must be positive");
        }
        if (agingBoost < 0) {
            throw new IllegalArgumentException("agingBoost must be >= 0");
        }
        if (maxBoost < 0) {
            throw new IllegalArgumentException("maxBoost must be >= 0");
        }
        this.agingInterval = agingInterval;
        this.agingBoost = agingBoost;
        this.maxBoost = maxBoost;
    }

    public int effectiveScore(JobPriority priority, Instant availableAt, Instant now) {
        Objects.requireNonNull(priority, "priority must not be null");
        Objects.requireNonNull(availableAt, "availableAt must not be null");
        Objects.requireNonNull(now, "now must not be null");

        long waitedMillis = Math.max(0L, Duration.between(availableAt, now).toMillis());
        long intervalMillis = agingInterval.toMillis();
        long intervals = waitedMillis / intervalMillis;
        long boost = Math.min(maxBoost, intervals * agingBoost);
        return priority.baseWeight() + (int) boost;
    }

    public Duration agingInterval() {
        return agingInterval;
    }

    public int agingBoost() {
        return agingBoost;
    }

    public int maxBoost() {
        return maxBoost;
    }
}
