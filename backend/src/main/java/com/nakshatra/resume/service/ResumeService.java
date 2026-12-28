package com.nakshatra.resume.service;

import static com.nakshatra.resume.parsing.ResumeParsingTiming.Stage.STORAGE_READ_AND_VERIFY;

import com.nakshatra.common.exception.InvalidRequestException;
import com.nakshatra.resume.parsing.ResumeParsingTiming;
import com.nakshatra.common.exception.ResourceNotFoundException;
import com.nakshatra.resume.dto.ResumeMetadata;
import com.nakshatra.resume.dto.ResumeMetadata.Detail;
import com.nakshatra.resume.dto.ResumeMetadata.Version;
import com.nakshatra.resume.repository.ResumeRepository;
import com.nakshatra.resume.repository.ResumeRepository.StoredVersion;
import com.nakshatra.resume.service.ResumeUploadValidator.Upload;
import com.nakshatra.resume.storage.ResumeStorage;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.nakshatra.resume.storage.ResumeStorageEnabled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@ResumeStorageEnabled
public class ResumeService {
    private static final Logger log = LoggerFactory.getLogger(ResumeService.class);
    private final ResumeRepository resumes;
    private final ResumeStorage storage;
    private final TransactionTemplate transactions;

    public ResumeService(ResumeRepository resumes, ResumeStorage storage, PlatformTransactionManager manager) {
        this.resumes = resumes;
        this.storage = storage;
        this.transactions = new TransactionTemplate(manager);
    }

    public List<ResumeMetadata> list(UUID owner) {
        return resumes.list(owner);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail detail(UUID owner, UUID id) {
        return new Detail(owned(owner, id), resumes.versions(id).stream().map(StoredVersion::metadata).toList());
    }

    @Transactional
    public Detail create(UUID owner, String displayName, Upload upload) {
        String name = displayName == null ? upload.filename() : displayName.strip();
        if (name.isBlank() || name.length() > 200 || name.matches("(?s).*\\p{C}.*")) {
            throw new InvalidRequestException("Provide a valid resume display name of up to 200 characters");
        }
        lockApplicant(owner);
        UUID id = UUID.randomUUID();
        resumes.insert(owner, id, name);
        storeVersion(id, 1, upload);
        return detail(owner, id);
    }

    @Transactional
    public Version append(UUID owner, UUID id, Upload upload) {
        lockApplicant(owner);
        available(owner, id);
        return storeVersion(id, resumes.nextVersion(id), upload);
    }

    private Version storeVersion(UUID resumeId, int number, Upload upload) {
        UUID version = UUID.randomUUID();
        UUID key = UUID.randomUUID();
        try {
            storage.store(key.toString(), upload.bytes(), upload.contentType());
        } catch (IOException failure) {
            log.warn("Resume object write failed. Version ID {}, object key {}", version, key);
            throw new ResumeStorageException(failure);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        storage.delete(key.toString());
                    } catch (IOException failure) {
                        log.error("Could not remove an uncommitted resume object. Version ID {}, object key {}", version, key);
                    }
                }
            }
        });
        resumes.insertVersion(resumeId, version, number, key, upload, digest(upload.bytes()));
        return resumes.version(resumeId, version).orElseThrow().metadata();
    }

    @Transactional
    public void prefer(UUID owner, UUID id) {
        lockApplicant(owner);
        available(owner, id);
        resumes.prefer(owner, id);
    }

    public void delete(UUID owner, UUID id) {
        transactions.executeWithoutResult(status -> {
            lockApplicant(owner);
            var resume = owned(owner, id);
            if (!resume.deletionPending()) resumes.markForDeletion(id);
        });
        transactions.executeWithoutResult(status -> {
            lockApplicant(owner);
            if (resumes.find(owner, id).isEmpty()) return; // Concurrent delete finished.
            try {
                for (StoredVersion version : resumes.versions(id)) {
                    storage.delete(version.key());
                }
            } catch (IOException failure) {
                log.warn("Resume deletion can be retried. Resume ID {}", id);
                throw new ResumeStorageException(failure);
            }
            resumes.delete(id);
        });
    }

    public record Download(Version metadata, FileChannel content) implements AutoCloseable {
        @Override
        public void close() throws IOException {
            content.close();
        }
    }

    @Transactional
    public Download download(UUID owner, UUID id, UUID versionId) {
        lockApplicant(owner);
        available(owner, id);
        var version = resumes.version(id, versionId)
                .orElseThrow(() -> new ResourceNotFoundException("Resume version not found"));
        try {
            FileChannel content;
            long started = System.nanoTime();
            try {
                content = verifiedCopy(version);
            } finally {
                ResumeParsingTiming.record(STORAGE_READ_AND_VERIFY, started);
            }
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        try {
                            content.close();
                        } catch (IOException failure) {
                            log.warn("Could not close a staged resume download. Version ID {}", versionId);
                        }
                    }
                }
            });
            return new Download(version.metadata(), content);
        } catch (IOException failure) {
            log.warn("Could not read stored resume version. Version ID {}", versionId);
            throw new ResumeStorageException(failure);
        }
    }

    // Keep size and checksum failures detectable before sending HTTP headers.
    public FileChannel verifiedCopy(StoredVersion version) throws IOException {
        return verifiedCopy(version, () -> storage.open(version.key()));
    }

    public FileChannel verifiedApplicationSource(StoredVersion version, boolean fresh, java.time.Duration remaining)
            throws IOException {
        return verifiedCopy(version, () -> storage.openApplicationSource(version.key(), fresh, remaining));
    }

    @FunctionalInterface
    private interface SourceStream {
        java.io.InputStream open() throws IOException;
    }

    private FileChannel verifiedCopy(StoredVersion version, SourceStream source) throws IOException {
        var path = Files.createTempFile("nakshatra-resume-", ".download");
        FileChannel staged = null;
        try {
            staged = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE,
                    StandardOpenOption.DELETE_ON_CLOSE);
            var digest = sha256();
            try (var object = source.open();
                    var checked = new java.security.DigestInputStream(object, digest)) {
                long size = version.metadata().sizeBytes();
                long copied = 0;
                byte[] buffer = new byte[8192];
                var output = Channels.newOutputStream(staged);
                while (copied < size) {
                    int read = checked.read(buffer, 0, (int) Math.min(size - copied, buffer.length));
                    if (read == -1) break;
                    output.write(buffer, 0, read);
                    copied += read;
                }
                if (copied != size || checked.read() != -1) throw new IOException("Resume size mismatch");
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(version.metadata().sha256())) {
                throw new IOException("Resume checksum mismatch");
            }
            staged.position(0);
            return staged;
        } catch (IOException | RuntimeException failure) {
            try {
                if (staged == null) Files.deleteIfExists(path);
                else staged.close();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private ResumeMetadata owned(UUID owner, UUID id) {
        return resumes.find(owner, id).orElseThrow(() -> new ResourceNotFoundException("Resume not found"));
    }

    private void available(UUID owner, UUID id) {
        if (owned(owner, id).deletionPending()) {
            throw new ResourceNotFoundException("Resume is pending deletion");
        }
    }

    private void lockApplicant(UUID owner) {
        if (!resumes.lockApplicant(owner)) throw new ResourceNotFoundException("Applicant profile has not been initialized");
    }

    private static String digest(byte[] bytes) {
        return HexFormat.of().formatHex(sha256().digest(bytes));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }
}
