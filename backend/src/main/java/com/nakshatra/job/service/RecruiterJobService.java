package com.nakshatra.job.service;

import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.dto.JobQuery;
import com.nakshatra.job.dto.JobResponse;
import com.nakshatra.job.dto.JobWrite;
import com.nakshatra.job.entity.Job;
import com.nakshatra.job.entity.JobStatus;
import com.nakshatra.job.entity.WorkplaceType;
import com.nakshatra.job.repository.JobRepository;
import java.time.OffsetDateTime;
import java.util.Currency;
import java.util.UUID;
import com.nakshatra.application.service.SubmissionLifecycle;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecruiterJobService {
    private final ApplicationEventPublisher events;
    private final JobRepository jobs;

    public RecruiterJobService(JobRepository jobs,
            ApplicationEventPublisher events) {
        this.events = events;
        this.jobs = jobs;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public JobResponse.Page<JobResponse.OwnedSummary> list(UUID recruiter, JobQuery.Owned query) {
        var result = jobs.owned(recruiter, query);
        return JobResponse.Page.of(result.items().stream().map(JobResponse.OwnedSummary::from).toList(),
                query.pagination().page(), query.pagination().size(), result.total());
    }

    @Transactional(readOnly = true)
    public JobResponse.OwnedDetail get(UUID recruiter, UUID id) {
        return JobResponse.OwnedDetail.from(owned(recruiter, id, false));
    }

    @Transactional
    public JobResponse.OwnedDetail create(UUID recruiter, JobWrite data) {
        if (data.expectedRevision() != null) throw new InvalidRequestException("Draft creation does not take a revision");
        validateFields(data);
        var job = new Job(recruiter, data, jobs.databaseTime());
        jobs.insert(job);
        return JobResponse.OwnedDetail.from(job);
    }

    @Transactional
    public JobResponse.OwnedDetail replace(UUID recruiter, UUID id, JobWrite data) {
        var job = owned(recruiter, id, true);
        var now = jobs.databaseTime();
        checkRevision(job, data.expectedRevision());
        require(job.status() != JobStatus.CLOSED, "Closed listings are read-only");
        validateFields(data);
        if (job.status() == JobStatus.PUBLISHED) {
            validatePublication(data);
            validateDeadlineChange(job.fields().applicationDeadline(), data.applicationDeadline(), now);
        }
        job.replace(data, now);
        return JobResponse.OwnedDetail.from(job);
    }

    @Transactional
    public JobResponse.OwnedDetail publish(UUID recruiter, UUID id, long revision) {
        var job = owned(recruiter, id, true);
        var now = jobs.databaseTime();
        checkRevision(job, revision);
        require(job.status() == JobStatus.DRAFT, "Only draft listings can be published");
        var data = job.fields();
        validatePublication(data);
        validateFutureDeadline(data.applicationDeadline(), now);
        job.publish(now);
        return JobResponse.OwnedDetail.from(job);
    }

    @Transactional
    public JobResponse.OwnedDetail close(UUID recruiter, UUID id, long revision) {
        var job = owned(recruiter, id, true);
        var now = jobs.databaseTime();
        checkRevision(job, revision);
        require(job.status() == JobStatus.PUBLISHED, "Only published listings can be closed");
        job.close(now);
        events.publishEvent(new SubmissionLifecycle.ListingClosed(id));
        return JobResponse.OwnedDetail.from(job);
    }

    @Transactional
    public void deleteDraft(UUID recruiter, UUID id, long revision) {
        var job = owned(recruiter, id, true);
        checkRevision(job, revision);
        require(job.status() == JobStatus.DRAFT, "Only draft listings can be deleted");
        jobs.delete(job);
    }

    private Job owned(UUID recruiter, UUID id, boolean lock) {
        return jobs.findOwned(recruiter, id, lock).orElseThrow(() -> new ResourceNotFoundException("Job not found"));
    }

    private static void checkRevision(Job job, Long expected) {
        if (expected == null || expected < 0) throw new InvalidRequestException("A nonnegative expected revision is required");
        require(expected == job.revision(), "Job revision has changed");
    }

    private void validateFields(JobWrite data) {
        var skills = data.requiredSkills();
        if (skills.size() > 1 && !jobs.hasDistinctSkillKeys(skills)) {
            throw new InvalidRequestException("Required skills must be unique");
        }
        var min = data.minExperienceMonths();
        var max = data.maxExperienceMonths();
        if (min != null && max != null && min > max) {
            throw new InvalidRequestException("Minimum experience cannot exceed maximum experience");
        }
        var salary = data.salary();
        if (salary != null) {
            try {
                Currency.getInstance(salary.currency());
            } catch (IllegalArgumentException failure) {
                throw new InvalidRequestException("Salary currency must be a recognized ISO 4217 code");
            }
            if (salary.min().compareTo(salary.max()) > 0) {
                throw new InvalidRequestException("Minimum salary cannot exceed maximum salary");
            }
        }
    }

    private static void validatePublication(JobWrite data) {
        if (data.companyDisplayName() == null || data.description() == null || data.employmentType() == null
                || data.workplaceType() == null || (data.workplaceType() != WorkplaceType.REMOTE && data.location() == null)) {
            throw new InvalidRequestException("Company, description, employment type, workplace type and applicable location are required");
        }
    }

    private static void validateDeadlineChange(OffsetDateTime current, OffsetDateTime next, OffsetDateTime now) {
        if (current == null ? next == null : next != null && current.isEqual(next)) return;
        if (current != null) {
            require(current.isAfter(now), "An elapsed application deadline must be retained");
        }
        validateFutureDeadline(next, now);
        require(current == null || next == null || !next.isBefore(current),
                "A published application deadline cannot be shortened");
    }

    private static void validateFutureDeadline(OffsetDateTime deadline, OffsetDateTime now) {
        if (deadline != null && !deadline.isAfter(now)) {
            throw new InvalidRequestException("Application deadline must be in the future");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new ConflictException(message);
    }
}
