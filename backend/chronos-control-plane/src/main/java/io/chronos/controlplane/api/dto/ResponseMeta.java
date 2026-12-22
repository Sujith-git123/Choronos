package io.chronos.controlplane.api.dto;

import org.slf4j.MDC;

import java.time.Instant;

public record ResponseMeta(String requestId, Instant timestamp) {
    public static ResponseMeta now() {
        String reqId = MDC.get("requestId");
        return new ResponseMeta(reqId != null ? reqId : "unknown", Instant.now());
    }
}
