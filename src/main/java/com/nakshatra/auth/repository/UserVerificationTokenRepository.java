package com.nakshatra.auth.repository;

import com.nakshatra.auth.entity.UserVerificationToken;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Repository for {@link UserVerificationToken} persistence in {@code app.user_verification_tokens}.
 */
public interface UserVerificationTokenRepository extends JpaRepository<UserVerificationToken, UUID> {

    Optional<UserVerificationToken> findByTokenHash(String tokenHash);

    List<UserVerificationToken> findAllByUserIdAndUsedAtIsNull(UUID userId);
}
