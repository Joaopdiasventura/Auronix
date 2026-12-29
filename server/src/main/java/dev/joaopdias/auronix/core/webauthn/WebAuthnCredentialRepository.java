package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnCredential;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WebAuthnCredentialRepository extends JpaRepository<WebAuthnCredential, UUID> {
    List<WebAuthnCredential> findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(UUID userId);

    Optional<WebAuthnCredential> findByCredentialIdAndUser_IdAndRevokedAtIsNull(byte[] credentialId, UUID userId);

    List<WebAuthnCredential> findByCredentialId(byte[] credentialId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select credential from WebAuthnCredential credential where credential.credentialId = :credentialId " +
        "and credential.user.id = :userId and credential.revokedAt is null")
    Optional<WebAuthnCredential> findActiveForUpdate(
        @Param("credentialId") byte[] credentialId,
        @Param("userId") UUID userId
    );

    Optional<WebAuthnCredential> findByIdAndUser_IdAndRevokedAtIsNull(UUID id, UUID userId);
}
