package io.chronos.domain.policy;

import java.time.Duration;
import java.util.Objects;
import java.util.function.DoubleSupplier;

/**
 * Exponential backoff calculator with optional full jitter to prevent synchronized retry storms.
 *
 * <p>Attempt 1 -> initialDelay (1s), Attempt 2 -> 2s, Attempt 3 -> 4s, Attempt 4 -> 8s, capped at {@code maxDelay}.
 */
public final class RetryPolicy {
    public static final RetryPolicy DEFAULT = new RetryPolicy(Duration.ofSeconds(1), Duration.ofSeconds(60), true);

    private final Duration initialDelay;
    private final Duration maxDelay;
    private final boolean jitterEnabled;

    public RetryPolicy(Duration initialDelay, Duration maxDelay, boolean jitterEnabled) {
        Objects.requireNonNull(initialDelay, "initialDelay must not be null");
        Objects.requireNonNull(maxDelay, "maxDelay must not be null");
        if (initialDelay.isZero() || initialDelay.isNegative()) {
            throw new IllegalArgumentException("initialDelay must be positive");
        }
        if (maxDelay.compareTo(initialDelay) < 0) {
            throw new IllegalArgumentException("maxDelay must be >= initialDelay");
        }
        this.initialDelay = initialDelay;
        this.maxDelay = maxDelay;
        this.jitterEnabled = jitterEnabled;
    }

    /**
     * Computes backoff delay for a failed attempt (1-based: first failure has {@code failedAttempt = 1}).
     */
    public Duration nextDelay(int failedAttempt, DoubleSupplier randomUnitSupplier) {
        if (failedAttempt < 1) {
            throw new IllegalArgumentException("failedAttempt must be >= 1");
        }
        Objects.requireNonNull(randomUnitSupplier, "randomUnitSupplier must not be null");

        int exponent = Math.min(failedAttempt - 1, 30);
        long baseMs = initialDelay.toMillis();
        long maxMs = maxDelay.toMillis();
        long exponentialMs = (baseMs > (maxMs >> exponent)) ? maxMs : baseMs << exponent;
        long cappedMs = Math.min(maxMs, exponentialMs);

        if (!jitterEnabled) {
            return Duration.ofMillis(cappedMs);
        }
        double unit = Math.clamp(randomUnitSupplier.getAsDouble(), 0.0, 1.0);
        long jitteredMs = Math.max(1L, Math.round(cappedMs * unit));
        return Duration.ofMillis(jitteredMs);
    }

    public Duration initialDelay() {
        return initialDelay;
    }

    public Duration maxDelay() {
        return maxDelay;
    }

    public boolean jitterEnabled() {
        return jitterEnabled;
    }
}
