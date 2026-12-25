package com.nakshatra.job;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.job.dto.JobQuery;
import org.junit.jupiter.api.Test;
import org.springframework.util.LinkedMultiValueMap;

class JobQueryTest {
    @Test
    void defaultsToFirstPageWithStableNewestSort() {
        var query = JobQuery.Discovery.from(new LinkedMultiValueMap<>());
        assertThat(query.pagination()).isEqualTo(new JobQuery.Pagination(0, 20));
        assertThat(query.order()).isEqualTo(JobQuery.Order.newest);
    }

    @Test
    void rejectsRepeatedFiltersAndNormalizesDiscoveryText() {
        var filters = new LinkedMultiValueMap<String, String>();
        filters.add("location", "  Zürich  ");
        assertThat(JobQuery.Discovery.from(filters).location()).isEqualTo("Zürich");
        filters.add("location", "Bern");
        assertThatThrownBy(() -> JobQuery.Discovery.from(filters)).isInstanceOf(InvalidRequestException.class);
    }
}
