package io.chronos.controlplane.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import io.chronos.domain.model.JobPriority;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record SubmitJobRequest(
        @NotBlank(message = "jobType is required")
        @Size(max = 100, message = "jobType must not exceed 100 characters")
        String jobType,

        JsonNode payload,

        JobPriority priority,

        Instant scheduledAt,

        @Min(value = 0, message = "maxRetries must be >= 0")
        @Max(value = 10, message = "maxRetries must be <= 10")
        Integer maxRetries,

        @Min(value = 100, message = "executionTimeoutMs must be >= 100")
        @Max(value = 3_600_000, message = "executionTimeoutMs must be <= 3600000")
        Long executionTimeoutMs,

        @Size(max = 255, message = "idempotencyKey must not exceed 255 characters")
        String idempotencyKey,

        @Size(max = 20, message = "at most 20 dependencies are supported")
        List<UUID> dependsOnJobIds
) {
}
