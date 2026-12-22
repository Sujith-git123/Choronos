package io.chronos.controlplane;

import io.chronos.domain.model.JobExecutionStatus;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.entity.JobExecutionEntity;
import io.chronos.persistence.entity.WorkerEntity;
import io.chronos.persistence.repository.JobExecutionJpaRepository;
import io.chronos.persistence.repository.JobJpaRepository;
import io.chronos.persistence.repository.WorkerJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class MonitoringIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JobJpaRepository jobRepository;
    @Autowired private JobExecutionJpaRepository executionRepository;
    @Autowired private WorkerJpaRepository workerRepository;

    @Test
    void computesRealOverviewThroughputLatencyAndFailureMetrics() throws Exception {
        Instant now = Instant.now();
        String workerId = "mon-worker-1";
        WorkerEntity worker = new WorkerEntity();
        worker.setId(workerId);
        worker.setHostname("mon-host");
        worker.setPid(101);
        worker.setStatus("ACTIVE");
        worker.setPoolCoreSize(4);
        worker.setPoolMaxSize(8);
        worker.setQueueCapacity(32);
        worker.setLastHeartbeatAt(now);
        worker.setRegisteredAt(now);
        worker.setMetadata("{}");
        workerRepository.saveAndFlush(worker);

        long[] durations = {10L, 20L, 30L, 40L, 100L};
        for (int i = 0; i < durations.length; i++) {
            UUID jobId = UUID.randomUUID();
            JobEntity job = new JobEntity();
            job.setId(jobId);
            job.setJobType("DATA_PROCESSING");
            job.setPayload("{}");
            job.setPriority(JobPriority.MEDIUM);
            job.setStatus(i == 4 ? JobStatus.FAILED : JobStatus.COMPLETED);
            job.setCreatedAt(now);
            job.setUpdatedAt(now);
            job.setScheduledAt(now);
            job.setAvailableAt(now);
            job.setMaxRetries(3);
            job.setExecutionTimeoutMs(10_000L);
            job.setIdempotencyKey("mon-" + jobId);
            job.setRequestHash("d".repeat(64));
            jobRepository.saveAndFlush(job);

            JobExecutionEntity exec = new JobExecutionEntity();
            exec.setId(UUID.randomUUID());
            exec.setJobId(jobId);
            exec.setWorkerId(workerId);
            exec.setExecutionGeneration(1L);
            exec.setAttemptNumber(1);
            exec.setStatus(i == 4 ? JobExecutionStatus.FAILED : JobExecutionStatus.COMPLETED);
            exec.setStartedAt(now.minusMillis(durations[i]));
            exec.setFinishedAt(now);
            exec.setDurationMs(durations[i]);
            exec.setErrorClass(i == 4 ? "RetryableJobException" : null);
            exec.setFencedOut(i == 4);
            executionRepository.saveAndFlush(exec);
        }

        mockMvc.perform(get("/api/v1/metrics/overview"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activeWorkers").value(1))
                .andExpect(jsonPath("$.data.completedJobs").value(4))
                .andExpect(jsonPath("$.data.failedJobs").value(1))
                .andExpect(jsonPath("$.data.avgLatencyMs").value(40.0));

        mockMvc.perform(get("/api/v1/metrics/latency").param("windowMinutes", "60"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sampleCount").value(5))
                .andExpect(jsonPath("$.data.p50Ms").value(30.0))
                .andExpect(jsonPath("$.data.maxMs").value(100));

        mockMvc.perform(get("/api/v1/metrics/failures").param("windowMinutes", "60"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.failedExecutions").value(1))
                .andExpect(jsonPath("$.data.fencedOutExecutions").value(1))
                .andExpect(jsonPath("$.data.failuresByErrorClass.RetryableJobException").value(1));

        mockMvc.perform(get("/api/v1/metrics/throughput").param("windowMinutes", "5").param("bucketSeconds", "60"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isArray());

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
