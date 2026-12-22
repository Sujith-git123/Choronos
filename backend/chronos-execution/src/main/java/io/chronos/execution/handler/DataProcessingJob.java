package io.chronos.execution.handler;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobHandler;
import io.chronos.domain.spi.JobResult;

import java.util.Map;

/**
 * CPU-bound batch processing handler performing deterministic numeric aggregation.
 */
public final class DataProcessingJob implements JobHandler {
    public static final String TYPE = "DATA_PROCESSING";

    @Override
    public String jobType() {
        return TYPE;
    }

    @Override
    public JobResult execute(JobContext context) {
        JsonNode payload = PayloadHelper.parseObject(context.payloadJson());
        int records = (int) PayloadHelper.boundedLong(payload, "records", 10_000L, 1L, 5_000_000L);

        double sum = 0.0;
        double min = Double.MAX_VALUE;
        double max = Double.MIN_VALUE;
        int i = 0;
        for (; i < records; i++) {
            if ((i & 1023) == 0) {
                context.throwIfCancelled();
            }
            double value = Math.sin(i * 0.013) * 100.0 + (i % 97);
            sum += value;
            if (value < min) min = value;
            if (value > max) max = value;
        }

        return JobResult.success(PayloadHelper.toJson(Map.of(
                "recordsProcessed", i,
                "sum", Math.round(sum * 100.0) / 100.0,
                "mean", Math.round((sum / i) * 100.0) / 100.0,
                "min", Math.round(min * 100.0) / 100.0,
                "max", Math.round(max * 100.0) / 100.0
        )));
    }
}
