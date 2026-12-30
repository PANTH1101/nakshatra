package com.nakshatra.interview;

import static com.nakshatra.interview.entity.InterviewEvent.Kind.*;
import static org.assertj.core.api.Assertions.*;

import com.nakshatra.application.entity.ApplicationStatus;
import com.nakshatra.application.repository.ApplicationRepository.Scope;
import com.nakshatra.application.service.ApplicationService;
import com.nakshatra.interview.notification.InterviewMail;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

@TestPropertySource(properties={"app.interview.mail.enabled=true",
        "app.interview.mail.frontend-origin=https://portal.example.invalid"})
class InterviewMailTest extends InterviewDatabase {
    @Autowired ApplicationService applications;
    @Autowired com.nakshatra.application.retention.ApplicationPrivacyService privacy;
    @Autowired com.nakshatra.application.retention.ErasureRegister register;
    @Autowired InterviewMail notifications;
    @Autowired Capture capture;
    private ThreadPoolExecutor worker;

    @TestConfiguration
    static class LocalMail {
        @Bean(destroyMethod="close")
        Capture capture() throws IOException { return new Capture(); }

        @Bean @Primary
        JavaMailSenderImpl loopback(Capture sink) {
            var sender = new JavaMailSenderImpl();
            sender.setHost("127.0.0.1");
            sender.setPort(sink.server.getLocalPort());
            sender.getJavaMailProperties().put("mail.smtp.timeout","3000");
            return sender;
        }
    }

    /** Minimal loopback SMTP receiver. Reads the actual envelope and MIME wire data. */
    static class Capture implements AutoCloseable {
        final ServerSocket server;
        final Queue<MimeMessage> received = new ConcurrentLinkedQueue<>();
        final Thread thread;
        volatile boolean unavailable;
        volatile Exception error;

        Capture() throws IOException {
            server = new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"));
            thread = Thread.ofPlatform().daemon().start(this::serve);
        }

        private void serve() {
            while (!server.isClosed()) {
                try (var socket = server.accept();
                     var in = new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.US_ASCII));
                     var out = new PrintWriter(socket.getOutputStream(),true,StandardCharsets.US_ASCII)) {
                    socket.setSoTimeout(3000);
                    out.print(unavailable ? "421 unavailable\r\n" : "220 local\r\n");
                    out.flush();
                    if (unavailable) continue;
                    for (String line; (line=in.readLine())!=null;) {
                        if (line.equals("QUIT")) {
                            out.print("221 bye\r\n");
                            out.flush();
                            break;
                        }
                        if (line.equals("DATA")) {
                            out.print("354 send\r\n");
                            out.flush();
                            var body = new StringBuilder();
                            while ((line=in.readLine())!=null && !line.equals(".")) body.append(line).append("\r\n");
                            received.add(new MimeMessage(Session.getInstance(new Properties()),
                                    new ByteArrayInputStream(body.toString().getBytes(StandardCharsets.US_ASCII))));
                        }
                        out.print("250 OK\r\n");
                        out.flush();
                    }
                } catch (Exception failed) {
                    if (!server.isClosed()) error = failed;
                }
            }
        }

        public void close() throws IOException { server.close(); }
    }

    @BeforeEach
    void reset() {
        worker = (ThreadPoolExecutor)ReflectionTestUtils.getField(notifications,"dispatcher");
        capture.received.clear();
        capture.unavailable=false;
    }

    private void drain() throws Exception {
        worker.submit(() -> {}).get(8,TimeUnit.SECONDS);
        assertThat(capture.error).isNull();
    }

    private void delivered(UUID id,UUID subject,String role) throws Exception {
        drain();
        assertThat(capture.received).hasSize(1);
        var message = capture.received.remove();
        assertThat(message.getAllRecipients()).hasSize(1);
        assertThat(message.getAllRecipients()[0].toString()).isEqualTo(subject+"@example.invalid");
        assertThat(message.getSubject()).isEqualTo("Interview update from Nakshatra");
        assertThat(message.getContent().toString().replace("\r\n","\n").strip()).isEqualTo("Your interview has changed. Sign in to Nakshatra to review the latest details.\n\n"
                +"https://portal.example.invalid/"+role+"/interviews/"+id);
    }

    @Test
    void deliversOnlyAfterCommitAndNeverOnRollback() throws Exception {
        var p=pair();
        long before = worker.getTaskCount();
        tx.executeWithoutResult(txn -> {
            schedule(p,0);
            assertThat(worker.getTaskCount()).isEqualTo(before);
            txn.setRollbackOnly();
        });
        drain();
        assertThat(capture.received).isEmpty();
        var id=schedule(p,0);
        delivered(id,p.applicant(),"applicant");
        service.change(p.candidate(),id,0,ACCEPTED,null,null,null);
        delivered(id,p.recruiter(),"recruiter");
        service.change(p.candidate(),id,1,RESCHEDULE_REQUESTED,null,start.plusHours(2),"UTC");
        delivered(id,p.recruiter(),"recruiter");
        service.change(p.manager(),id,2,RESCHEDULE_DECLINED,null,null,null);
        delivered(id,p.applicant(),"applicant");
        service.change(p.manager(),id,3,RESCHEDULED,offer(60),null,null);
        delivered(id,p.applicant(),"applicant");
        service.change(p.candidate(),id,4,DECLINED,null,null,null);
        delivered(id,p.recruiter(),"recruiter");
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void bothCancellationDirections(boolean applicant) throws Exception {
        var p=pair();
        var id=schedule(p,0);
        delivered(id,p.applicant(),"applicant");
        service.change(p.candidate(),id,0,ACCEPTED,null,null,null);
        delivered(id,p.recruiter(),"recruiter");
        service.change(applicant?p.candidate():p.manager(),id,1,CANCELLED,null,null,null);
        delivered(id,applicant?p.recruiter():p.applicant(),applicant?"recruiter":"applicant");
    }

    @ParameterizedTest
    @ValueSource(booleans={true,false})
    void automaticCancellationOnlyGoesToRetainedCounterparty(boolean withdrawal) throws Exception {
        var p=pair();
        var id=schedule(p,0);
        delivered(id,p.applicant(),"applicant");
        applications.transition(withdrawal?new Scope(p.applicant(),null):new Scope(p.recruiter(),p.job()),
                p.application(),2,withdrawal?ApplicationStatus.WITHDRAWN:ApplicationStatus.REJECTED);
        delivered(id,withdrawal?p.recruiter():p.applicant(),withdrawal?"recruiter":"applicant");
    }

    private void pause(CountDownLatch release) {
        worker.execute(() -> {
            try { release.await(8,TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        });
    }

    @Test
    void dispatchRechecksStoredRevisionNotTheQueuedDecision() throws Exception {
        var p=pair();
        var latch = new CountDownLatch(1);
        pause(latch);
        UUID id;
        try {
            id=schedule(p,0);
            service.change(p.candidate(),id,0,ACCEPTED,null,null,null);
        } finally { latch.countDown(); }
        delivered(id,p.recruiter(),"recruiter");
    }

    @ParameterizedTest
    @ValueSource(strings={"email","suspended","cutoff","purged","role"})
    void revokedRecipientsAndUnlinkedDataStaySilent(String reason) throws Exception {
        var p=pair();
        var latch = new CountDownLatch(1);
        pause(latch);
        try {
            schedule(p,0);
            switch (reason) {
                case "email" -> db.update("UPDATE app.users SET email_verified_at=NULL WHERE id=?",p.applicant());
                case "suspended" -> db.update("UPDATE app.users SET status='SUSPENDED' WHERE id=?",p.recruiter());
                case "cutoff" -> db.update("UPDATE app.job_application_attachments SET purge_after=now() WHERE application_id=?",p.application());
                case "purged" -> db.update("DELETE FROM app.interviews WHERE application_id=?",p.application());
                case "role" -> db.update("DELETE FROM app.user_roles WHERE user_id=?",p.applicant());
            }
        } finally { latch.countDown(); }
        drain();
        assertThat(capture.received).isEmpty();
    }

    @Test
    void smtpOutageLeavesTheBookingIntact() throws Exception {
        capture.unavailable=true;
        long before=notifications.failureCount();
        var id=schedule(pair(),0);
        drain();
        assertThat(status(id)).isEqualTo("SCHEDULED");
        assertThat(notifications.failureCount()).isEqualTo(before+1);
        assertThat(capture.received).isEmpty();
    }

    @Test
    void saturatedDispatcherDropsUpdatesWithoutAffectingTheDecision() throws Exception {
        var latch = new CountDownLatch(1);
        long before=notifications.failureCount();
        pause(latch);
        try {
            while (worker.getQueue().remainingCapacity()>0) worker.execute(() -> {});
            assertThat(status(schedule(pair(),0))).isEqualTo("SCHEDULED");
            assertThat(notifications.failureCount()).isEqualTo(before+1);
        } finally { latch.countDown(); }
        var until = System.nanoTime()+TimeUnit.SECONDS.toNanos(4);
        while (worker.getQueue().remainingCapacity()==0 && System.nanoTime()<until) Thread.onSpinWait();
        drain();
        assertThat(capture.received).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings={"https://localhost","https://127.0.0.1","http://portal.example.invalid",
            "https://user@portal.example.invalid","https://example.invalid/path","https://example.invalid?token=x"})
    void invalidOriginsFailClosed(String origin) {
        assertThatThrownBy(() -> InterviewMail.trusted(origin)).isInstanceOf(IllegalArgumentException.class);
    }

    private void moveToPast(UUID id) {
        db.update("""
                UPDATE app.interviews SET starts_at=date_trunc('minute',now())-interval '2 hours',
                    ends_at=date_trunc('minute',now())-interval '75 minutes',
                    created_at=now()-interval '3 hours',updated_at=now()-interval '3 hours' WHERE id=?
                """,id);
    }

    @Test
    void expiryAndAttendanceDoNotGenerateMail() throws Exception {
        var p=pair();
        var first=schedule(p,0);
        delivered(first,p.applicant(),"applicant");
        moveToPast(first);
        var second=schedule(p,0);
        delivered(second,p.applicant(),"applicant");
        service.change(p.candidate(),second,0,ACCEPTED,null,null,null);
        delivered(second,p.recruiter(),"recruiter");
        moveToPast(second);
        service.change(p.manager(),second,1,COMPLETED,null,null,null);
        drain();
        assertThat(capture.received).isEmpty();
    }

    @Test
    void roleAndAccountRevocationAreNotTreatedAsAnAutomaticRejection() throws Exception {
        var p=pair();
        var id=schedule(p,0);
        delivered(id,p.applicant(),"applicant");
        var approval = new com.nakshatra.application.retention.ApplicationPrivacyService.Approval(UUID.randomUUID(),
                com.nakshatra.application.retention.ApplicationPrivacyService.Scope.ACCOUNT_DELETION,UUID.randomUUID(),UUID.randomUUID());
        privacy.revoke(p.applicant(),register.register(p.applicant(),approval));
        drain();
        assertThat(capture.received).isEmpty();
    }
}
