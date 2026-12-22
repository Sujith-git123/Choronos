package io.chronos.controlplane.service;

import io.chronos.controlplane.api.dto.WorkerHeartbeatResponse;
import io.chronos.controlplane.api.dto.WorkerResponse;
import io.chronos.domain.exception.WorkerNotFoundException;
import io.chronos.persistence.entity.WorkerEntity;
import io.chronos.persistence.repository.WorkerHeartbeatJpaRepository;
import io.chronos.persistence.repository.WorkerJpaRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

@Service
public class WorkerQueryService {
    private final WorkerJpaRepository workerRepository;
    private final WorkerHeartbeatJpaRepository heartbeatRepository;
    private final Clock clock;

    public WorkerQueryService(
            WorkerJpaRepository workerRepository,
            WorkerHeartbeatJpaRepository heartbeatRepository,
            Clock clock
    ) {
        this.workerRepository = workerRepository;
        this.heartbeatRepository = heartbeatRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<WorkerResponse> listWorkers(String statusFilter) {
        return workerRepository.findAll().stream()
                .filter(w -> statusFilter == null || statusFilter.isBlank() || w.getStatus().equalsIgnoreCase(statusFilter))
                .sorted(Comparator.comparing(WorkerEntity::getRegisteredAt).reversed())
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public WorkerResponse getWorker(String workerId) {
        return toResponse(workerRepository.findById(workerId)
                .orElseThrow(() -> new WorkerNotFoundException(workerId)));
    }

    @Transactional(readOnly = true)
    public List<WorkerHeartbeatResponse> getHeartbeats(String workerId, int windowMinutes) {
        workerRepository.findById(workerId).orElseThrow(() -> new WorkerNotFoundException(workerId));
        int safeMinutes = Math.clamp(windowMinutes, 1, 1440);
        Instant since = clock.instant().minus(Duration.ofMinutes(safeMinutes));
        return heartbeatRepository.findByWorkerIdAndRecordedAtAfterOrderByRecordedAtAsc(workerId, since).stream()
                .map(hb -> new WorkerHeartbeatResponse(
                        hb.getId(),
                        hb.getWorkerId(),
                        hb.getRecordedAt(),
                        hb.getActiveThreads(),
                        hb.getQueuedTasks(),
                        hb.getCompletedTasks(),
                        hb.getFailedTasks(),
                        hb.getCpuUsagePct(),
                        hb.getMemoryUsedBytes(),
                        hb.getMemoryMaxBytes()
                ))
                .toList();
    }

    private WorkerResponse toResponse(WorkerEntity w) {
        int available = Math.max(0, w.getQueueCapacity() - w.getQueuedTasks());
        double utilization = w.getPoolMaxSize() == 0 ? 0.0 : Math.round((w.getActiveThreads() * 1000.0) / w.getPoolMaxSize()) / 10.0;
        return new WorkerResponse(
                w.getId(),
                w.getHostname(),
                w.getPid(),
                w.getStatus(),
                w.getPoolCoreSize(),
                w.getPoolMaxSize(),
                w.getQueueCapacity(),
                w.getActiveThreads(),
                w.getQueuedTasks(),
                available,
                utilization,
                w.getCompletedTasks(),
                w.getFailedTasks(),
                w.getLastHeartbeatAt(),
                w.getRegisteredAt()
        );
    }
}
