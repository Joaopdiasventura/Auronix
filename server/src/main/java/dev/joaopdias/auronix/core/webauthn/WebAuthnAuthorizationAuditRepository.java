package dev.joaopdias.auronix.core.webauthn;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WebAuthnAuthorizationAuditRepository extends JpaRepository<WebAuthnAuthorizationAudit, UUID> { }
