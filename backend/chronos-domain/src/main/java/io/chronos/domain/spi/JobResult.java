package io.chronos.domain.spi;

import io.chronos.domain.model.CancelReason;

/**
 * Result returned by a {@link JobHandler} execution.
 */
public record JobResult(
        Outcome outcome,
        String resultJson,
        String errorCode,
        String errorClass,
        String errorMessage,
        boolean retryable,
        CancelReason cancelReason
) {
    public enum Outcome {
        SUCCESS,
        FAILURE,
        CANCELLED,
        TIMED_OUT
    }

    public static JobResult success(String resultJson) {
        String payload = (resultJson == null || resultJson.isBlank()) ? "{}" : resultJson;
        return new JobResult(Outcome.SUCCESS, payload, null, null, null, false, null);
    }

    public static JobResult failure(String errorCode, String errorClass, String errorMessage, boolean retryable) {
        return new JobResult(Outcome.FAILURE, null, errorCode, errorClass, errorMessage, retryable, null);
    }

    public static JobResult cancelled(CancelReason reason) {
        Outcome outcome = reason == CancelReason.TIMEOUT ? Outcome.TIMED_OUT : Outcome.CANCELLED;
        return new JobResult(outcome, null, outcome.name(), null, "Cancelled: " + reason, reason == CancelReason.TIMEOUT, reason);
    }

    public boolean isSuccess() {
        return outcome == Outcome.SUCCESS;
    }
}
