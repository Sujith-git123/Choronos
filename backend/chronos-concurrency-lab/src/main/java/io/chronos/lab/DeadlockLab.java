package io.chronos.lab;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Isolated deadlock demonstration and prevention laboratory.
 *
 * <p>Uses {@link ReentrantLock#lockInterruptibly()} so the demo reliably produces a real
 * ownable-synchronizer deadlock detectable by {@link ThreadMXBean#findDeadlockedThreads()} and
 * {@code jstack}, while still allowing tests to break and clean up the deadlocked daemon threads.
 *
 * <p><b>Coffman Conditions in {@link #triggerAndDetectDeadlock(Duration)}:</b>
 * <ol>
 *     <li>Mutual exclusion — each {@link ReentrantLock} is held exclusively by one thread.</li>
 *     <li>Hold and wait — Thread 1 holds {@code lockA} while waiting for {@code lockB}, and vice versa.</li>
 *     <li>No preemption — locks are never forcibly revoked without cooperative interruption.</li>
 *     <li>Circular wait — {@code T1 -> lockB -> T2 -> lockA -> T1}.</li>
 * </ol>
 */
public final class DeadlockLab {

    private DeadlockLab() {
    }

    public record DeadlockReport(boolean detected, long[] deadlockedThreadIds, String threadDump) {
    }

    /**
     * Deterministically induces a two-thread AB/BA deadlock using a {@link CyclicBarrier},
     * detects it via {@link ThreadMXBean}, captures a diagnostic dump, and cleans up both threads.
     */
    public static DeadlockReport triggerAndDetectDeadlock(Duration detectTimeout) throws InterruptedException {
        ReentrantLock lockA = new ReentrantLock();
        ReentrantLock lockB = new ReentrantLock();
        CyclicBarrier bothHoldingFirstLock = new CyclicBarrier(2);
        CountDownLatch finished = new CountDownLatch(2);

        Thread t1 = new Thread(() -> acquireOppositeOrder("lab-deadlock-1", lockA, lockB, bothHoldingFirstLock, finished),
                "chronos-lab-deadlock-1");
        Thread t2 = new Thread(() -> acquireOppositeOrder("lab-deadlock-2", lockB, lockA, bothHoldingFirstLock, finished),
                "chronos-lab-deadlock-2");
        t1.setDaemon(true);
        t2.setDaemon(true);
        t1.start();
        t2.start();

        ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
        long deadlineNanos = System.nanoTime() + detectTimeout.toNanos();
        long[] deadlockedIds = null;

        while (System.nanoTime() < deadlineNanos) {
            long[] candidate = mxBean.findDeadlockedThreads();
            if (candidate != null && containsBoth(candidate, t1.threadId(), t2.threadId())) {
                deadlockedIds = candidate;
                break;
            }
            Thread.onSpinWait();
        }

        String dump = deadlockedIds == null ? "No deadlock detected" : formatDump(mxBean, deadlockedIds);

        // Cleanly break the deadlock using lockInterruptibly so no daemon threads remain leaked
        t1.interrupt();
        t2.interrupt();
        finished.await(2, TimeUnit.SECONDS);

        return new DeadlockReport(deadlockedIds != null, deadlockedIds == null ? new long[0] : deadlockedIds, dump);
    }

    private static void acquireOppositeOrder(
            String label,
            ReentrantLock first,
            ReentrantLock second,
            CyclicBarrier barrier,
            CountDownLatch finished
    ) {
        try {
            first.lockInterruptibly();
            try {
                barrier.await(2, TimeUnit.SECONDS);
                second.lockInterruptibly();
                try {
                    // unreachable while deadlocked
                } finally {
                    second.unlock();
                }
            } finally {
                first.unlock();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | java.util.concurrent.TimeoutException ignored) {
            // cleanup path
        } finally {
            finished.countDown();
        }
    }

    /**
     * Prevention Strategy 1: Global consistent lock ordering breaks <b>Circular Wait</b>.
     */
    public static int runWithConsistentLockOrdering(int iterations) throws InterruptedException {
        RankedLock lockA = new RankedLock(1, new ReentrantLock());
        RankedLock lockB = new RankedLock(2, new ReentrantLock());
        CyclicBarrier startGate = new CyclicBarrier(2);
        AtomicInteger completed = new AtomicInteger();

        Thread t1 = new Thread(() -> runOrderedTask(lockA, lockB, iterations, startGate, completed), "chronos-lab-ordered-1");
        Thread t2 = new Thread(() -> runOrderedTask(lockB, lockA, iterations, startGate, completed), "chronos-lab-ordered-2");
        t1.start();
        t2.start();
        t1.join(5_000);
        t2.join(5_000);
        return completed.get();
    }

    private static void runOrderedTask(
            RankedLock r1,
            RankedLock r2,
            int iterations,
            CyclicBarrier startGate,
            AtomicInteger completed
    ) {
        RankedLock first = r1.rank() < r2.rank() ? r1 : r2;
        RankedLock second = r1.rank() < r2.rank() ? r2 : r1;
        try {
            startGate.await(2, TimeUnit.SECONDS);
            for (int i = 0; i < iterations; i++) {
                first.lock().lock();
                try {
                    second.lock().lock();
                    try {
                        completed.incrementAndGet();
                    } finally {
                        second.lock().unlock();
                    }
                } finally {
                    first.lock().unlock();
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException("Barrier failed", e);
        }
    }

    /**
     * Prevention Strategy 2: {@link ReentrantLock#tryLock(long, TimeUnit)} breaks <b>Hold and Wait</b>.
     */
    public static int runWithTryLockBackoff(int iterations) throws InterruptedException {
        ReentrantLock lockA = new ReentrantLock();
        ReentrantLock lockB = new ReentrantLock();
        CyclicBarrier startGate = new CyclicBarrier(2);
        AtomicInteger completed = new AtomicInteger();

        Thread t1 = new Thread(() -> runTryLockTask(lockA, lockB, iterations, startGate, completed), "chronos-lab-trylock-1");
        Thread t2 = new Thread(() -> runTryLockTask(lockB, lockA, iterations, startGate, completed), "chronos-lab-trylock-2");
        t1.start();
        t2.start();
        t1.join(5_000);
        t2.join(5_000);
        return completed.get();
    }

    private static void runTryLockTask(
            ReentrantLock first,
            ReentrantLock second,
            int iterations,
            CyclicBarrier startGate,
            AtomicInteger completed
    ) {
        try {
            startGate.await(2, TimeUnit.SECONDS);
            int done = 0;
            while (done < iterations && !Thread.currentThread().isInterrupted()) {
                if (first.tryLock(5, TimeUnit.MILLISECONDS)) {
                    try {
                        if (second.tryLock(5, TimeUnit.MILLISECONDS)) {
                            try {
                                completed.incrementAndGet();
                                done++;
                            } finally {
                                second.unlock();
                            }
                        }
                    } finally {
                        first.unlock();
                    }
                }
                Thread.onSpinWait();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | java.util.concurrent.TimeoutException e) {
            throw new IllegalStateException("Barrier failed", e);
        }
    }

    private static boolean containsBoth(long[] ids, long id1, long id2) {
        boolean has1 = false;
        boolean has2 = false;
        for (long id : ids) {
            if (id == id1) has1 = true;
            if (id == id2) has2 = true;
        }
        return has1 && has2;
    }

    private static String formatDump(ThreadMXBean mxBean, long[] ids) {
        ThreadInfo[] infos = mxBean.getThreadInfo(ids, true, true);
        StringBuilder sb = new StringBuilder();
        sb.append("Deadlocked threads detected: ").append(Arrays.toString(ids)).append('\n');
        for (ThreadInfo info : infos) {
            if (info != null) {
                sb.append(info).append('\n');
            }
        }
        return sb.toString();
    }

    private record RankedLock(int rank, ReentrantLock lock) {
    }
}
