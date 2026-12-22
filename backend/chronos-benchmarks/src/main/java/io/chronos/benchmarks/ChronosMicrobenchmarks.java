package io.chronos.benchmarks;

import io.chronos.concurrency.BoundedPriorityBlockingQueue;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.policy.AgingPolicy;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.results.format.ResultFormatType;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.Options;
import org.openjdk.jmh.runner.options.OptionsBuilder;

import java.time.Instant;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Steady-state JMH microbenchmarks for Chronos concurrency primitives.
 */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@State(Scope.Benchmark)
@Warmup(iterations = 2, time = 1)
@Measurement(iterations = 3, time = 1)
@Fork(1)
public class ChronosMicrobenchmarks {

    private final AgingPolicy agingPolicy = AgingPolicy.DEFAULT;
    private final Instant now = Instant.parse("2026-12-22T12:00:00Z");
    private final Instant earlier = now.minusSeconds(75);

    private final AtomicInteger atomicCounter = new AtomicInteger();
    private final LongAdder longAdder = new LongAdder();

    private final Map<Integer, Integer> syncMap = Collections.synchronizedMap(new HashMap<>());
    private final Map<Integer, Integer> concMap = new java.util.concurrent.ConcurrentHashMap<>();

    private final ArrayBlockingQueue<Integer> arrayQueue = new ArrayBlockingQueue<>(1024);
    private final BoundedPriorityBlockingQueue<Integer> priorityQueue =
            new BoundedPriorityBlockingQueue<>(1024, Comparator.naturalOrder());

    @Benchmark
    @Threads(1)
    public int agingScoreCalculation() {
        return agingPolicy.effectiveScore(JobPriority.LOW, earlier, now);
    }

    @Benchmark
    @Threads(4)
    public int atomicIntegerIncrement() {
        return atomicCounter.incrementAndGet();
    }

    @Benchmark
    @Threads(4)
    public void longAdderIncrement() {
        longAdder.increment();
    }

    @Benchmark
    @Threads(4)
    public Integer synchronizedMapPutGet() {
        int key = ThreadLocalRandom.current().nextInt(1024);
        syncMap.put(key, key);
        return syncMap.get(key);
    }

    @Benchmark
    @Threads(4)
    public Integer concurrentHashMapPutGet() {
        int key = ThreadLocalRandom.current().nextInt(1024);
        concMap.put(key, key);
        return concMap.get(key);
    }

    @Benchmark
    @Threads(4)
    public Integer arrayBlockingQueueOfferPoll() {
        int v = ThreadLocalRandom.current().nextInt(100);
        arrayQueue.offer(v);
        return arrayQueue.poll();
    }

    @Benchmark
    @Threads(4)
    public Integer boundedPriorityQueueOfferPoll() {
        int v = ThreadLocalRandom.current().nextInt(100);
        priorityQueue.offer(v);
        return priorityQueue.poll();
    }

    public static void main(String[] args) throws Exception {
        String outputPath = args.length > 0 ? args[0] : "benchmarks/results/jmh-results.csv";
        java.nio.file.Path parent = java.nio.file.Path.of(outputPath).getParent();
        if (parent != null) {
            java.nio.file.Files.createDirectories(parent);
        }
        Options opt = new OptionsBuilder()
                .include(ChronosMicrobenchmarks.class.getSimpleName())
                .resultFormat(ResultFormatType.CSV)
                .result(outputPath)
                .build();
        new Runner(opt).run();
    }
}
