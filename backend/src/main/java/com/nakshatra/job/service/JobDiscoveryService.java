package com.nakshatra.job.service;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.dto.JobQuery;
import com.nakshatra.job.dto.JobResponse;
import com.nakshatra.job.repository.JobRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class JobDiscoveryService {
    private final JobRepository jobs;

    public JobDiscoveryService(JobRepository jobs) {
        this.jobs = jobs;
    }

    public JobResponse.Page<JobResponse.Summary> list(JobQuery.Discovery query) {
        var asOf = jobs.databaseTime();
        if (query.keyword() != null && !jobs.hasSearchTerms(query.keyword())) {
            throw new InvalidRequestException("Search must contain searchable terms");
        }
        var result = jobs.discover(query, asOf);
        return JobResponse.Page.of(result.items().stream().map(JobResponse.Summary::from).toList(),
                query.pagination().page(), query.pagination().size(), result.total());
    }

    public JobResponse.Detail get(UUID id) {
        return jobs.findPublic(id, jobs.databaseTime()).map(JobResponse.Detail::from)
                .orElseThrow(() -> new ResourceNotFoundException("Job not found"));
    }
}
