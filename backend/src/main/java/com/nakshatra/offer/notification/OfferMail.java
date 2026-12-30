package com.nakshatra.offer.notification;

import com.nakshatra.application.service.InterviewAccess;
import com.nakshatra.auth.service.EmailService;
import com.nakshatra.auth.service.NotificationOrigin;
import jakarta.annotation.PreDestroy;
import java.net.URI;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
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
@ConditionalOnProperty(name = "app.offer.mail.enabled", havingValue = "true")
public class OfferMail {
    private static final Logger log = LoggerFactory.getLogger(OfferMail.class);
    private final JdbcTemplate db;
    private final EmailService mail;
    private final URI origin;
    private final TransactionTemplate reads;
    private final ThreadPoolExecutor dispatcher = new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64),Thread.ofPlatform().name("offer-notice-",0).factory());

    public OfferMail(JdbcTemplate db, EmailService mail, PlatformTransactionManager transactions,
                     @Value("${app.offer.mail.frontend-origin:}") String origin) {
        this.db = db;
        this.mail = mail;
        this.origin = NotificationOrigin.trusted(origin,"offer");
        this.reads = new TransactionTemplate(transactions);
        reads.setReadOnly(true);
        reads.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        dispatcher.allowCoreThreadTimeOut(true);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void committed(OfferUpdate update) {
        try {
            dispatcher.execute(() -> send(update));
        } catch (RuntimeException unavailable) {
            log.warn("Offer notification queue unavailable");
        }
    }

    private void send(OfferUpdate update) {
        try {
            String email = reads.execute(tx -> recipient(update));
            if (email != null) {
                String role = update.sendToRecruiter() ? "recruiter" : "applicant";
                mail.sendOfferUpdate(email,origin.resolve("/" + role + "/offers/" + update.id()));
            }
        } catch (RuntimeException unavailable) {
            log.warn("Offer notification dispatch unavailable");
        }
    }

    private String recipient(OfferUpdate update) {
        return db.query("""
                SELECT u.email FROM app.offers o JOIN app.application_access a ON a.id=o.application_id
                JOIN app.users u ON u.id=CASE WHEN ? THEN a.recruiter_id ELSE a.applicant_id END
                WHERE o.id=? AND o.revision=? AND o.status=?
                  AND (o.status<>'PENDING' OR (o.expires_at>statement_timestamp() AND a.status='SHORTLISTED'))
                  AND NOT EXISTS (SELECT FROM app.offers newer WHERE newer.application_id=o.application_id
                      AND (newer.issued_at,newer.id)>(o.issued_at,o.id))
                  AND
                """ + InterviewAccess.VISIBLE,(r,n) -> r.getString(1),update.sendToRecruiter(),update.id(),
                update.revision(),update.status().name()).stream().findFirst().orElse(null);
    }

    @PreDestroy
    public void close() { dispatcher.shutdownNow(); }
}
