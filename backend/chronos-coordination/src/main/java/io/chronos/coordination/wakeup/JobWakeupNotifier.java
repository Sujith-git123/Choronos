package io.chronos.coordination.wakeup;

/**
 * Best-effort low-latency wakeup notification ("doorbell").
 * Never used as a source of truth — workers always fall back to polling PostgreSQL.
 */
public interface JobWakeupNotifier {
    String CHANNEL = "chronos:jobs:available";

    void notifyJobsAvailable();
}
