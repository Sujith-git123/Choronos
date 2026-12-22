package io.chronos.controlplane.api.dto;

public record ApiResponse<T>(T data, ResponseMeta meta) {
    public static <T> ApiResponse<T> of(T data) {
        return new ApiResponse<>(data, ResponseMeta.now());
    }
}
