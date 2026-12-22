package io.chronos.controlplane.api.dto;

import java.util.List;
import java.util.Map;

public record ApiErrorResponse(ErrorBody error, ResponseMeta meta) {

    public record FieldErrorItem(String field, String message) {
    }

    public record ErrorBody(
            String code,
            String message,
            Map<String, Object> details,
            List<FieldErrorItem> fieldErrors
    ) {
    }

    public static ApiErrorResponse of(String code, String message, Map<String, Object> details, List<FieldErrorItem> fieldErrors) {
        return new ApiErrorResponse(
                new ErrorBody(code, message, details != null ? details : Map.of(), fieldErrors != null ? fieldErrors : List.of()),
                ResponseMeta.now()
        );
    }
}
