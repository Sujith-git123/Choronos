package io.chronos.concurrency;

import java.util.AbstractQueue;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Strictly bounded, thread-safe priority {@link BlockingQueue}.
 *
 * <p><b>Why this exists:</b> {@link java.util.concurrent.PriorityBlockingQueue} is unbounded and
 * can exhaust JVM heap under sustained load. This implementation enforces a hard {@code capacity}
 * using a {@link ReentrantLock} with separate {@code notEmpty} and {@code notFull} conditions,
 * providing both priority ordering and true producer backpressure.
 *
 * <p><b>Locking invariant:</b> Every mutation and read of {@code heap} occurs while holding {@code lock}.
 * Conditions are signaled immediately after modifying heap occupancy.
 */
public final class BoundedPriorityBlockingQueue<E> extends AbstractQueue<E> implements BlockingQueue<E> {
    private final int capacity;
    private final PriorityQueue<E> heap;
    private final ReentrantLock lock;
    private final Condition notEmpty;
    private final Condition notFull;

    public BoundedPriorityBlockingQueue(int capacity, Comparator<? super E> comparator) {
        this(capacity, comparator, false);
    }

    public BoundedPriorityBlockingQueue(int capacity, Comparator<? super E> comparator, boolean fair) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be > 0");
        }
        Objects.requireNonNull(comparator, "comparator must not be null");
        this.capacity = capacity;
        this.heap = new PriorityQueue<>(Math.min(capacity, 64), comparator);
        this.lock = new ReentrantLock(fair);
        this.notEmpty = lock.newCondition();
        this.notFull = lock.newCondition();
    }

    public int capacity() {
        return capacity;
    }

    @Override
    public boolean offer(E e) {
        Objects.requireNonNull(e, "null elements are not permitted");
        lock.lock();
        try {
            if (heap.size() >= capacity) {
                return false;
            }
            heap.offer(e);
            notEmpty.signal();
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void put(E e) throws InterruptedException {
        Objects.requireNonNull(e, "null elements are not permitted");
        lock.lockInterruptibly();
        try {
            while (heap.size() >= capacity) {
                notFull.await();
            }
            heap.offer(e);
            notEmpty.signal();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean offer(E e, long timeout, TimeUnit unit) throws InterruptedException {
        Objects.requireNonNull(e, "null elements are not permitted");
        long nanos = unit.toNanos(timeout);
        lock.lockInterruptibly();
        try {
            while (heap.size() >= capacity) {
                if (nanos <= 0L) {
                    return false;
                }
                nanos = notFull.awaitNanos(nanos);
            }
            heap.offer(e);
            notEmpty.signal();
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public E poll() {
        lock.lock();
        try {
            E item = heap.poll();
            if (item != null) {
                notFull.signal();
            }
            return item;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public E take() throws InterruptedException {
        lock.lockInterruptibly();
        try {
            while (heap.isEmpty()) {
                notEmpty.await();
            }
            E item = heap.poll();
            notFull.signal();
            return item;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public E poll(long timeout, TimeUnit unit) throws InterruptedException {
        long nanos = unit.toNanos(timeout);
        lock.lockInterruptibly();
        try {
            while (heap.isEmpty()) {
                if (nanos <= 0L) {
                    return null;
                }
                nanos = notEmpty.awaitNanos(nanos);
            }
            E item = heap.poll();
            notFull.signal();
            return item;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public E peek() {
        lock.lock();
        try {
            return heap.peek();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int size() {
        lock.lock();
        try {
            return heap.size();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int remainingCapacity() {
        lock.lock();
        try {
            return capacity - heap.size();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean remove(Object o) {
        if (o == null) {
            return false;
        }
        lock.lock();
        try {
            boolean removed = heap.remove(o);
            if (removed) {
                notFull.signal();
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public boolean contains(Object o) {
        if (o == null) {
            return false;
        }
        lock.lock();
        try {
            return heap.contains(o);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void clear() {
        lock.lock();
        try {
            heap.clear();
            notFull.signalAll();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public int drainTo(Collection<? super E> c) {
        return drainTo(c, Integer.MAX_VALUE);
    }

    @Override
    public int drainTo(Collection<? super E> c, int maxElements) {
        Objects.requireNonNull(c, "target collection must not be null");
        if (c == this) {
            throw new IllegalArgumentException("Cannot drain queue into itself");
        }
        if (maxElements <= 0) {
            return 0;
        }
        lock.lock();
        try {
            int drained = 0;
            while (drained < maxElements) {
                E item = heap.poll();
                if (item == null) {
                    break;
                }
                c.add(item);
                drained++;
            }
            if (drained > 0) {
                if (drained == 1) {
                    notFull.signal();
                } else {
                    notFull.signalAll();
                }
            }
            return drained;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Returns a weakly consistent snapshot iterator over heap elements in priority order.
     */
    @Override
    public Iterator<E> iterator() {
        ArrayList<E> snapshot;
        lock.lock();
        try {
            snapshot = new ArrayList<>(heap);
            snapshot.sort(heap.comparator());
        } finally {
            lock.unlock();
        }
        Iterator<E> it = snapshot.iterator();
        return new Iterator<>() {
            private E last;

            @Override
            public boolean hasNext() {
                return it.hasNext();
            }

            @Override
            public E next() {
                if (!it.hasNext()) {
                    throw new NoSuchElementException();
                }
                last = it.next();
                return last;
            }

            @Override
            public void remove() {
                if (last == null) {
                    throw new IllegalStateException();
                }
                BoundedPriorityBlockingQueue.this.remove(last);
                last = null;
            }
        };
    }
}
