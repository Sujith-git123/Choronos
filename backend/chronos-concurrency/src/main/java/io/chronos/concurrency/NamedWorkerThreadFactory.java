package io.chronos.concurrency;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Assigns deterministic diagnostic names ({@code chronos-worker-<workerId>-<n>}) and logs uncaught errors.
 */
public final class NamedWorkerThreadFactory implements ThreadFactory {
    private static final Logger log = LoggerFactory.getLogger(NamedWorkerThreadFactory.class);

    private final String prefix;
    private final boolean daemon;
    private final AtomicInteger counter = new AtomicInteger(1);

    public NamedWorkerThreadFactory(String prefix, boolean daemon) {
        this.prefix = Objects.requireNonNull(prefix, "prefix must not be null");
        this.daemon = daemon;
    }

    @Override
    public Thread newThread(Runnable runnable) {
        Thread thread = new Thread(runnable, prefix + "-" + counter.getAndIncrement());
        thread.setDaemon(daemon);
        thread.setUncaughtExceptionHandler((t, ex) ->
                log.error("Uncaught exception on worker thread {}", t.getName(), ex));
        return thread;
    }
}
