package dev.joaopdias.auronix.core.webauthn.dto;

import java.util.UUID;

import tools.jackson.databind.JsonNode;

public record WebAuthnChallengeOptionsDto(UUID challengeId, JsonNode options) { }
