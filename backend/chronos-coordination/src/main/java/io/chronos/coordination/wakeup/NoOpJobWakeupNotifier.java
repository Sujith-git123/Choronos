package io.chronos.coordination.wakeup;

public final class NoOpJobWakeupNotifier implements JobWakeupNotifier {
    @Override
    public void notifyJobsAvailable() {
        // Polling fallback discovers queued jobs automatically.
    }
}
