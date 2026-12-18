package com.nakshatra.common.pagination;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

class PaginationParametersTest {
    @Test
    void appliesSensibleDefaults() {
        var pageable = new PaginationParameters(null, null, null, null).toPageable("createdAt");
        assertThat(pageable.getPageNumber()).isZero();
        assertThat(pageable.getPageSize()).isEqualTo(PaginationParameters.DEFAULT_SIZE);
        assertThat(pageable.getSort()).isEqualTo(Sort.by(Sort.Direction.ASC, "createdAt"));
    }

    @Test
    void constrainsUnsafePageValuesAndPreservesSortChoice() {
        var pageable = new PaginationParameters(-2, 1000, "name", Sort.Direction.DESC).toPageable("createdAt");
        assertThat(pageable.getPageNumber()).isZero();
        assertThat(pageable.getPageSize()).isEqualTo(PaginationParameters.MAX_SIZE);
        assertThat(pageable.getSort()).isEqualTo(Sort.by(Sort.Direction.DESC, "name"));
    }
}
