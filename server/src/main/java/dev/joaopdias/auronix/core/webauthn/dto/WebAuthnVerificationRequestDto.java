package dev.joaopdias.auronix.core.webauthn.dto;

import java.util.UUID;

import tools.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotNull;

public record WebAuthnVerificationRequestDto(@NotNull UUID challengeId, @NotNull JsonNode credential) { }
