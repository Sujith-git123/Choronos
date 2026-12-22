package io.chronos.concurrency;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class BoundedPriorityBlockingQueueTest {

    @Test
    void enforcesHardCapacityAndPriorityOrder() {
        BoundedPriorityBlockingQueue<Integer> queue = new BoundedPriorityBlockingQueue<>(3, Comparator.reverseOrder());

        assertThat(queue.offer(10)).isTrue();
        assertThat(queue.offer(50)).isTrue();
        assertThat(queue.offer(30)).isTrue();
        assertThat(queue.offer(99)).isFalse(); // strictly bounded
        assertThat(queue.remainingCapacity()).isZero();

        assertThat(queue.poll()).isEqualTo(50);
        assertThat(queue.poll()).isEqualTo(30);
        assertThat(queue.poll()).isEqualTo(10);
        assertThat(queue.poll()).isNull();
        assertThat(queue.remainingCapacity()).isEqualTo(3);
    }

    @Test
    @Timeout(5)
    void putBlocksWhenFullAndUnblocksOnTake() throws Exception {
        BoundedPriorityBlockingQueue<Integer> queue = new BoundedPriorityBlockingQueue<>(1, Comparator.naturalOrder());
        queue.put(1);

        CountDownLatch producerEntered = new CountDownLatch(1);
        CountDownLatch producerFinished = new CountDownLatch(1);
        AtomicBoolean blockedProperly = new AtomicBoolean(false);

        Thread producer = new Thread(() -> {
            producerEntered.countDown();
            try {
                queue.put(2);
                blockedProperly.set(true);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                producerFinished.countDown();
            }
        });
        producer.start();

        assertThat(producerEntered.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(queue.offer(99, 50, TimeUnit.MILLISECONDS)).isFalse();

        assertThat(queue.take()).isEqualTo(1);
        assertThat(producerFinished.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(blockedProperly.get()).isTrue();
        assertThat(queue.take()).isEqualTo(2);
    }

    @Test
    @Timeout(10)
    void multiProducerMultiConsumerPreservesAllItemsWithoutLossOrDuplication() throws Exception {
        int producers = 4;
        int consumers = 4;
        int perProducer = 500;
        int total = producers * perProducer;

        BoundedPriorityBlockingQueue<Integer> queue = new BoundedPriorityBlockingQueue<>(32, Comparator.naturalOrder());
        Set<Integer> consumed = ConcurrentHashMap.newKeySet();
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(producers + consumers);

        for (int p = 0; p < producers; p++) {
            int base = p * perProducer;
            new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perProducer; i++) {
                        queue.put(base + i);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        for (int c = 0; c < consumers; c++) {
            new Thread(() -> {
                try {
                    start.await();
                    for (int i = 0; i < perProducer; i++) {
                        consumed.add(queue.take());
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }).start();
        }

        start.countDown();
        assertThat(done.await(8, TimeUnit.SECONDS)).isTrue();
        assertThat(consumed).hasSize(total);
        assertThat(queue).isEmpty();
    }

    @Test
    void drainToReturnsElementsInOrderAndRestoresCapacity() {
        BoundedPriorityBlockingQueue<Integer> queue = new BoundedPriorityBlockingQueue<>(4, Comparator.naturalOrder());
        queue.offer(4);
        queue.offer(1);
        queue.offer(3);
        queue.offer(2);

        List<Integer> drained = new ArrayList<>();
        assertThat(queue.drainTo(drained, 2)).isEqualTo(2);
        assertThat(drained).containsExactly(1, 2);
        assertThat(queue.remainingCapacity()).isEqualTo(2);
    }
}
