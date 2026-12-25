package com.nakshatra.job.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.nakshatra.job.entity.EmploymentType;
import com.nakshatra.job.entity.Job;
import com.nakshatra.job.entity.JobStatus;
import com.nakshatra.job.entity.WorkplaceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class JobResponse {
    private JobResponse() {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Summary(UUID id, String title, String companyDisplayName, EmploymentType employmentType,
                          WorkplaceType workplaceType, String location, OffsetDateTime publishedAt,
                          OffsetDateTime applicationDeadline) {
        public static Summary from(Job job) {
            var data = job.fields();
            return new Summary(job.id(), data.title(), data.companyDisplayName(), data.employmentType(),
                    data.workplaceType(), data.location(), job.publishedAt(), data.applicationDeadline());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Detail(UUID id, @JsonUnwrapped JobWrite fields, OffsetDateTime publishedAt) {
        public static Detail from(Job job) {
            return new Detail(job.id(), job.fields(), job.publishedAt());
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Management(JobStatus status, long revision, OffsetDateTime createdAt,
                             OffsetDateTime updatedAt, OffsetDateTime closedAt) {
        static Management from(Job job) {
            return new Management(job.status(), job.revision(), job.createdAt(), job.updatedAt(), job.closedAt());
        }
    }

    public record OwnedSummary(@JsonUnwrapped Summary summary, @JsonUnwrapped Management management) {
        public static OwnedSummary from(Job job) {
            return new OwnedSummary(Summary.from(job), Management.from(job));
        }
    }

    public record OwnedDetail(@JsonUnwrapped Detail detail, @JsonUnwrapped Management management) {
        public static OwnedDetail from(Job job) {
            return new OwnedDetail(Detail.from(job), Management.from(job));
        }
    }

    public record Page<T>(List<T> items, int page, int size, long totalElements, long totalPages) {
        public static <T> Page<T> of(List<T> items, int page, int size, long total) {
            return new Page<>(items, page, size, total, total / size + (total % size == 0 ? 0 : 1));
        }
    }
}
