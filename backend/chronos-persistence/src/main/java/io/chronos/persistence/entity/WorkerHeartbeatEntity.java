package io.chronos.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "worker_heartbeats")
public class WorkerHeartbeatEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "worker_id", nullable = false, length = 128)
    private String workerId;

    @Column(name = "recorded_at", nullable = false)
    private Instant recordedAt;

    @Column(name = "active_threads", nullable = false)
    private int activeThreads;

    @Column(name = "queued_tasks", nullable = false)
    private int queuedTasks;

    @Column(name = "completed_tasks", nullable = false)
    private long completedTasks;

    @Column(name = "failed_tasks", nullable = false)
    private long failedTasks;

    @Column(name = "cpu_usage_pct")
    private Double cpuUsagePct;

    @Column(name = "memory_used_bytes")
    private Long memoryUsedBytes;

    @Column(name = "memory_max_bytes")
    private Long memoryMaxBytes;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getWorkerId() { return workerId; }
    public void setWorkerId(String workerId) { this.workerId = workerId; }
    public Instant getRecordedAt() { return recordedAt; }
    public void setRecordedAt(Instant recordedAt) { this.recordedAt = recordedAt; }
    public int getActiveThreads() { return activeThreads; }
    public void setActiveThreads(int activeThreads) { this.activeThreads = activeThreads; }
    public int getQueuedTasks() { return queuedTasks; }
    public void setQueuedTasks(int queuedTasks) { this.queuedTasks = queuedTasks; }
    public long getCompletedTasks() { return completedTasks; }
    public void setCompletedTasks(long completedTasks) { this.completedTasks = completedTasks; }
    public long getFailedTasks() { return failedTasks; }
    public void setFailedTasks(long failedTasks) { this.failedTasks = failedTasks; }
    public Double getCpuUsagePct() { return cpuUsagePct; }
    public void setCpuUsagePct(Double cpuUsagePct) { this.cpuUsagePct = cpuUsagePct; }
    public Long getMemoryUsedBytes() { return memoryUsedBytes; }
    public void setMemoryUsedBytes(Long memoryUsedBytes) { this.memoryUsedBytes = memoryUsedBytes; }
    public Long getMemoryMaxBytes() { return memoryMaxBytes; }
    public void setMemoryMaxBytes(Long memoryMaxBytes) { this.memoryMaxBytes = memoryMaxBytes; }
}
