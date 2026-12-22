package io.chronos.execution;

import io.chronos.domain.exception.JobCancelledException;
import io.chronos.domain.exception.NonRetryableJobException;
import io.chronos.domain.exception.RetryableJobException;
import io.chronos.domain.exception.UnsupportedJobTypeException;
import io.chronos.domain.model.CancelReason;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobHandler;
import io.chronos.domain.spi.JobResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Executes a single job invocation safely through the registered {@link JobHandler},
 * translating domain and unexpected exceptions into structured {@link JobResult} outcomes.
 */
public final class JobExecutionEngine {
    private static final Logger log = LoggerFactory.getLogger(JobExecutionEngine.class);

    private final JobHandlerRegistry registry;

    public JobExecutionEngine(JobHandlerRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    public ExecutionOutcome execute(JobContext context) {
        Objects.requireNonNull(context, "context must not be null");
        Instant startedAt = Instant.now();
        JobResult result;

        try {
            context.throwIfCancelled();
            JobHandler handler = registry.getRequired(context.jobType());
            result = handler.execute(context);
            if (result == null) {
                result = JobResult.failure("NULL_RESULT", null, "Job handler returned null result", false);
            } else if (context.isCancelled() && result.isSuccess()) {
                CancelReason reason = context.cancelReason() != null ? context.cancelReason() : CancelReason.SHUTDOWN;
                result = JobResult.cancelled(reason);
            }
        } catch (JobCancelledException e) {
            result = JobResult.cancelled(e.reason());
        } catch (NonRetryableJobException e) {
            result = JobResult.failure(e.errorCode(), e.getClass().getSimpleName(), e.getMessage(), false);
        } catch (UnsupportedJobTypeException e) {
            result = JobResult.failure(e.errorCode(), e.getClass().getSimpleName(), e.getMessage(), false);
        } catch (RetryableJobException e) {
            result = JobResult.failure(e.errorCode(), e.getClass().getSimpleName(), e.getMessage(), true);
        } catch (RuntimeException e) {
            log.warn("Unexpected runtime failure executing jobId={} type={} gen={}",
                    context.jobId(), context.jobType(), context.executionGeneration(), e);
            result = JobResult.failure("EXECUTION_ERROR", e.getClass().getSimpleName(), e.getMessage(), true);
        }

        Instant finishedAt = Instant.now();
        long durationMs = Math.max(0L, Duration.between(startedAt, finishedAt).toMillis());
        return new ExecutionOutcome(result, startedAt, finishedAt, durationMs);
    }

    public record ExecutionOutcome(
            JobResult result,
            Instant startedAt,
            Instant finishedAt,
            long durationMs
    ) {
    }
}
