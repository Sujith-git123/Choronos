package io.chronos.execution.handler;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.exception.NonRetryableJobException;
import io.chronos.domain.exception.RetryableJobException;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobHandler;
import io.chronos.domain.spi.JobResult;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Fault-simulation handler that fails probabilistically (or deterministically when {@code seed} is provided).
 */
public final class RandomFailureJob implements JobHandler {
    public static final String TYPE = "RANDOM_FAILURE";

    @Override
    public String jobType() {
        return TYPE;
    }

    @Override
    public JobResult execute(JobContext context) {
        JsonNode payload = PayloadHelper.parseObject(context.payloadJson());
        double failureProbability = Math.clamp(payload.path("failureProbability").asDouble(0.5), 0.0, 1.0);
        double retryableProbability = Math.clamp(payload.path("retryableProbability").asDouble(0.8), 0.0, 1.0);

        Random random = payload.has("seed") && payload.get("seed").canConvertToLong()
                ? new Random(payload.get("seed").asLong() + context.attemptNumber())
                : ThreadLocalRandom.current();

        double failRoll = random.nextDouble();
        if (failRoll < failureProbability) {
            boolean retryable = random.nextDouble() < retryableProbability;
            if (retryable) {
                throw new RetryableJobException(
                        "SIMULATED_TRANSIENT_FAILURE",
                        "Simulated transient failure on attempt " + context.attemptNumber()
                );
            }
            throw new NonRetryableJobException(
                    "SIMULATED_PERMANENT_FAILURE",
                    "Simulated permanent failure on attempt " + context.attemptNumber()
            );
        }

        return JobResult.success(PayloadHelper.toJson(Map.of(
                "succeededOnAttempt", context.attemptNumber(),
                "failureProbability", failureProbability
        )));
    }
}
