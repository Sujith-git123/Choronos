package io.chronos.execution.handler;

import io.chronos.domain.spi.JobHandler;

import java.util.List;

/**
 * Provides the standard catalog of safe built-in Chronos job handlers.
 */
public final class BuiltInHandlers {
    private BuiltInHandlers() {
    }

    public static List<JobHandler> all() {
        return List.of(
                new EmailSimulationJob(),
                new ReportGenerationJob(),
                new DataProcessingJob(),
                new ImageProcessingJob(),
                new LongRunningJob(),
                new RandomFailureJob()
        );
    }
}
