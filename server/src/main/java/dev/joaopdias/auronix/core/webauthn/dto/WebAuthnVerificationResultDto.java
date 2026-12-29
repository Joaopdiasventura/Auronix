package dev.joaopdias.auronix.core.webauthn.dto;

import java.util.UUID;

public record WebAuthnVerificationResultDto(String status, UUID requestId) { }
