package dev.joaopdias.auronix.core.webauthn.dto;

import java.time.Instant;
import java.util.UUID;

import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnCredential;

public record WebAuthnCredentialSummaryDto(UUID id, Instant createdAt, Instant lastUsedAt) {
    public static WebAuthnCredentialSummaryDto from(WebAuthnCredential credential) {
        return new WebAuthnCredentialSummaryDto(credential.getId(), credential.getCreatedAt(), credential.getLastUsedAt());
    }
}
