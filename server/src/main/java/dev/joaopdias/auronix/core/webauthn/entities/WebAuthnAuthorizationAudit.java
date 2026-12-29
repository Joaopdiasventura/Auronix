package dev.joaopdias.auronix.core.webauthn.entities;

import java.time.Instant;
import java.util.UUID;

import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.user.entities.User;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "webauthn_authorization_audit")
@Getter
@Setter
@NoArgsConstructor
public class WebAuthnAuthorizationAudit {
    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "request_id", nullable = false)
    private FraudTransferRequest request;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payer_user_id", nullable = false)
    private User payerUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "credential_id", nullable = false)
    private WebAuthnCredential credential;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "challenge_id", nullable = false, unique = true)
    private WebAuthnChallenge challenge;

    @Column(name = "transfer_fingerprint", nullable = false, columnDefinition = "bytea")
    private byte[] transferFingerprint;

    @Column(name = "authorization_reason", nullable = false, length = 80)
    private String authorizationReason;

    @Column(name = "authorized_at", nullable = false)
    private Instant authorizedAt;
}
