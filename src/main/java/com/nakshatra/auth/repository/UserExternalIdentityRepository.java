package com.nakshatra.auth.repository;

import com.nakshatra.auth.entity.AuthProvider;
import com.nakshatra.auth.entity.UserExternalIdentity;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link UserExternalIdentity} persistence in {@code app.user_external_identities}.
 */
public interface UserExternalIdentityRepository extends JpaRepository<UserExternalIdentity, UUID> {

    @Query("select e from UserExternalIdentity e join fetch e.user where e.provider = :provider and e.providerSubject = :providerSubject")
    Optional<UserExternalIdentity> findByProviderAndProviderSubject(
            @Param("provider") AuthProvider provider,
            @Param("providerSubject") String providerSubject);

    boolean existsByUserIdAndProvider(UUID userId, AuthProvider provider);
}
