package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnAuthorizationAudit;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WebAuthnAuthorizationAuditRepository extends JpaRepository<WebAuthnAuthorizationAudit, UUID> { }
