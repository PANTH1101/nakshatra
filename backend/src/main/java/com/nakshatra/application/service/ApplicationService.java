package com.nakshatra.application.service;

import static com.nakshatra.application.repository.ApplicationRepository.missing;

import com.nakshatra.application.dto.ApplicationRequest.Query;
import com.nakshatra.application.dto.ApplicationResponse.Detail;
import com.nakshatra.application.dto.ApplicationResponse.Summary;
import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.repository.ApplicationRepository;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.storage.ApplicationFiles;
import com.nakshatra.common.exception.ConflictException;
import com.nakshatra.job.dto.JobResponse.Page;
import com.nakshatra.job.repository.JobRepository;
import com.nakshatra.resume.service.ResumeService.Download;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import com.nakshatra.resume.service.ResumeStorageException;
import java.io.IOException;
import com.nakshatra.auth.service.CalendarParticipants;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ResumeStorageEnabled
public class ApplicationService {
    private final CalendarParticipants accounts;
    private final ApplicationEventPublisher events;
    private final ApplicationRepository applications;
    private final JobRepository jobs;
    private final ApplicationFiles files;

    public ApplicationService(ApplicationRepository applications, JobRepository jobs, ApplicationFiles files,
            ApplicationEventPublisher events, CalendarParticipants accounts) {
        this.accounts = accounts;
        this.events = events;
        this.applications = applications;
        this.jobs = jobs;
        this.files = files;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Summary> list(Scope actor, Query query) {
        if (actor.recruiter()) jobs.findOwned(actor.actor(), actor.jobId(), false).orElseThrow(ApplicationRepository::missing);
        return applications.list(actor, query);
    }

    @Transactional(readOnly = true)
    public Detail get(Scope actor, UUID id) {
        return applications.detail(actor, id);
    }

    @Transactional(readOnly = true)
    public UUID existingApplication(UUID actor, UUID job) {
        return applications.existingApplication(actor, job);
    }

    @Transactional
    public Detail transition(Scope actor, UUID id, long expected, ApplicationStatus next) {
        accounts.lockActorKey(actor.actor());
        if (actor.recruiter()) jobs.findOwned(actor.actor(), actor.jobId(), true).orElseThrow(ApplicationRepository::missing);
        var current = applications.lock(actor, id);
        if (current.revision() != expected) throw new ConflictException("Application revision changed");
        current.status().requireTransition(next, actor.recruiter());
        applications.advance(actor, id, current, next, jobs.databaseTime());
        if (next.terminal()) events.publishEvent(new SubmissionLifecycle.Terminated(id));
        return applications.detail(actor, id);
    }

    public Download download(Scope actor, UUID id) {
        var file = applications.accessibleFile(actor, id);
        Download staged;
        try {
            staged = files.download(file);
        } catch (ResumeStorageException unavailable) {
            // Revoked during the read takes precedence over a provider error.
            applications.accessibleFile(actor, id);
            throw unavailable;
        }
        // A long storage read can overlap revocation or expiry. Check before committing headers.
        try {
            if (!file.equals(applications.accessibleFile(actor, id))) throw missing();
            return staged;
        } catch (RuntimeException failure) {
            try {
                staged.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }
}
