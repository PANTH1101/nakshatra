package com.nakshatra.job.entity;

import com.nakshatra.job.dto.JobWrite;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "jobs", schema = "app")
public class Job {
    @Id
    private UUID id;
    @Column(name = "recruiter_id")
    private UUID recruiterId;
    @Enumerated(EnumType.STRING)
    private JobStatus status;
    private long revision;
    private String title;
    private String companyDisplayName;
    private String description;
    private String responsibilities;
    private String qualifications;
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "text[]")
    private String[] requiredSkills;
    @Enumerated(EnumType.STRING)
    private EmploymentType employmentType;
    @Enumerated(EnumType.STRING)
    private WorkplaceType workplaceType;
    private String location;
    private Integer minExperienceMonths;
    private Integer maxExperienceMonths;
    private BigDecimal salaryMin;
    private BigDecimal salaryMax;
    private String salaryCurrency;
    @Enumerated(EnumType.STRING)
    private SalaryPeriod salaryPeriod;
    private Integer vacancies;
    private OffsetDateTime applicationDeadline;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private OffsetDateTime publishedAt;
    private OffsetDateTime closedAt;

    protected Job() {}

    public Job(UUID recruiterId, JobWrite data, OffsetDateTime now) {
        id = UUID.randomUUID();
        this.recruiterId = recruiterId;
        status = JobStatus.DRAFT;
        createdAt = now;
        updatedAt = now;
        apply(data);
    }

    public void replace(JobWrite data, OffsetDateTime now) {
        apply(data);
        advance(now);
    }

    private void apply(JobWrite data) {
        title = data.title();
        companyDisplayName = data.companyDisplayName();
        description = data.description();
        responsibilities = data.responsibilities();
        qualifications = data.qualifications();
        requiredSkills = data.requiredSkills().toArray(String[]::new);
        employmentType = data.employmentType();
        workplaceType = data.workplaceType();
        location = data.location();
        minExperienceMonths = data.minExperienceMonths();
        maxExperienceMonths = data.maxExperienceMonths();
        var salary = data.salary();
        salaryMin = salary == null ? null : salary.min();
        salaryMax = salary == null ? null : salary.max();
        salaryCurrency = salary == null ? null : salary.currency();
        salaryPeriod = salary == null ? null : salary.period();
        vacancies = data.vacancies();
        applicationDeadline = data.applicationDeadline();
    }

    public void publish(OffsetDateTime now) {
        status = JobStatus.PUBLISHED;
        publishedAt = now;
        advance(now);
    }

    public void close(OffsetDateTime now) {
        status = JobStatus.CLOSED;
        closedAt = now;
        advance(now);
    }

    private void advance(OffsetDateTime now) {
        revision++;
        updatedAt = now;
    }

    public JobWrite fields() {
        var salary = salaryMin == null ? null : new JobWrite.Salary(salaryMin, salaryMax, salaryCurrency, salaryPeriod);
        return new JobWrite(title, companyDisplayName, description, responsibilities, qualifications,
                List.of(requiredSkills), employmentType, workplaceType, location, minExperienceMonths,
                maxExperienceMonths, salary, vacancies, applicationDeadline, null);
    }

    public UUID id() { return id; }
    public JobStatus status() { return status; }
    public long revision() { return revision; }
    public OffsetDateTime createdAt() { return createdAt; }
    public OffsetDateTime updatedAt() { return updatedAt; }
    public OffsetDateTime publishedAt() { return publishedAt; }
    public OffsetDateTime closedAt() { return closedAt; }
}
