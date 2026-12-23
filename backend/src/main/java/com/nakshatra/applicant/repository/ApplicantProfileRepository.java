package com.nakshatra.applicant.repository;

import com.nakshatra.applicant.entity.ApplicantProfile;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ApplicantProfileRepository extends Repository<ApplicantProfile, UUID> {
    Optional<ApplicantProfile> findById(UUID userId);

    @Modifying
    @Query(value = "INSERT INTO app.applicant_profiles (user_id) VALUES (?1) ON CONFLICT (user_id) DO NOTHING",
            nativeQuery = true)
    void initialize(UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ApplicantProfile p where p.userId = ?1")
    Optional<ApplicantProfile> findForUpdate(UUID userId);
}
