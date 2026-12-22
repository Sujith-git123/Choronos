package io.chronos.controlplane.api.dto;

import org.springframework.data.domain.Page;

import java.util.List;

public record PagedResponse<T>(List<T> data, PageMeta page, ResponseMeta meta) {

    public record PageMeta(int number, int size, long totalElements, int totalPages) {
    }

    public static <T> PagedResponse<T> from(Page<T> page) {
        return new PagedResponse<>(
                page.getContent(),
                new PageMeta(page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages()),
                ResponseMeta.now()
        );
    }
}
