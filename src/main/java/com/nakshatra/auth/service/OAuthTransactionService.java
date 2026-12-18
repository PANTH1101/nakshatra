package com.nakshatra.auth.service;

import com.nakshatra.auth.entity.OAuthFlowType;
import com.nakshatra.auth.entity.OAuthTransaction;
import com.nakshatra.auth.entity.Role;
import com.nakshatra.auth.repository.OAuthTransactionRepository;
import com.nakshatra.common.exception.UnauthorizedException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages short-lived {@link OAuthTransaction} persistence and atomic single-use consumption
 * in its own committed transaction so consumed states cannot be rolled back by downstream errors.
 */
@Service
public class OAuthTransactionService {

    private static final String OAUTH_FAILED_MESSAGE = "Google authentication failed";

    private final OAuthTransactionRepository oauthTransactionRepository;

    public OAuthTransactionService(OAuthTransactionRepository oauthTransactionRepository) {
        this.oauthTransactionRepository = Objects.requireNonNull(
                oauthTransactionRepository, "oauthTransactionRepository must not be null");
    }

    @Transactional
    public void createTransaction(
            String rawState,
            String browserBindingToken,
            String codeVerifier,
            OAuthFlowType flowType,
            Role role,
            UUID linkUserId,
            Duration ttl) {
        var tx = new OAuthTransaction(
                TokenCodec.sha256Hex(rawState),
                TokenCodec.sha256Hex(browserBindingToken),
                codeVerifier,
                flowType,
                role,
                linkUserId,
                Instant.now().plus(ttl));
        oauthTransactionRepository.saveAndFlush(tx);
    }

    @Transactional
    public OAuthTransaction consumeTransaction(
            String rawState,
            String browserBindingToken,
            OAuthFlowType expectedFlowType,
            UUID expectedLinkUserId) {
        String stateHash = TokenCodec.sha256Hex(rawState);
        OAuthTransaction tx = oauthTransactionRepository.findByStateHashForUpdate(stateHash)
                .orElseThrow(() -> new UnauthorizedException(OAUTH_FAILED_MESSAGE));

        var now = Instant.now();
        if (tx.getUsedAt() != null
                || !tx.getExpiresAt().isAfter(now)
                || tx.getFlowType() != expectedFlowType
                || !Objects.equals(tx.getLinkUserId(), expectedLinkUserId)) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }

        byte[] expectedBinding = tx.getBindingHash().getBytes(StandardCharsets.UTF_8);
        byte[] actualBinding = TokenCodec.sha256Hex(browserBindingToken).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedBinding, actualBinding)) {
            throw new UnauthorizedException(OAUTH_FAILED_MESSAGE);
        }

        tx.setUsedAt(now);
        return oauthTransactionRepository.saveAndFlush(tx);
    }
}
