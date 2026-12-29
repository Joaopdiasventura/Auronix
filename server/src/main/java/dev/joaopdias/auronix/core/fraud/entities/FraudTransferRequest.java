package dev.joaopdias.auronix.core.fraud.entities;

import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;

import java.time.Instant;
import java.util.UUID;

import dev.joaopdias.auronix.core.user.entities.User;
import dev.joaopdias.auronix.core.account.entities.Account;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "fraud_transfer_requests")
@Getter
@Setter
@NoArgsConstructor
public class FraudTransferRequest {
    @Id
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payer_user_id", nullable = false)
    private User payerUser;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payer_account_id", nullable = false)
    private Account payerAccount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "payee_account_id", nullable = false)
    private Account payeeAccount;

    @Column(nullable = false)
    private long amount;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private FraudTransferStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "model_version", length = 160)
    private String modelVersion;

    @Column(name = "fraud_score")
    private Double fraudScore;

    @Column(name = "review_threshold")
    private Double reviewThreshold;

    @Column(name = "reason_codes", nullable = false, columnDefinition = "text")
    private String reasonCodes = "[]";

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }
}
