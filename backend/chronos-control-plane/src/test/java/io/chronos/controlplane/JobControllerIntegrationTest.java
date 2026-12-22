package io.chronos.controlplane;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.chronos.domain.model.JobStatus;
import io.chronos.persistence.entity.JobEntity;
import io.chronos.persistence.repository.JobJpaRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JobControllerIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JobJpaRepository jobRepository;

    @Test
    void submitGetListTimelineAndCancelJobFlow() throws Exception {
        String payload = """
                {
                  "jobType": "EMAIL_SIMULATION",
                  "payload": { "to": "team@chronos.io", "subject": "Hello" },
                  "priority": "HIGH",
                  "maxRetries": 4,
                  "executionTimeoutMs": 15000
                }
                """;

        MvcResult created = mockMvc.perform(post("/api/v1/jobs")
                        .header("Idempotency-Key", "idem-flow-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(header().exists("X-Request-Id"))
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.priority").value("HIGH"))
                .andReturn();

        JsonNode createdJson = objectMapper.readTree(created.getResponse().getContentAsString());
        String jobId = createdJson.path("data").path("jobId").asText();

        // Idempotent replay with same key & same payload returns 200 OK and same jobId
        mockMvc.perform(post("/api/v1/jobs")
                        .header("Idempotency-Key", "idem-flow-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value(jobId));

        // Same key with conflicting payload returns 409 Conflict
        mockMvc.perform(post("/api/v1/jobs")
                        .header("Idempotency-Key", "idem-flow-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.replace("HIGH", "LOW")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IDEMPOTENCY_CONFLICT"));

        // Filtered pagination
        mockMvc.perform(get("/api/v1/jobs")
                        .param("status", "QUEUED")
                        .param("priority", "HIGH")
                        .param("jobType", "EMAIL_SIMULATION"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.jobId == '" + jobId + "')]").exists());

        // Soft-cancel via DELETE transitions QUEUED -> CANCELLED
        mockMvc.perform(delete("/api/v1/jobs/{jobId}", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));

        // Cancelling terminal job returns 409 Conflict
        mockMvc.perform(post("/api/v1/jobs/{jobId}/cancel", jobId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));

        // Timeline contains CREATED -> QUEUED -> CANCELLED trail
        mockMvc.perform(get("/api/v1/jobs/{jobId}/timeline", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.events.length()").value(3))
                .andExpect(jsonPath("$.data.events[0].eventType").value("JOB_SUBMITTED"))
                .andExpect(jsonPath("$.data.events[1].eventType").value("JOB_QUEUED"))
                .andExpect(jsonPath("$.data.events[2].eventType").value("JOB_CANCELLED"));
    }

    @Test
    void rejectsUnsupportedJobTypeAndInvalidPayload() throws Exception {
        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"ARBITRARY_SCRIPT\",\"payload\":{}}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error.code").value("UNSUPPORTED_JOB_TYPE"));

        mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"\",\"maxRetries\":99}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.error.fieldErrors.length()").value(2));
    }

    @Test
    void runningJobCancelReturnsAcceptedAndFailedJobCanBeRetried() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/jobs")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"jobType\":\"LONG_RUNNING\",\"payload\":{\"steps\":10}}"))
                .andExpect(status().isCreated())
                .andReturn();
        UUID jobId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString())
                .path("data").path("jobId").asText());

        // Simulate worker lease ownership
        JobEntity running = jobRepository.findById(jobId).orElseThrow();
        running.setStatus(JobStatus.RUNNING);
        running.setWorkerId("worker-sim-1");
        running.setLeaseExpiresAt(Instant.now().plusSeconds(30));
        running.setExecutionGeneration(1L);
        jobRepository.saveAndFlush(running);

        mockMvc.perform(post("/api/v1/jobs/{jobId}/cancel", jobId))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("CANCEL_REQUESTED"));

        // Second cancel on CANCEL_REQUESTED must stay CANCEL_REQUESTED (never clear lease while worker runs)
        mockMvc.perform(post("/api/v1/jobs/{jobId}/cancel", jobId))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("CANCEL_REQUESTED"))
                .andExpect(jsonPath("$.data.workerId").value("worker-sim-1"));

        // Transition to FAILED and verify manual retry clears stale cancelRequestedAt & startedAt
        JobEntity failed = jobRepository.findById(jobId).orElseThrow();
        failed.setStatus(JobStatus.FAILED);
        failed.setRetryCount(3);
        failed.setStartedAt(Instant.now());
        failed.setLastErrorCode("SIMULATED_FAILURE");
        failed.setWorkerId(null);
        failed.setLeaseExpiresAt(null);
        jobRepository.saveAndFlush(failed);

        mockMvc.perform(post("/api/v1/jobs/{jobId}/retry", jobId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.retryCount").value(0));

        JobEntity retried = jobRepository.findById(jobId).orElseThrow();
        assertThat(retried.getStatus()).isEqualTo(JobStatus.QUEUED);
        assertThat(retried.getCancelRequestedAt()).isNull();
        assertThat(retried.getStartedAt()).isNull();
    }
}
