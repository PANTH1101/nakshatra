package com.nakshatra.application.retention;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.nakshatra.application.retention.ApplicationPrivacyService.Approval;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Internal handoff from the restricted register, never an HTTP or product-role operation.
 * The register authenticates the operators and checks the independent approval before issuance.
 */
@Service
public class ErasureRegister {
    private static final int VERSION = 1;
    private static final int LENGTH = 32;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate db;

    public ErasureRegister(JdbcTemplate db) {
        this.db = db;
    }

    public record Instruction(Approval approval, @JsonIgnore byte[] proof) {
        public Instruction {
            Objects.requireNonNull(approval);
            if (proof == null || proof.length != LENGTH) throw conflict();
            proof = proof.clone();
        }

        @Override public byte[] proof() { return proof.clone(); }
        @Override public String toString() { return "Restricted erasure instruction"; }
    }

    // Commit the independently supplied subject before any attempt to execute the operation.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Instruction register(UUID approvedSubject, Approval approval) {
        Objects.requireNonNull(approvedSubject);
        Objects.requireNonNull(approval);
        byte[] key = new byte[LENGTH];
        RANDOM.nextBytes(key);
        byte[] tag = sign(key, approvedSubject, approval);
        try {
            int created = db.update("""
                    INSERT INTO app.application_erasure_verification(request_id,format_version,operation_key,proof)
                    SELECT ?,?,?,? WHERE NOT EXISTS (
                        SELECT FROM app.application_erasure_receipts WHERE request_id=?)
                    ON CONFLICT DO NOTHING
                    """, approval.requestId(), VERSION, key, tag, approval.requestId());
            if (created == 1) {
                // An INSERT waiting on a retiring row can have an older statement snapshot.
                if (Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS(SELECT FROM app.application_erasure_receipts WHERE request_id=?)
                        """, Boolean.class, approval.requestId()))) throw conflict();
                return new Instruction(approval, tag);
            }
            // Re-registration after a lost issue response is safe only for an exact match.
            return checked(approvedSubject, approval, null, true);
        } finally {
            Arrays.fill(key, (byte) 0);
            Arrays.fill(tag, (byte) 0);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Approval authenticate(UUID account, Instruction instruction) {
        if (account == null || instruction == null) throw conflict();
        checked(account, instruction.approval(), instruction.proof(), false);
        return instruction.approval();
    }

    static boolean withinWindow(java.time.Instant observed, java.time.Instant deadline) {
        return deadline == null || observed.isBefore(deadline);
    }

    private Instruction checked(UUID account, Approval approval, byte[] presented, boolean issuing) {
        // Serialize erasure, recovery, replay, retirement and completion for this UUID.
        if (db.queryForList("""
                SELECT request_id FROM app.application_erasure_verification WHERE request_id=? FOR UPDATE
                """, approval.requestId()).isEmpty()) throw conflict();
        return db.query("""
                SELECT operation_key, proof, format_version, expires_at,clock_timestamp() AS observed
                FROM app.application_erasure_verification WHERE request_id=?
                """, rs -> {
            if (!rs.next() || rs.getInt("format_version") != VERSION) throw conflict();
            var deadline = rs.getTimestamp("expires_at");
            if (!withinWindow(rs.getTimestamp("observed").toInstant(), deadline == null ? null : deadline.toInstant())
                    || (issuing && deadline != null)) throw conflict();
            byte[] key = rs.getBytes("operation_key");
            byte[] stored = rs.getBytes("proof");
            byte[] expected = sign(key, account, approval);
            try {
                boolean correct = MessageDigest.isEqual(expected, stored);
                if (!issuing) correct &= MessageDigest.isEqual(expected, presented);
                if (!correct) throw conflict();
                return new Instruction(approval, expected);
            } finally {
                Arrays.fill(key, (byte) 0);
                Arrays.fill(stored, (byte) 0);
                Arrays.fill(expected, (byte) 0);
            }
        }, approval.requestId());
    }

    private static byte[] sign(byte[] key, UUID subject, Approval approval) {
        byte[] domain = "Nakshatra/application/erasure".getBytes(StandardCharsets.US_ASCII);
        byte[] scope = approval.scope().name().getBytes(StandardCharsets.US_ASCII);
        // Fixed domain, big-endian version, four fixed-width UUIDs, length-prefixed stable scope name.
        var input = ByteBuffer.allocate(domain.length + 4 + 4 * 16 + 4 + scope.length);
        input.put(domain).putInt(VERSION);
        for (var id : new UUID[]{subject, approval.requestId(), approval.approvedBy(), approval.executedBy()}) {
            input.putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits());
        }
        input.putInt(scope.length).put(scope);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input.array());
        } catch (GeneralSecurityException unavailable) {
            throw new IllegalStateException("Erasure verification unavailable");
        } finally {
            Arrays.fill(input.array(), (byte) 0);
        }
    }

    static IllegalArgumentException conflict() {
        return new IllegalArgumentException("Approval conflict or verification unavailable");
    }

    public static int retireExpired(JdbcTemplate db) {
        return db.update("""
                WITH expired AS (
                    SELECT request_id FROM app.application_erasure_verification
                    WHERE expires_at <= statement_timestamp()
                    ORDER BY expires_at,request_id LIMIT 100 FOR UPDATE SKIP LOCKED
                )
                DELETE FROM app.application_erasure_verification WHERE request_id IN (SELECT request_id FROM expired)
                """);
    }
}
