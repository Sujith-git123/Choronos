package io.chronos.controlplane;

import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.chronos.persistence.entity.DeadLetterJobEntity;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.entity.WorkerEntity;
import io.chronos.persistence.repository.DeadLetterJobJpaRepository;
import io.chronos.persistence.repository.JobJpaRepository;
import io.chronos.persistence.repository.WorkerJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "chronos.fault-injection.enabled=true")
class FaultToleranceIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JobJpaRepository jobRepository;
    @Autowired private DeadLetterJobJpaRepository dlqRepository;
    @Autowired private WorkerJpaRepository workerRepository;

    @Test
    void deadLetterInspectionAndReplayRestoresJobToQueued() throws Exception {
        UUID jobId = UUID.randomUUID();
        Instant now = Instant.now();

        JobEntity job = new JobEntity();
        job.setId(jobId);
        job.setJobType("RANDOM_FAILURE");
        job.setPayload("{\"failureProbability\":1.0}");
        job.setPriority(JobPriority.HIGH);
        job.setStatus(JobStatus.DEAD_LETTER);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        job.setScheduledAt(now);
        job.setAvailableAt(now);
        job.setRetryCount(3);
        job.setMaxRetries(3);
        job.setExecutionTimeoutMs(15_000L);
        job.setIdempotencyKey("dlq-test-" + jobId);
        job.setRequestHash("c".repeat(64));
        job.setLastErrorCode("SIMULATED_PERMANENT_FAILURE");
        jobRepository.saveAndFlush(job);

        DeadLetterJobEntity dlq = new DeadLetterJobEntity();
        dlq.setId(UUID.randomUUID());
        dlq.setJobId(jobId);
        dlq.setReasonCode("SIMULATED_PERMANENT_FAILURE");
        dlq.setFailureReason("Permanent failure simulated");
        dlq.setLastErrorClass("NonRetryableJobException");
        dlq.setRetryCount(3);
        dlq.setMovedAt(now);
        dlq.setPayloadSnapshot("{\"failureProbability\":1.0}");
        dlqRepository.saveAndFlush(dlq);

        mockMvc.perform(get("/api/v1/dead-letter").param("replayed", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.jobId == '" + jobId + "')]").exists());

        mockMvc.perform(post("/api/v1/dead-letter/{jobId}/replay", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.retryCount").value(0));

        DeadLetterJobEntity updatedDlq = dlqRepository.findByJobId(jobId).orElseThrow();
        assertThat(updatedDlq.getReplayCount()).isEqualTo(1);
        assertThat(updatedDlq.getReplayedAt()).isNotNull();
    }

    @Test
    void faultInjectionLabEndpointsAndWorkerCrashSimulationWork() throws Exception {
        String workerId = "worker-lab-1";
        WorkerEntity worker = new WorkerEntity();
        worker.setId(workerId);
        worker.setHostname("lab-host");
        worker.setPid(9999);
        worker.setStatus("ACTIVE");
        worker.setPoolCoreSize(4);
        worker.setPoolMaxSize(8);
        worker.setQueueCapacity(32);
        worker.setLastHeartbeatAt(Instant.now());
        worker.setRegisteredAt(Instant.now());
        worker.setMetadata("{}");
        workerRepository.saveAndFlush(worker);

        mockMvc.perform(get("/api/v1/workers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.workerId == '" + workerId + "')]").exists());

        mockMvc.perform(post("/api/v1/lab/delay-profile")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"delayMs\":250}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentDelayMs").value(250));

        mockMvc.perform(post("/api/v1/lab/jobs/burst")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":4}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.jobsSubmitted").value(4));

        mockMvc.perform(post("/api/v1/lab/jobs/random-failures")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":3,\"failureProbability\":0.8,\"retryableProbability\":0.5,\"maxRetries\":2}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.jobsSubmitted").value(3));

        mockMvc.perform(post("/api/v1/lab/jobs/high-priority-flood")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"highCount\":3,\"lowCount\":2}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.jobsSubmitted").value(5));

        mockMvc.perform(post("/api/v1/lab/workers/{workerId}/simulate-crash", workerId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DEAD"));

        assertThat(workerRepository.findById(workerId).orElseThrow().getStatus()).isEqualTo("DEAD");
    }
}
