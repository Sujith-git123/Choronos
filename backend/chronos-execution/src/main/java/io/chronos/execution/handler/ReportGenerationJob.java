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
 * Multi-stage report generation handler demonstrating checkpointed cooperative cancellation.
 */
public final class ReportGenerationJob implements JobHandler {
    public static final String TYPE = "REPORT_GENERATION";

    @Override
    public String jobType() {
        return TYPE;
    }

    @Override
    public JobResult execute(JobContext context) {
        JsonNode payload = PayloadHelper.parseObject(context.payloadJson());
        String reportName = payload.path("reportName").asText("summary-report");
        String format = payload.path("format").asText("PDF");
        int rows = (int) PayloadHelper.boundedLong(payload, "rows", 5_000L, 100L, 1_000_000L);
        long totalDelayMs = PayloadHelper.boundedLong(payload, "simulateDelayMs", 120L, 0L, 30_000L);
        int stages = 4;
        long stageDelayMs = totalDelayMs / stages;

        try {
            long checksum = 0L;
            for (int stage = 1; stage <= stages; stage++) {
                context.throwIfCancelled();
                if (stageDelayMs > 0 && context.awaitCancellation(Duration.ofMillis(stageDelayMs))) {
                    throw new JobCancelledException(context.cancelReason());
                }
                checksum += (long) stage * rows;
            }
            return JobResult.success(PayloadHelper.toJson(Map.of(
                    "reportName", reportName,
                    "format", format,
                    "rowsProcessed", rows,
                    "stagesCompleted", stages,
                    "checksum", checksum
            )));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JobCancelledException(CancelReason.SHUTDOWN);
        }
    }
}
