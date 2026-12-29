package dev.joaopdias.auronix.core.webauthn;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

public final class WebAuthnDtos {
    private WebAuthnDtos() { }

    public record ChallengeOptions(UUID challengeId, JsonNode options) { }
    public record VerificationRequest(@NotNull UUID challengeId, @NotNull JsonNode credential) { }
    public record CredentialSummary(UUID id, Instant createdAt, Instant lastUsedAt) {
        static CredentialSummary from(WebAuthnCredential credential) {
            return new CredentialSummary(credential.getId(), credential.getCreatedAt(), credential.getLastUsedAt());
        }
    }
    public record VerificationResult(String status, UUID requestId) { }
}
