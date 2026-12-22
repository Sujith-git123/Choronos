package io.chronos.execution;

import io.chronos.domain.exception.UnsupportedJobTypeException;
import io.chronos.domain.spi.JobHandler;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Thread-safe registry mapping {@code jobType} names to {@link JobHandler} implementations.
 *
 * <p>Uses a {@link ReentrantReadWriteLock} because handler lookups occur on every job execution
 * (read-heavy), while registrations occur rarely during bootstrap or controlled reload.
 */
public final class JobHandlerRegistry {
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private final Map<String, JobHandler> handlers = new HashMap<>();

    public JobHandlerRegistry(Collection<JobHandler> initialHandlers) {
        if (initialHandlers != null) {
            for (JobHandler handler : initialHandlers) {
                register(handler);
            }
        }
    }

    public void register(JobHandler handler) {
        Objects.requireNonNull(handler, "handler must not be null");
        String type = Objects.requireNonNull(handler.jobType(), "jobType must not be null");
        if (type.isBlank()) {
            throw new IllegalArgumentException("jobType must not be blank");
        }
        lock.writeLock().lock();
        try {
            handlers.put(type, handler);
        } finally {
            lock.writeLock().unlock();
        }
    }

    public JobHandler getRequired(String jobType) {
        lock.readLock().lock();
        try {
            JobHandler handler = handlers.get(jobType);
            if (handler == null) {
                throw new UnsupportedJobTypeException(jobType);
            }
            return handler;
        } finally {
            lock.readLock().unlock();
        }
    }

    public boolean supports(String jobType) {
        lock.readLock().lock();
        try {
            return handlers.containsKey(jobType);
        } finally {
            lock.readLock().unlock();
        }
    }

    public Set<String> registeredJobTypes() {
        lock.readLock().lock();
        try {
            return Set.copyOf(handlers.keySet());
        } finally {
            lock.readLock().unlock();
        }
    }
}
