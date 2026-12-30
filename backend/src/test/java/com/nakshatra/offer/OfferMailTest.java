package com.nakshatra.offer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.nakshatra.auth.SmtpCapture;
import com.nakshatra.offer.dto.OfferRequest.Issue;
import com.nakshatra.offer.dto.OfferRequest.Replacement;
import com.nakshatra.offer.dto.OfferRequest.Revision;
import com.nakshatra.offer.notification.OfferMail;
import com.nakshatra.offer.service.OfferService;
import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DirtiesContext
@ActiveProfiles("test")
@SpringBootTest(properties={"app.offer.mail.enabled=true","app.offer.mail.frontend-origin=https://portal.example.invalid"})
class OfferMailTest {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",pg::getJdbcUrl);
        registry.add("spring.datasource.username",pg::getUsername);
        registry.add("spring.datasource.password",pg::getPassword);
    }

    @TestConfiguration
    static class LocalMail {
        @Bean(destroyMethod="close")
        SmtpCapture capture() throws IOException { return new SmtpCapture(); }

        @Bean @Primary
        JavaMailSenderImpl loopback(SmtpCapture sink) {
            var sender = new JavaMailSenderImpl();
            sender.setHost("127.0.0.1");
            sender.setPort(sink.port());
            sender.getJavaMailProperties().put("mail.smtp.timeout","3000");
            return sender;
        }
    }

    @Autowired OfferMail notices;
    @Autowired SmtpCapture capture;
    @Autowired OfferService offers;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate db;
    private ThreadPoolExecutor worker;
    private static final Issue ISSUE = new Issue(2,OfferIntegrationTest.TERMS,null);

    @BeforeEach
    void reset() {
        capture.received.clear();
        capture.unavailable=false;
        worker=(ThreadPoolExecutor) ReflectionTestUtils.getField(notices,"dispatcher");
    }

    private void drain() throws Exception {
        worker.submit(() -> {}).get(8,TimeUnit.SECONDS);
        assertThat(capture.error).isNull();
    }

    private void delivered(UUID recipient, UUID id, String role) throws Exception {
        drain();
        assertThat(capture.received).hasSize(1);
        var message = capture.received.remove();
        assertThat(message.getAllRecipients()).hasSize(1);
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(recipient+"@example.invalid");
        assertThat(message.getContent().toString()).contains("https://portal.example.invalid/"+role+"/offers/"+id)
                .doesNotContain("7500","Private terms","Candidate","Surat");
    }

    @Test
    void actualLoopbackSmtpReceivesGenericPrivateLinksAfterCommit() throws Exception {
        var p = OfferFixture.parent(db);
        var issued = tx.execute(state -> {
            var offer = offers.issue(p.recruiter(),p.job(),p.application(),ISSUE);
            assertThat(capture.received).isEmpty();
            return offer;
        });
        delivered(p.applicant(),issued.summary().id(),"applicant");
        offers.respond(p.applicant(),issued.summary().id(),new Revision(0,2),true);
        delivered(p.recruiter(),issued.summary().id(),"recruiter");
    }

    @Test
    void rollbackReplacementSupersessionAndSmtpFailureAreIsolated() throws Exception {
        var p = OfferFixture.parent(db);
        assertThatThrownBy(() -> tx.executeWithoutResult(state -> {
            offers.issue(p.recruiter(),p.job(),p.application(),ISSUE);
            throw new IllegalStateException("synthetic rollback");
        })).isInstanceOf(IllegalStateException.class);
        drain();
        assertThat(capture.received).isEmpty();

        var gate = new CountDownLatch(1);
        worker.submit(() -> {
            if (!gate.await(8,TimeUnit.SECONDS)) throw new IllegalStateException("mail test gate");
            return null;
        });
        UUID replacement;
        try {
            UUID first = offers.issue(p.recruiter(),p.job(),p.application(),ISSUE).summary().id();
            replacement = offers.replace(p.recruiter(),first,new Replacement(new Revision(0,2),
                    OfferIntegrationTest.TERMS,null)).summary().id();
        } finally {
            gate.countDown();
        }
        delivered(p.applicant(),replacement,"applicant");

        capture.unavailable=true;
        offers.respond(p.applicant(),replacement,new Revision(0,2),true);
        drain();
        assertThat(capture.received).isEmpty();
        assertThat(db.queryForObject("SELECT status FROM app.job_applications WHERE id=?",String.class,p.application()))
                .isEqualTo("HIRED");
    }
}
