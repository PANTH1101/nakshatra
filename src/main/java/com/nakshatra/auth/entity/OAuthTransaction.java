package com.nakshatra.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Short-lived server-side OAuth2 PKCE and state transaction mapped to {@code app.oauth_transactions}.
 */
@Entity
@Table(name = "oauth_transactions", schema = "app")
public class OAuthTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "state_hash", nullable = false, unique = true, length = 64, updatable = false)
    private String stateHash;

    @Column(name = "binding_hash", nullable = false, length = 64, updatable = false)
    private String bindingHash;

    @Column(name = "code_verifier", nullable = false, length = 128, updatable = false)
    private String codeVerifier;

    @Enumerated(EnumType.STRING)
    @Column(name = "flow_type", nullable = false, length = 20, updatable = false)
    private OAuthFlowType flowType;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", length = 50, updatable = false)
    private Role role;

    @Column(name = "link_user_id", updatable = false)
    private UUID linkUserId;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "used_at")
    private Instant usedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected OAuthTransaction() {
    }

    public OAuthTransaction(
            String stateHash,
            String bindingHash,
            String codeVerifier,
            OAuthFlowType flowType,
            Role role,
            UUID linkUserId,
            Instant expiresAt) {
        this.stateHash = Objects.requireNonNull(stateHash, "stateHash must not be null");
        this.bindingHash = Objects.requireNonNull(bindingHash, "bindingHash must not be null");
        this.codeVerifier = Objects.requireNonNull(codeVerifier, "codeVerifier must not be null");
        this.flowType = Objects.requireNonNull(flowType, "flowType must not be null");
        this.role = role;
        this.linkUserId = linkUserId;
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    @PrePersist
    void onCreate() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public String getStateHash() {
        return stateHash;
    }

    public String getBindingHash() {
        return bindingHash;
    }

    public String getCodeVerifier() {
        return codeVerifier;
    }

    public OAuthFlowType getFlowType() {
        return flowType;
    }

    public Role getRole() {
        return role;
    }

    public UUID getLinkUserId() {
        return linkUserId;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Instant getUsedAt() {
        return usedAt;
    }

    public void setUsedAt(Instant usedAt) {
        this.usedAt = usedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof OAuthTransaction that)) {
            return false;
        }
        return id != null && Objects.equals(id, that.getId());
    }

    @Override
    public int hashCode() {
        return getClass().hashCode();
    }

    @Override
    public String toString() {
        return "OAuthTransaction{"
                + "id=" + id
                + ", flowType=" + flowType
                + ", role=" + role
                + ", expiresAt=" + expiresAt
                + ", usedAt=" + usedAt
                + '}';
    }
}
