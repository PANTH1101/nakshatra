package com.nakshatra.common.pagination;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/** Converts externally supplied paging values into a safe Spring Data Pageable. */
public record PaginationParameters(Integer page, Integer size, String sort, Sort.Direction direction) {
    public static final int DEFAULT_PAGE = 0;
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    public Pageable toPageable(String defaultSort) {
        int resolvedPage = page == null ? DEFAULT_PAGE : Math.max(page, 0);
        int requestedSize = size == null ? DEFAULT_SIZE : size;
        int resolvedSize = Math.min(Math.max(requestedSize, 1), MAX_SIZE);
        String resolvedSort = sort == null || sort.isBlank() ? defaultSort : sort;
        Sort.Direction resolvedDirection = direction == null ? Sort.Direction.ASC : direction;
        return PageRequest.of(resolvedPage, resolvedSize, Sort.by(resolvedDirection, resolvedSort));
    }
}
