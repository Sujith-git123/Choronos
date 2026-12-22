package io.chronos.execution;

import io.chronos.domain.model.CancelReason;
import io.chronos.domain.spi.JobContext;
import io.chronos.domain.spi.JobResult;
import io.chronos.execution.handler.BuiltInHandlers;
import io.chronos.execution.handler.DataProcessingJob;
import io.chronos.execution.handler.EmailSimulationJob;
import io.chronos.execution.handler.ImageProcessingJob;
import io.chronos.execution.handler.LongRunningJob;
import io.chronos.execution.handler.RandomFailureJob;
import io.chronos.execution.handler.ReportGenerationJob;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class JobExecutionEngineTest {

    private final JobHandlerRegistry registry = new JobHandlerRegistry(BuiltInHandlers.all());
    private final JobExecutionEngine engine = new JobExecutionEngine(registry);

    private JobContext context(String type, String payloadJson) {
        return new JobContext(
                UUID.randomUUID(),
                type,
                payloadJson,
                1L,
                1,
                "idem-" + UUID.randomUUID(),
                "worker-test",
                Instant.now().plusSeconds(30)
        );
    }

    @Test
    void executesAllBuiltInSuccessHandlers() {
        assertThat(engine.execute(context(EmailSimulationJob.TYPE,
                "{\"to\":\"dev@chronos.io\",\"simulateDelayMs\":0}")).result().outcome())
                .isEqualTo(JobResult.Outcome.SUCCESS);

        assertThat(engine.execute(context(ReportGenerationJob.TYPE,
                "{\"reportName\":\"q4\",\"rows\":200,\"simulateDelayMs\":0}")).result().outcome())
                .isEqualTo(JobResult.Outcome.SUCCESS);

        assertThat(engine.execute(context(DataProcessingJob.TYPE,
                "{\"records\":500}")).result().outcome())
                .isEqualTo(JobResult.Outcome.SUCCESS);

        assertThat(engine.execute(context(ImageProcessingJob.TYPE,
                "{\"width\":32,\"height\":32}")).result().outcome())
                .isEqualTo(JobResult.Outcome.SUCCESS);

        assertThat(engine.execute(context(LongRunningJob.TYPE,
                "{\"steps\":2,\"stepDurationMs\":1}")).result().outcome())
                .isEqualTo(JobResult.Outcome.SUCCESS);

        assertThat(engine.execute(context(RandomFailureJob.TYPE,
                "{\"failureProbability\":0.0}")).result().outcome())
                .isEqualTo(JobResult.Outcome.SUCCESS);
    }

    @Test
    void classifiesInvalidEmailAsNonRetryableFailure() {
        JobExecutionEngine.ExecutionOutcome outcome = engine.execute(
                context(EmailSimulationJob.TYPE, "{\"to\":\"invalid-address\"}")
        );
        assertThat(outcome.result().outcome()).isEqualTo(JobResult.Outcome.FAILURE);
        assertThat(outcome.result().retryable()).isFalse();
        assertThat(outcome.result().errorCode()).isEqualTo("INVALID_RECIPIENT");
    }

    @Test
    void classifiesTransientAndPermanentRandomFailures() {
        var transientFailure = engine.execute(context(RandomFailureJob.TYPE,
                "{\"failureProbability\":1.0,\"retryableProbability\":1.0,\"seed\":42}"));
        assertThat(transientFailure.result().outcome()).isEqualTo(JobResult.Outcome.FAILURE);
        assertThat(transientFailure.result().retryable()).isTrue();

        var permanentFailure = engine.execute(context(RandomFailureJob.TYPE,
                "{\"failureProbability\":1.0,\"retryableProbability\":0.0,\"seed\":42}"));
        assertThat(permanentFailure.result().outcome()).isEqualTo(JobResult.Outcome.FAILURE);
        assertThat(permanentFailure.result().retryable()).isFalse();
    }

    @Test
    void returnsNonRetryableFailureForUnknownJobType() {
        var outcome = engine.execute(context("DOES_NOT_EXIST", "{}"));
        assertThat(outcome.result().outcome()).isEqualTo(JobResult.Outcome.FAILURE);
        assertThat(outcome.result().retryable()).isFalse();
        assertThat(outcome.result().errorCode()).isEqualTo("UNSUPPORTED_JOB_TYPE");
    }

    @Test
    @Timeout(5)
    void longRunningJobStopsCooperativelyOnCancellation() throws Exception {
        JobContext ctx = context(LongRunningJob.TYPE, "{\"steps\":50,\"stepDurationMs\":5000}");
        CountDownLatch started = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<JobExecutionEngine.ExecutionOutcome> future = pool.submit(() -> {
                started.countDown();
                return engine.execute(ctx);
            });
            assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
            ctx.requestCancel(CancelReason.OPERATOR);
            JobExecutionEngine.ExecutionOutcome outcome = future.get(3, TimeUnit.SECONDS);
            assertThat(outcome.result().outcome()).isEqualTo(JobResult.Outcome.CANCELLED);
            assertThat(outcome.result().cancelReason()).isEqualTo(CancelReason.OPERATOR);
        } finally {
            pool.shutdownNow();
        }
    }
}
