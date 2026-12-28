package com.nakshatra.application.service;

import com.nakshatra.applicant.entity.ApplicantProfile;
import com.nakshatra.applicant.repository.ApplicantProfileRepository;
import com.nakshatra.application.dto.ApplicationRequest.Submit;
import com.nakshatra.application.dto.ApplicationResponse.Detail;
import com.nakshatra.application.repository.ApplicationRepository;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.storage.ApplicationFiles;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.job.entity.Job;
import com.nakshatra.job.entity.JobStatus;
import com.nakshatra.job.repository.JobRepository;
import com.nakshatra.resume.repository.ResumeRepository;
import com.nakshatra.resume.repository.ResumeRepository.StoredVersion;
import com.nakshatra.resume.service.ResumeStorageException;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import jakarta.validation.Validator;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ResumeStorageEnabled
@EnableConfigurationProperties(ApplicationPolicy.class)
public class SubmissionService {
    private final JobRepository jobs;
    private final ApplicantProfileRepository profiles;
    private final ResumeRepository resumes;
    private final ApplicationRepository applications;
    private final ApplicationFiles files;
    private final ApplicationPolicy policy;
    private final Validator validator;
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;

    public SubmissionService(JobRepository jobs, ApplicantProfileRepository profiles, ResumeRepository resumes,
                             ApplicationRepository applications, ApplicationFiles files, ApplicationPolicy policy,
                             Validator validator, JdbcTemplate db, PlatformTransactionManager manager) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.resumes = resumes;
        this.applications = applications;
        this.files = files;
        this.policy = policy;
        this.validator = validator;
        this.db = db;
        transaction = new TransactionTemplate(manager);
    }

    public Detail submit(UUID actor, UUID jobId, Submit request) {
        if (request.resumeId() == null || request.resumeVersionId() == null) {
            throw new InvalidRequestException("Select a resume and version");
        }
        var key = UUID.randomUUID();
        long started = System.nanoTime();
        var source = transaction.execute(tx -> {
            lockAccount(actor);
            var now = jobs.databaseTime();
            var job = jobs.findPublic(jobId, now).orElseGet(() -> jobs.lockForSubmission(jobId).orElseThrow(this::absent));
            eligible(job, now);
            if (applications.submitted(actor, jobId)) throw ApplicationRepository.duplicate();
            var version = source(actor, request);
            db.update("INSERT INTO app.job_application_upload_staging(object_key,owner_id) VALUES (?,?)", key, actor);
            return version;
        });

        // On failure (including ambiguous commit) only the durable staging owner may reap this key.
        files.copy(source, key, started, () -> source.equals(transaction.execute(tx -> {
            lockAccount(actor);
            return source(actor, request);
        })));
        return transaction.execute(tx -> {
            lockAccount(actor);
            Job job = jobs.lockForSubmission(jobId).orElseThrow(this::absent);
            if (db.queryForList("""
                    SELECT object_key FROM app.job_application_upload_staging
                    WHERE object_key=? AND owner_id=? AND write_state='ACKNOWLEDGED'
                      AND expires_at > clock_timestamp() FOR UPDATE
                    """, key, actor).isEmpty()) throw new ResumeStorageException(new IOException("Reservation expired"));
            var current = source(actor, request);
            if (!source.equals(current)) throw new ConflictException("Resume version changed");
            var profile = profiles.findById(actor).orElseThrow(this::incomplete);
            if (applications.submitted(actor, jobId)) throw ApplicationRepository.duplicate();
            var now = jobs.databaseTime();
            eligible(job, now);
            var id = applications.insert(actor, job, profile, key, source.metadata(), now, policy);
            if (db.update("""
                    DELETE FROM app.job_application_upload_staging WHERE object_key=? AND expires_at > clock_timestamp()
                    """, key) != 1) throw new ResumeStorageException(new IOException("Reservation expired"));
            return applications.detail(new Scope(actor, null), id);
        });
    }

    private void lockAccount(UUID actor) {
        if (db.queryForList("""
                SELECT u.id FROM app.users u JOIN app.user_roles r ON r.user_id=u.id
                WHERE u.id=? AND u.status='ACTIVE' AND u.email_verified_at IS NOT NULL AND r.role='APPLICANT'
                FOR SHARE OF u,r
                """, actor).isEmpty()) throw new AccessDeniedException("Ineligible account");
    }

    private StoredVersion source(UUID actor, Submit request) {
        ApplicantProfile profile = profiles.findForUpdate(actor).orElseThrow(this::incomplete);
        var data = profile.data();
        if (data.fullName() == null || data.fullName().isBlank() || !validator.validate(data).isEmpty()) throw incomplete();
        var resume = resumes.find(actor, request.resumeId()).orElseThrow(this::missingFile);
        if (resume.deletionPending()) throw missingFile();
        return resumes.version(request.resumeId(), request.resumeVersionId()).orElseThrow(this::missingFile);
    }

    private void eligible(Job job, OffsetDateTime now) {
        if (job.status() == JobStatus.DRAFT) throw absent();
        var deadline = job.fields().applicationDeadline();
        if (job.status() != JobStatus.PUBLISHED || (deadline != null && !deadline.isAfter(now))) {
            throw new ConflictException("Job is no longer accepting applications");
        }
    }

    private ResourceNotFoundException absent() { return new ResourceNotFoundException("Job not found"); }
    private ResourceNotFoundException missingFile() { return new ResourceNotFoundException("Resume version not found"); }
    private ConflictException incomplete() { return new ConflictException("Complete your profile with your full name"); }
}
