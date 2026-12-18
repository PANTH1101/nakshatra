package com.nakshatra.auth.repository;

import com.nakshatra.auth.entity.OAuthTransaction;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link OAuthTransaction} persistence in {@code app.oauth_transactions}.
 */
public interface OAuthTransactionRepository extends JpaRepository<OAuthTransaction, UUID> {

    Optional<OAuthTransaction> findByStateHash(String stateHash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from OAuthTransaction t where t.stateHash = :stateHash")
    Optional<OAuthTransaction> findByStateHashForUpdate(@Param("stateHash") String stateHash);
}
