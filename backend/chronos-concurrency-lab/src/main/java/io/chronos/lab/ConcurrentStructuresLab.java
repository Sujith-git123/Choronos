package io.chronos.lab;

import io.chronos.concurrency.BoundedPriorityBlockingQueue;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * Side-by-side empirical comparison of concurrent Java data structures.
 * All timings are measured live on the host hardware — never hardcoded.
 */
public final class ConcurrentStructuresLab {

    private ConcurrentStructuresLab() {
    }

    public record BenchmarkResult(String structure, long totalOperations, long elapsedMillis, double opsPerSec) {
    }

    public static List<BenchmarkResult> compareMaps(int threads, int opsPerThread) throws InterruptedException {
        Map<Integer, Integer> syncMap = Collections.synchronizedMap(new HashMap<>());
        Map<Integer, Integer> concMap = new ConcurrentHashMap<>();
        return List.of(
                runMapBench("synchronizedMap(HashMap)", syncMap, threads, opsPerThread),
                runMapBench("ConcurrentHashMap", concMap, threads, opsPerThread)
        );
    }

    public static List<BenchmarkResult> compareQueues(int capacity, int producers, int itemsPerProducer)
            throws InterruptedException {
        BlockingQueue<Integer> arrayQueue = new ArrayBlockingQueue<>(capacity);
        BlockingQueue<Integer> priorityQueue = new BoundedPriorityBlockingQueue<>(capacity, Comparator.naturalOrder());
        return List.of(
                runQueueBench("ArrayBlockingQueue", arrayQueue, producers, itemsPerProducer),
                runQueueBench("BoundedPriorityBlockingQueue", priorityQueue, producers, itemsPerProducer)
        );
    }

    public static List<BenchmarkResult> compareCounters(int threads, int opsPerThread) throws InterruptedException {
        AtomicInteger atomicInt = new AtomicInteger();
        LongAdder longAdder = new LongAdder();
        return List.of(
                runAction("AtomicInteger.incrementAndGet", threads, opsPerThread, atomicInt::incrementAndGet),
                runAction("LongAdder.increment", threads, opsPerThread, longAdder::increment)
        );
    }

    private static BenchmarkResult runMapBench(String name, Map<Integer, Integer> map, int threads, int opsPerThread)
            throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);

        for (int t = 0; t < threads; t++) {
            int offset = t * opsPerThread;
            new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    for (int i = 0; i < opsPerThread; i++) {
                        int key = offset + i;
                        map.put(key, key);
                        map.get(key);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        ready.await(5, TimeUnit.SECONDS);
        long startNanos = System.nanoTime();
        start.countDown();
        done.await(30, TimeUnit.SECONDS);
        long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
        long totalOps = (long) threads * opsPerThread * 2L;
        return new BenchmarkResult(name, totalOps, elapsedNanos / 1_000_000L, totalOps / (elapsedNanos / 1_000_000_000.0));
    }

    private static BenchmarkResult runQueueBench(String name, BlockingQueue<Integer> queue, int workers, int itemsPerWorker)
            throws InterruptedException {
        int totalItems = workers * itemsPerWorker;
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(workers * 2);

        for (int p = 0; p < workers; p++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < itemsPerWorker; i++) {
                        queue.put(i);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        for (int c = 0; c < workers; c++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < itemsPerWorker; i++) {
                        queue.take();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        long startNanos = System.nanoTime();
        start.countDown();
        done.await(30, TimeUnit.SECONDS);
        long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
        long totalOps = totalItems * 2L;
        return new BenchmarkResult(name, totalOps, elapsedNanos / 1_000_000L, totalOps / (elapsedNanos / 1_000_000_000.0));
    }

    private static BenchmarkResult runAction(String name, int threads, int opsPerThread, Runnable action)
            throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    for (int i = 0; i < opsPerThread; i++) {
                        action.run();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }
        ready.await(5, TimeUnit.SECONDS);
        long startNanos = System.nanoTime();
        start.countDown();
        done.await(30, TimeUnit.SECONDS);
        long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);
        long totalOps = (long) threads * opsPerThread;
        return new BenchmarkResult(name, totalOps, elapsedNanos / 1_000_000L, totalOps / (elapsedNanos / 1_000_000_000.0));
    }
}
