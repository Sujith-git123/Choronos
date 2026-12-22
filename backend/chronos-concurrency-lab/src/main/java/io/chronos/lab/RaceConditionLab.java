package io.chronos.lab;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Shared counter race-condition experiment comparing four synchronization strategies.
 */
public final class RaceConditionLab {

    private RaceConditionLab() {
    }

    public interface Counter {
        String name();
        void increment();
        int value();
    }

    public static final class UnsafeCounter implements Counter {
        private int count;
        @Override public String name() { return "Unsafe (count++)"; }
        @Override public void increment() { count++; }
        @Override public int value() { return count; }
    }

    public static final class SynchronizedCounter implements Counter {
        private int count;
        @Override public String name() { return "synchronized"; }
        @Override public synchronized void increment() { count++; }
        @Override public synchronized int value() { return count; }
    }

    public static final class AtomicCounter implements Counter {
        private final AtomicInteger count = new AtomicInteger();
        @Override public String name() { return "AtomicInteger"; }
        @Override public void increment() { count.incrementAndGet(); }
        @Override public int value() { return count.get(); }
    }

    public static final class LockCounter implements Counter {
        private final ReentrantLock lock = new ReentrantLock();
        private int count;
        @Override public String name() { return "ReentrantLock"; }
        @Override public void increment() {
            lock.lock();
            try {
                count++;
            } finally {
                lock.unlock();
            }
        }
        @Override public int value() {
            lock.lock();
            try {
                return count;
            } finally {
                lock.unlock();
            }
        }
    }

    public record ExperimentResult(
            String strategy,
            long expected,
            long actual,
            long lostUpdates,
            long elapsedMillis,
            double opsPerSec
    ) {
    }

    public static ExperimentResult runCounter(Counter counter, int threadCount, int incrementsPerThread)
            throws InterruptedException {
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threadCount);

        List<Thread> threads = new ArrayList<>(threadCount);
        for (int t = 0; t < threadCount; t++) {
            Thread worker = new Thread(() -> {
                ready.countDown();
                try {
                    start.await();
                    for (int i = 0; i < incrementsPerThread; i++) {
                        counter.increment();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }, "race-lab-" + t);
            threads.add(worker);
            worker.start();
        }

        ready.await(5, TimeUnit.SECONDS);
        long startNanos = System.nanoTime();
        start.countDown();
        done.await(30, TimeUnit.SECONDS);
        long elapsedNanos = Math.max(1L, System.nanoTime() - startNanos);

        long expected = (long) threadCount * incrementsPerThread;
        long actual = counter.value();
        double opsPerSec = expected / (elapsedNanos / 1_000_000_000.0);
        return new ExperimentResult(counter.name(), expected, actual, expected - actual, elapsedNanos / 1_000_000L, opsPerSec);
    }

    public static List<ExperimentResult> runAll(int threadCount, int incrementsPerThread) throws InterruptedException {
        return List.of(
                runCounter(new UnsafeCounter(), threadCount, incrementsPerThread),
                runCounter(new SynchronizedCounter(), threadCount, incrementsPerThread),
                runCounter(new AtomicCounter(), threadCount, incrementsPerThread),
                runCounter(new LockCounter(), threadCount, incrementsPerThread)
        );
    }
}
