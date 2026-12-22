package io.chronos.domain.policy;

import io.chronos.domain.exception.InvalidJobStateTransitionException;
import io.chronos.domain.model.JobStatus;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Authoritative finite state machine enforcing legal {@link JobStatus} transitions across Chronos.
 * Mirrors the transition matrix documented in {@code docs/ARCHITECTURE.md}.
 */
public final class JobStateMachine {
    private static final Map<JobStatus, Set<JobStatus>> ALLOWED_TRANSITIONS;

    static {
        Map<JobStatus, Set<JobStatus>> map = new EnumMap<>(JobStatus.class);
        map.put(JobStatus.CREATED, EnumSet.of(JobStatus.QUEUED, JobStatus.CANCELLED));
        map.put(JobStatus.QUEUED, EnumSet.of(JobStatus.RUNNING, JobStatus.CANCELLED));
        map.put(JobStatus.RUNNING, EnumSet.of(
                JobStatus.COMPLETED,
                JobStatus.RETRY_WAIT,
                JobStatus.FAILED,
                JobStatus.CANCEL_REQUESTED,
                JobStatus.QUEUED
        ));
        map.put(JobStatus.CANCEL_REQUESTED, EnumSet.of(
                JobStatus.CANCELLED,
                JobStatus.COMPLETED,
                JobStatus.FAILED,
                JobStatus.QUEUED
        ));
        map.put(JobStatus.RETRY_WAIT, EnumSet.of(
                JobStatus.QUEUED,
                JobStatus.RUNNING,
                JobStatus.CANCELLED
        ));
        map.put(JobStatus.FAILED, EnumSet.of(JobStatus.DEAD_LETTER, JobStatus.QUEUED));
        map.put(JobStatus.DEAD_LETTER, EnumSet.of(JobStatus.QUEUED));
        map.put(JobStatus.COMPLETED, EnumSet.noneOf(JobStatus.class));
        map.put(JobStatus.CANCELLED, EnumSet.noneOf(JobStatus.class));
        ALLOWED_TRANSITIONS = Map.copyOf(map);
    }

    private JobStateMachine() {
    }

    public static boolean canTransition(JobStatus from, JobStatus to) {
        Objects.requireNonNull(from, "from status must not be null");
        Objects.requireNonNull(to, "to status must not be null");
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of()).contains(to);
    }

    public static JobStatus validateTransition(JobStatus from, JobStatus to) {
        if (!canTransition(from, to)) {
            throw new InvalidJobStateTransitionException(from, to);
        }
        return to;
    }

    public static Set<JobStatus> allowedTargets(JobStatus from) {
        Objects.requireNonNull(from, "from status must not be null");
        return ALLOWED_TRANSITIONS.getOrDefault(from, Set.of());
    }
}
