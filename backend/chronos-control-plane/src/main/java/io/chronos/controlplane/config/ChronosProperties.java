package io.chronos.controlplane.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Set;

@ConfigurationProperties(prefix = "chronos")
public record ChronosProperties(
        int maxPayloadBytes,
        Set<String> allowedJobTypes
) {
    public ChronosProperties {
        if (maxPayloadBytes <= 0) {
            maxPayloadBytes = 65_536;
        }
        if (allowedJobTypes == null || allowedJobTypes.isEmpty()) {
            allowedJobTypes = Set.of(
                    "EMAIL_SIMULATION",
                    "REPORT_GENERATION",
                    "DATA_PROCESSING",
                    "IMAGE_PROCESSING",
                    "LONG_RUNNING",
                    "RANDOM_FAILURE"
            );
        }
    }
}
