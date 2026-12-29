package dev.joaopdias.auronix.core.webauthn.entities;

import dev.joaopdias.auronix.core.webauthn.enums.WebAuthnChallengePurpose;

import java.time.Instant;
import java.util.UUID;

import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.user.entities.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "webauthn_challenges")
@Getter
@Setter
@NoArgsConstructor
public class WebAuthnChallenge {
    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private WebAuthnChallengePurpose purpose;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "request_id")
    private FraudTransferRequest request;

    @Column(name = "transfer_fingerprint", columnDefinition = "bytea")
    private byte[] transferFingerprint;

    @Column(nullable = false, columnDefinition = "bytea")
    private byte[] challenge;

    @Column(name = "request_options_json", nullable = false, columnDefinition = "text")
    private String requestOptionsJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "consumed_at")
    private Instant consumedAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
