package io.chronos.execution.handler;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.exception.JobCancelledException;
import io.chronos.domain.model.CancelReason;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobHandler;
import io.chronos.domain.spi.JobResult;

import java.time.Duration;
import java.util.Map;

/**
 * Cooperatively cancellable long-running job used to verify timeouts, operator cancel, and lease renewal.
 * Uses {@link JobContext#awaitCancellation(Duration)} so cancellations wake the thread immediately.
 */
public final class LongRunningJob implements JobHandler {
    public static final String TYPE = "LONG_RUNNING";

    @Override
    public String jobType() {
        return TYPE;
    }

    @Override
    public JobResult execute(JobContext context) {
        JsonNode payload = PayloadHelper.parseObject(context.payloadJson());
        int steps = (int) PayloadHelper.boundedLong(payload, "steps", 5L, 1L, 1000L);
        long stepDurationMs = PayloadHelper.boundedLong(payload, "stepDurationMs", 200L, 1L, 10_000L);

        int completedSteps = 0;
        try {
            for (int i = 1; i <= steps; i++) {
                context.throwIfCancelled();
                if (context.awaitCancellation(Duration.ofMillis(stepDurationMs))) {
                    throw new JobCancelledException(context.cancelReason());
                }
                completedSteps = i;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JobCancelledException(CancelReason.SHUTDOWN);
        }

        return JobResult.success(PayloadHelper.toJson(Map.of(
                "completedSteps", completedSteps,
                "totalSteps", steps
        )));
    }
}
