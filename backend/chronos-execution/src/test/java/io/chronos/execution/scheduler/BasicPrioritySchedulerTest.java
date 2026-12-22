package io.chronos.execution.scheduler;

import io.chronos.domain.model.Job;
import io.chronos.domain.model.JobPriority;
import io.chronos.domain.model.JobStatus;
import io.chronos.domain.policy.AgingPolicy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BasicPrioritySchedulerTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:05:00Z");

    private Job job(JobPriority priority, JobStatus status, Instant availableAt) {
        return Job.builder()
                .id(UUID.randomUUID())
                .jobType("EMAIL_SIMULATION")
                .payloadJson("{}")
                .priority(priority)
                .status(status)
                .createdAt(availableAt)
                .updatedAt(availableAt)
                .scheduledAt(availableAt)
                .availableAt(availableAt)
                .maxRetries(3)
                .executionTimeout(Duration.ofSeconds(30))
                .idempotencyKey(UUID.randomUUID().toString())
                .requestHash("a".repeat(64))
                .build();
    }

    @Test
    void filtersNonClaimableAndFutureJobsAndOrdersByAgingScore() {
        BasicPriorityScheduler scheduler = new BasicPriorityScheduler(
                AgingPolicy.DEFAULT,
                Clock.fixed(NOW, ZoneOffset.UTC)
        );

        Job starvedLow = job(JobPriority.LOW, JobStatus.QUEUED, NOW.minusSeconds(120)); // 10 + 120 = 130
        Job freshHigh = job(JobPriority.HIGH, JobStatus.QUEUED, NOW);                     // 100
        Job freshMedium = job(JobPriority.MEDIUM, JobStatus.RETRY_WAIT, NOW);             // 50
        Job futureHigh = job(JobPriority.HIGH, JobStatus.QUEUED, NOW.plusSeconds(30));    // ineligible
        Job alreadyRunning = job(JobPriority.HIGH, JobStatus.RUNNING, NOW.minusSeconds(60)); // ineligible

        List<Job> selected = scheduler.selectNextJobs(
                List.of(futureHigh, freshMedium, alreadyRunning, freshHigh, starvedLow),
                2
        );

        assertThat(selected).containsExactly(starvedLow, freshHigh);
    }
}
