package com.nakshatra.resume.repository;

import com.nakshatra.resume.dto.ResumeMetadata;
import com.nakshatra.resume.dto.ResumeMetadata.Version;
import com.nakshatra.resume.service.ResumeUploadValidator.Upload;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ResumeRepository {
    private final JdbcTemplate jdbc;

    public ResumeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(ResultSet row, String field) throws SQLException {
        return row.getObject(field, OffsetDateTime.class).toInstant();
    }

    private static ResumeMetadata metadata(ResultSet row, int index) throws SQLException {
        return new ResumeMetadata(row.getObject("id", UUID.class), row.getString("display_name"),
                row.getBoolean("preferred"), row.getBoolean("deletion_pending"),
                instant(row, "created_at"), instant(row, "updated_at"));
    }

    public record StoredVersion(Version metadata, String key) {}

    private static StoredVersion version(ResultSet row, int index) throws SQLException {
        return new StoredVersion(new Version(row.getObject("id", UUID.class), row.getInt("version_number"),
                row.getString("original_filename"), row.getString("content_type"), row.getLong("size_bytes"),
                row.getString("sha256"), instant(row, "uploaded_at")), row.getString("object_key"));
    }

    public List<ResumeMetadata> list(UUID owner) {
        return jdbc.query("SELECT * FROM app.resumes WHERE applicant_id = ? ORDER BY created_at DESC, id",
                ResumeRepository::metadata, owner);
    }

    public boolean lockApplicant(UUID owner) {
        return !jdbc.queryForList("SELECT user_id FROM app.applicant_profiles WHERE user_id = ? FOR UPDATE", owner)
                .isEmpty();
    }

    public Optional<ResumeMetadata> find(UUID owner, UUID id) {
        return jdbc.query("SELECT * FROM app.resumes WHERE applicant_id = ? AND id = ?",
                ResumeRepository::metadata, owner, id).stream().findFirst();
    }

    public List<StoredVersion> versions(UUID resumeId) {
        return jdbc.query("SELECT * FROM app.resume_versions WHERE resume_id = ? ORDER BY version_number DESC",
                ResumeRepository::version, resumeId);
    }

    public Optional<StoredVersion> version(UUID resumeId, UUID versionId) {
        return jdbc.query("SELECT * FROM app.resume_versions WHERE resume_id = ? AND id = ?",
                ResumeRepository::version, resumeId, versionId).stream().findFirst();
    }

    public void insert(UUID owner, UUID id, String name) {
        jdbc.update("INSERT INTO app.resumes (applicant_id, id, display_name) VALUES (?, ?, ?)", owner, id, name);
    }

    public int nextVersion(UUID resumeId) {
        return jdbc.queryForObject("SELECT coalesce(max(version_number), 0) + 1 FROM app.resume_versions WHERE resume_id = ?",
                Integer.class, resumeId);
    }

    public void insertVersion(UUID resumeId, UUID versionId, int number, UUID key, Upload upload, String sha256) {
        jdbc.update("""
                INSERT INTO app.resume_versions
                    (resume_id, id, version_number, object_key, original_filename, content_type, size_bytes, sha256)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, resumeId, versionId, number, key, upload.filename(), upload.contentType(), upload.bytes().length, sha256);
        jdbc.update("UPDATE app.resumes SET updated_at = now() WHERE id = ?", resumeId);
    }

    public void prefer(UUID owner, UUID id) {
        jdbc.update("UPDATE app.resumes SET preferred = false, updated_at = now() WHERE applicant_id = ? AND preferred AND id <> ?",
                owner, id);
        jdbc.update("UPDATE app.resumes SET preferred = true, updated_at = now() WHERE id = ? AND NOT preferred", id);
    }

    public void markForDeletion(UUID id) {
        jdbc.update("UPDATE app.resumes SET deletion_pending = true, preferred = false, updated_at = now() WHERE id = ?", id);
    }

    public void delete(UUID id) {
        jdbc.update("DELETE FROM app.resumes WHERE id = ?", id);
    }
}
