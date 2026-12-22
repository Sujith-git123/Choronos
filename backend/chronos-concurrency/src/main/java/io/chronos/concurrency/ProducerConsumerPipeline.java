package io.chronos.concurrency;

import io.chronos.domain.model.Job;
import io.chronos.domain.policy.AgingPolicy;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Explicit bounded producer-consumer execution pipeline.
 *
 * <p>Demonstrates multiple producers enqueuing {@link Job}s into a {@link BoundedPriorityBlockingQueue}
 * with aging-based ordering, multiple consumer threads draining and processing jobs concurrently,
 * queue synchronization, blocking behavior, and clean shutdown via poison-pill-free interrupt signaling.
 */
public final class ProducerConsumerPipeline implements AutoCloseable {
    private final BoundedPriorityBlockingQueue<Job> buffer;
    private final List<Thread> consumers;
    private final Consumer<Job> processor;
    private final ChronosWorkerMetrics metrics;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final CountDownLatch shutdownComplete;

    public ProducerConsumerPipeline(
            int queueCapacity,
            int consumerCount,
            AgingPolicy agingPolicy,
            Clock clock,
            ChronosWorkerMetrics metrics,
            Consumer<Job> processor
    ) {
        if (consumerCount < 1) {
            throw new IllegalArgumentException("consumerCount must be >= 1");
        }
        Objects.requireNonNull(agingPolicy, "agingPolicy must not be null");
        Objects.requireNonNull(clock, "clock must not be null");
        this.metrics = Objects.requireNonNull(metrics, "metrics must not be null");
        this.processor = Objects.requireNonNull(processor, "processor must not be null");

        Comparator<Job> comparator = (a, b) -> {
            int s1 = agingPolicy.effectiveScore(a.priority(), a.availableAt(), clock.instant());
            int s2 = agingPolicy.effectiveScore(b.priority(), b.availableAt(), clock.instant());
            int cmp = Integer.compare(s2, s1);
            if (cmp != 0) return cmp;
            cmp = a.availableAt().compareTo(b.availableAt());
            if (cmp != 0) return cmp;
            return a.createdAt().compareTo(b.createdAt());
        };

        this.buffer = new BoundedPriorityBlockingQueue<>(queueCapacity, comparator);
        this.consumers = new ArrayList<>(consumerCount);
        this.shutdownComplete = new CountDownLatch(consumerCount);
    }

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        NamedWorkerThreadFactory factory = new NamedWorkerThreadFactory("chronos-consumer", false);
        for (int i = 0; i < shutdownComplete.getCount(); i++) {
            Thread consumer = factory.newThread(this::consumeLoop);
            consumers.add(consumer);
            consumer.start();
        }
    }

    public boolean tryProduce(Job job) {
        Objects.requireNonNull(job, "job must not be null");
        boolean accepted = buffer.offer(job);
        if (accepted) {
            metrics.recordSubmitted();
        } else {
            metrics.recordRejected();
        }
        return accepted;
    }

    public void produceBlocking(Job job) throws InterruptedException {
        Objects.requireNonNull(job, "job must not be null");
        buffer.put(job);
        metrics.recordSubmitted();
    }

    public boolean produceWithTimeout(Job job, long timeout, TimeUnit unit) throws InterruptedException {
        Objects.requireNonNull(job, "job must not be null");
        boolean accepted = buffer.offer(job, timeout, unit);
        if (accepted) {
            metrics.recordSubmitted();
        } else {
            metrics.recordRejected();
        }
        return accepted;
    }

    public int queueSize() {
        return buffer.size();
    }

    public int remainingCapacity() {
        return buffer.remainingCapacity();
    }

    private void consumeLoop() {
        try {
            while (running.get() || !buffer.isEmpty()) {
                Job job;
                try {
                    job = buffer.poll(50, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    if (!running.get() && buffer.isEmpty()) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    continue;
                }
                if (job == null) {
                    continue;
                }
                metrics.recordExecutionStarted();
                try {
                    processor.accept(job);
                    metrics.recordCompleted(job.jobType());
                } catch (RuntimeException e) {
                    metrics.recordFailed(job.jobType());
                } finally {
                    metrics.recordExecutionFinished();
                }
            }
        } finally {
            shutdownComplete.countDown();
        }
    }

    public boolean awaitDrainAndStop(long timeout, TimeUnit unit) throws InterruptedException {
        running.set(false);
        return shutdownComplete.await(timeout, unit);
    }

    @Override
    public void close() {
        running.set(false);
        for (Thread t : consumers) {
            t.interrupt();
        }
        try {
            shutdownComplete.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
