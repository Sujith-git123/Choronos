package io.chronos.domain.exception;

public class IdempotencyConflictException extends ChronosException {
    private final String idempotencyKey;

    public IdempotencyConflictException(String idempotencyKey) {
        super(
                "IDEMPOTENCY_CONFLICT",
                "Idempotency key '%s' was already used with a different request payload".formatted(idempotencyKey)
        );
        this.idempotencyKey = idempotencyKey;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }
}
