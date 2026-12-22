package io.chronos.domain.spi;

import io.chronos.domain.exception.JobCancelledException;
import io.chronos.domain.model.CancelReason;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JobContextTest {

    private JobContext newContext() {
        return new JobContext(
                UUID.randomUUID(),
                "LONG_RUNNING",
                "{}",
                3L,
                1,
                "idem-123",
                "worker-1",
                Instant.now().plusSeconds(30)
        );
    }

    @Test
    void cancellationIsIdempotentAndWakesAwaiterImmediately() throws Exception {
        JobContext ctx = newContext();
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch woken = new CountDownLatch(1);
        AtomicBoolean cancelledFlag = new AtomicBoolean(false);

        Thread t = new Thread(() -> {
            started.countDown();
            try {
                cancelledFlag.set(ctx.awaitCancellation(Duration.ofSeconds(10)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                woken.countDown();
            }
        });
        t.start();

        assertThat(started.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(ctx.requestCancel(CancelReason.OPERATOR)).isTrue();
        assertThat(ctx.requestCancel(CancelReason.TIMEOUT)).isFalse();
        assertThat(woken.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(cancelledFlag.get()).isTrue();
        assertThat(ctx.cancelReason()).isEqualTo(CancelReason.OPERATOR);
        assertThatThrownBy(ctx::throwIfCancelled).isInstanceOf(JobCancelledException.class);
        assertThat(ctx.fencedIdempotencyKey()).isEqualTo("idem-123:3");
    }
}
