package io.chronos.execution.handler;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.exception.JobCancelledException;
import io.chronos.domain.exception.NonRetryableJobException;
import io.chronos.domain.model.CancelReason;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobHandler;
import io.chronos.domain.spi.JobResult;

import java.time.Duration;
import java.util.Map;

/**
 * I/O-style handler simulating email delivery with recipient validation and idempotency key forwarding.
 */
public final class EmailSimulationJob implements JobHandler {
    public static final String TYPE = "EMAIL_SIMULATION";

    @Override
    public String jobType() {
        return TYPE;
    }

    @Override
    public JobResult execute(JobContext context) {
        JsonNode payload = PayloadHelper.parseObject(context.payloadJson());
        String to = payload.path("to").asText("");
        if (to.isBlank() || !to.contains("@")) {
            throw new NonRetryableJobException("INVALID_RECIPIENT", "Field 'to' must be a valid email address");
        }
        String subject = payload.path("subject").asText("Chronos Notification");
        long latencyMs = PayloadHelper.boundedLong(payload, "simulateDelayMs", 50L, 0L, 30_000L);

        try {
            if (context.awaitCancellation(Duration.ofMillis(latencyMs))) {
                throw new JobCancelledException(context.cancelReason());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JobCancelledException(CancelReason.SHUTDOWN);
        }

        return JobResult.success(PayloadHelper.toJson(Map.of(
                "delivered", true,
                "to", to,
                "subject", subject,
                "providerMessageId", "msg-" + context.fencedIdempotencyKey()
        )));
    }
}
