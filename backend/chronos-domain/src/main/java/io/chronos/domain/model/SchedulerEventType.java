package io.chronos.domain.model;

/**
 * Well-known lifecycle event types persisted in {@code scheduler_events}.
 */
public enum SchedulerEventType {
    JOB_SUBMITTED,
    JOB_QUEUED,
    JOB_CLAIMED,
    JOB_COMPLETED,
    JOB_FAILED,
    JOB_RETRY_SCHEDULED,
    JOB_RETRY_PROMOTED,
    JOB_CANCEL_REQUESTED,
    JOB_CANCELLED,
    JOB_MOVED_TO_DLQ,
    JOB_REPLAYED,
    MANUAL_RETRY_REQUESTED,
    LEASE_EXPIRED,
    FENCED_OUT,
    JOB_TIMED_OUT,
    WORKER_REGISTERED,
    WORKER_DRAINING,
    WORKER_STOPPED,
    WORKER_MARKED_DEAD
}
