package io.chronos.domain.model;

/**
 * Supported job priority tiers with base scheduling weights used by the anti-starvation aging formula.
 */
public enum JobPriority {
    HIGH(100),
    MEDIUM(50),
    LOW(10);

    private final int baseWeight;

    JobPriority(int baseWeight) {
        this.baseWeight = baseWeight;
    }

    public int baseWeight() {
        return baseWeight;
    }
}
