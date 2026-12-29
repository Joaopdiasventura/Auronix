package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnChallenge;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WebAuthnChallengeRepository extends JpaRepository<WebAuthnChallenge, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select challenge from WebAuthnChallenge challenge where challenge.id = :id")
    Optional<WebAuthnChallenge> findForUpdate(@Param("id") UUID id);
}
