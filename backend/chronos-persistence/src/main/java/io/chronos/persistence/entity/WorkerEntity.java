package io.chronos.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

@Entity
@Table(name = "workers")
public class WorkerEntity {

    @Id
    @Column(name = "id", length = 128)
    private String id;

    @Column(name = "hostname", nullable = false)
    private String hostname;

    @Column(name = "pid", nullable = false)
    private int pid;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "pool_core_size", nullable = false)
    private int poolCoreSize;

    @Column(name = "pool_max_size", nullable = false)
    private int poolMaxSize;

    @Column(name = "queue_capacity", nullable = false)
    private int queueCapacity;

    @Column(name = "active_threads", nullable = false)
    private int activeThreads;

    @Column(name = "queued_tasks", nullable = false)
    private int queuedTasks;

    @Column(name = "completed_tasks", nullable = false)
    private long completedTasks;

    @Column(name = "failed_tasks", nullable = false)
    private long failedTasks;

    @Column(name = "last_heartbeat_at", nullable = false)
    private Instant lastHeartbeatAt;

    @Column(name = "registered_at", nullable = false)
    private Instant registeredAt;

    @Column(name = "draining_at")
    private Instant drainingAt;

    @Column(name = "stopped_at")
    private Instant stoppedAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "metadata", nullable = false)
    private String metadata;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getHostname() { return hostname; }
    public void setHostname(String hostname) { this.hostname = hostname; }
    public int getPid() { return pid; }
    public void setPid(int pid) { this.pid = pid; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getPoolCoreSize() { return poolCoreSize; }
    public void setPoolCoreSize(int poolCoreSize) { this.poolCoreSize = poolCoreSize; }
    public int getPoolMaxSize() { return poolMaxSize; }
    public void setPoolMaxSize(int poolMaxSize) { this.poolMaxSize = poolMaxSize; }
    public int getQueueCapacity() { return queueCapacity; }
    public void setQueueCapacity(int queueCapacity) { this.queueCapacity = queueCapacity; }
    public int getActiveThreads() { return activeThreads; }
    public void setActiveThreads(int activeThreads) { this.activeThreads = activeThreads; }
    public int getQueuedTasks() { return queuedTasks; }
    public void setQueuedTasks(int queuedTasks) { this.queuedTasks = queuedTasks; }
    public long getCompletedTasks() { return completedTasks; }
    public void setCompletedTasks(long completedTasks) { this.completedTasks = completedTasks; }
    public long getFailedTasks() { return failedTasks; }
    public void setFailedTasks(long failedTasks) { this.failedTasks = failedTasks; }
    public Instant getLastHeartbeatAt() { return lastHeartbeatAt; }
    public void setLastHeartbeatAt(Instant lastHeartbeatAt) { this.lastHeartbeatAt = lastHeartbeatAt; }
    public Instant getRegisteredAt() { return registeredAt; }
    public void setRegisteredAt(Instant registeredAt) { this.registeredAt = registeredAt; }
    public Instant getDrainingAt() { return drainingAt; }
    public void setDrainingAt(Instant drainingAt) { this.drainingAt = drainingAt; }
    public Instant getStoppedAt() { return stoppedAt; }
    public void setStoppedAt(Instant stoppedAt) { this.stoppedAt = stoppedAt; }
    public String getMetadata() { return metadata; }
    public void setMetadata(String metadata) { this.metadata = metadata; }
    public long getVersion() { return version; }
    public void setVersion(long version) { this.version = version; }
}
