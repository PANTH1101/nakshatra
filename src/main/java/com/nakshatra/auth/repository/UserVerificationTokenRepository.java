package com.nakshatra.auth.repository;

import com.nakshatra.auth.entity.UserVerificationToken;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link UserVerificationToken} persistence in {@code app.user_verification_tokens}.
 */
public interface UserVerificationTokenRepository extends JpaRepository<UserVerificationToken, UUID> {

    Optional<UserVerificationToken> findByTokenHash(String tokenHash);

    @Query("select t.user.id from UserVerificationToken t where t.tokenHash = :tokenHash")
    Optional<UUID> findUserIdByTokenHash(@Param("tokenHash") String tokenHash);

    List<UserVerificationToken> findAllByUserIdAndUsedAtIsNull(UUID userId);
}
