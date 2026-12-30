package com.nakshatra.interview.notification;

import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.auth.service.EmailService;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAdder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnProperty(name = "app.interview.mail.enabled", havingValue = "true")
public class InterviewMail {
    private static final Logger log = LoggerFactory.getLogger(InterviewMail.class);
    private final JdbcTemplate db;
    private final EmailService mail;
    private final URI origin;
    private final TransactionTemplate reads;
    private final LongAdder failures = new LongAdder();
    private final ThreadPoolExecutor dispatcher = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), Thread.ofPlatform().name("interview-notice-", 0).factory());

    public InterviewMail(JdbcTemplate db, EmailService mail, PlatformTransactionManager transactions,
                         @Value("${app.interview.mail.frontend-origin:}") String origin) {
        this.db = db;
        this.mail = mail;
        this.origin = trusted(origin);
        this.reads = new TransactionTemplate(transactions);
        reads.setReadOnly(true);
        reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        dispatcher.allowCoreThreadTimeOut(true);
    }

    public static URI trusted(String input) {
        try {
            var uri = URI.create(input);
            var host = uri.getHost();
            if ("https".equalsIgnoreCase(uri.getScheme()) && host != null && host.contains(".")
                    && !host.endsWith(".") && !host.toLowerCase(Locale.ROOT).endsWith(".localhost")
                    && !host.matches("[0-9.]+") && !host.startsWith("[")
                    && uri.getPort()!=0 && uri.getPort()<=65535 && uri.getRawUserInfo()==null
                    && uri.getQuery()==null && uri.getFragment()==null
                    && (uri.getPath().isEmpty() || uri.getPath().equals("/"))) return uri;
        } catch (IllegalArgumentException ignored) {
            // Do not echo untrusted configuration.
        }
        throw new IllegalArgumentException("Configure a trusted HTTPS frontend origin for interview email");
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void committed(InterviewUpdate update) {
        try {
            dispatcher.execute(() -> send(update));
        } catch (RuntimeException saturated) {
            failed();
        }
    }

    private void send(InterviewUpdate update) {
        try {
            var target = reads.execute(tx -> recipient(update));
            if (target != null) {
                var path = target.recruiter() ? "/recruiter/interviews/" : "/applicant/interviews/";
                mail.sendInterviewUpdate(target.email(),origin.resolve(path + update.interviewId()));
            }
        } catch (RuntimeException unavailable) {
            failed();
        }
    }

    private record Target(String email, boolean recruiter) {
        @Override public String toString() { return "Private recipient"; }
    }

    private Target recipient(InterviewUpdate update) {
        // A system cancellation has no stored subject. Only a retained terminal parent
        // can identify the other party. Listing closure and privacy cleanup stay silent.
        return db.query("""
                SELECT u.email,u.id=a.recruiter_id
                FROM app.interviews i JOIN app.interview_events e ON e.interview_id=i.id AND e.sequence=i.revision
                JOIN app.application_access a ON a.id=i.application_id
                JOIN app.users u ON u.id=CASE e.actor_role
                    WHEN 'RECRUITER' THEN a.applicant_id WHEN 'APPLICANT' THEN a.recruiter_id
                    WHEN 'SYSTEM' THEN CASE WHEN e.kind='CANCELLED' AND a.status='WITHDRAWN' THEN a.recruiter_id
                                            WHEN e.kind='CANCELLED' AND a.status='REJECTED' THEN a.applicant_id END
                    END
                WHERE i.id=? AND i.revision=? AND i.status=e.to_status
                  AND e.kind NOT IN ('EXPIRED','COMPLETED','NO_SHOW')
                  AND (i.status <> 'SCHEDULED' OR i.starts_at > statement_timestamp())
                  AND (i.status <> 'ACCEPTED' OR i.ends_at > statement_timestamp())
                  AND u.email_verified_at IS NOT NULL AND
                """ + InterviewAccess.VISIBLE, (rs,n) -> new Target(rs.getString(1),rs.getBoolean(2)),
                update.interviewId(),update.sequence()).stream().filter(target -> switch (update.recipient()) {
                    case APPLICANT -> !target.recruiter();
                    case RECRUITER -> target.recruiter();
                    case OTHER_PARTY -> true;
                }).findFirst().orElse(null);
    }

    private void failed() {
        failures.increment();
        log.warn("Interview email unavailable. Failure count={}", failures.sum());
    }

    public long failureCount() { return failures.sum(); }

    @PreDestroy
    void stop() {
        dispatcher.shutdownNow();
    }
}
