package com.nakshatra.application.storage;

import com.nakshatra.application.repository.ApplicationRepository.PrivateFile;
import com.nakshatra.resume.dto.ResumeMetadata.Version;
import com.nakshatra.resume.repository.ResumeRepository.StoredVersion;
import com.nakshatra.resume.service.ResumeService;
import com.nakshatra.resume.service.ResumeService.Download;
import com.nakshatra.resume.service.ResumeStorageException;
import com.nakshatra.resume.storage.ResumeStorage;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.time.Duration;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;

@Component
@ResumeStorageEnabled
public class ApplicationFiles {
    private final ResumeStorage storage;
    private final ResumeService verifier;
    private final JdbcTemplate db;
    private final long maxBytes;

    public ApplicationFiles(ResumeStorage storage, ResumeService verifier, JdbcTemplate db,
                            @Value("${spring.servlet.multipart.max-file-size}") DataSize maximum) {
        this.storage = storage;
        this.db = db;
        this.verifier = verifier;
        this.maxBytes = maximum.toBytes();
    }

    private void checkMetadata(Version meta) throws IOException {
        if (meta.sizeBytes() < 1 || meta.sizeBytes() > maxBytes || meta.sizeBytes() >= Integer.MAX_VALUE
                || !("application/pdf".equals(meta.contentType())
                || "application/vnd.openxmlformats-officedocument.wordprocessingml.document".equals(meta.contentType()))) {
            throw new IOException("Invalid attachment metadata");
        }
    }

    private Download verified(StoredVersion file) throws IOException {
        checkMetadata(file.metadata());
        return new Download(file.metadata(), verifier.verifiedCopy(file));
    }

    private static Duration remaining(long started) throws IOException {
        long nanos = Duration.ofMinutes(5).toNanos() - (System.nanoTime() - started);
        if (nanos <= 0 || Thread.currentThread().isInterrupted()) throw new IOException("Write window unavailable");
        return Duration.ofNanos(nanos);
    }

    private FileChannel verifiedSource(StoredVersion source, UUID key, long started,
            BooleanSupplier stillSelected) throws IOException {
        checkMetadata(source.metadata());
        if (source.metadata().sha256() == null || !source.metadata().sha256().matches("[0-9a-f]{64}")) {
            throw new IOException("Invalid source digest");
        }
        try {
            return verifier.verifiedApplicationSource(source, false, remaining(started));
        } catch (ResumeStorage.SourceHeaderEof failure) {
            remaining(started);
            if (!stillSelected.getAsBoolean() || !Boolean.TRUE.equals(db.queryForObject("""
                    SELECT EXISTS (SELECT FROM app.job_application_upload_staging
                        WHERE object_key=? AND owner_id IS NOT NULL AND write_state='RESERVED'
                          AND created_at + interval '5 minutes' > clock_timestamp()
                          AND expires_at > clock_timestamp())
                    """, Boolean.class, key))) throw failure;
            return verifier.verifiedApplicationSource(source, true, remaining(started));
        }
    }

    @Transactional(propagation = Propagation.NEVER)
    public void copy(StoredVersion source, UUID key, long started, BooleanSupplier stillSelected) {
        var target = new StoredVersion(source.metadata(), ResumeStorage.applicationKey(key));
        try {
            byte[] bytes;
            try (var channel = verifiedSource(source, key, started, stillSelected)) {
                bytes = Channels.newInputStream(channel).readNBytes(Math.toIntExact(source.metadata().sizeBytes()));
            }
            // Admit once before transport. A timeout bounds an attempt, never the lifetime of a writer.
            remaining(started);
            // Autocommit is intentional. A crash after admission must leave a durable uncertain writer.
            if (db.update("""
                    UPDATE app.job_application_upload_staging SET write_state='WRITING'
                    WHERE object_key=? AND owner_id IS NOT NULL AND write_state='RESERVED'
                      AND created_at + interval '5 minutes' > clock_timestamp()
                      AND expires_at > clock_timestamp()
                    """, key) != 1 || System.nanoTime() - started >= Duration.ofMinutes(5).toNanos()
                    || Thread.currentThread().isInterrupted()) {
                throw new IOException("Write admission refused");
            }
            storage.store(target.key(), bytes, source.metadata().contentType());
            if (!storage.acknowledgesSingleWrite()) throw new IOException("Write outcome uncertain");
            // Only a normal, non-replayed provider acknowledgement can settle the admitted writer.
            if (db.update("""
                    UPDATE app.job_application_upload_staging SET write_state='ACKNOWLEDGED'
                    WHERE object_key=? AND write_state='WRITING'
                    """, key) != 1) {
                // The grace period ended during I/O. Keep cleanup ownership, never restore admission.
                db.update("""
                        WITH acknowledged AS (
                            DELETE FROM app.job_application_unsettled_writes
                            WHERE object_key=? AND settled_at IS NULL RETURNING *
                        )
                        INSERT INTO app.job_application_upload_staging
                            (object_key,erasure_id,cleanup_group,write_state,created_at,expires_at,failures,failed_since)
                        SELECT object_key,erasure_id,cleanup_group,'ACKNOWLEDGED',due_since-interval '1 second',
                               due_since,failures,failed_since FROM acknowledged
                    """, key);
                throw new IOException("Writer returned after reservation retirement");
            }
            try (var copy = verified(target)) {
                // The same verifier checks length and SHA-256 before returning the staged file.
            }
        } catch (IOException | RuntimeException failure) {
            throw new ResumeStorageException(failure);
        }
    }

    public Download download(PrivateFile file) {
        var version = new Version(null, file.versionNumber(), file.filename(), file.type(), file.size(), file.hash(), null);
        try {
            return verified(new StoredVersion(version, ResumeStorage.applicationKey(file.key())));
        } catch (IOException | RuntimeException failure) {
            throw new ResumeStorageException(failure);
        }
    }
}
