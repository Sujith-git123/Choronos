package io.chronos.execution.handler;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.chronos.domain.exception.NonRetryableJobException;

import java.util.Map;

/**
 * Shared JSON parsing/formatting helper for built-in job handlers.
 */
final class PayloadHelper {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private PayloadHelper() {
    }

    static JsonNode parseObject(String json) {
        try {
            JsonNode node = MAPPER.readTree(json == null || json.isBlank() ? "{}" : json);
            if (node == null || !node.isObject()) {
                throw new NonRetryableJobException("INVALID_PAYLOAD", "Job payload must be a JSON object");
            }
            return node;
        } catch (JsonProcessingException e) {
            throw new NonRetryableJobException("INVALID_PAYLOAD", "Malformed JSON payload: " + e.getOriginalMessage(), e);
        }
    }

    static String toJson(Map<String, Object> map) {
        try {
            return MAPPER.writeValueAsString(map);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize job result JSON", e);
        }
    }

    static long boundedLong(JsonNode node, String field, long defaultValue, long min, long max) {
        if (!node.has(field) || node.get(field).isNull()) {
            return defaultValue;
        }
        long value = node.get(field).asLong(defaultValue);
        return Math.clamp(value, min, max);
    }
}
