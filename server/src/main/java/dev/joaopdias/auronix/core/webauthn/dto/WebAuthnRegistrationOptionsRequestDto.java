package dev.joaopdias.auronix.core.webauthn.dto;

import jakarta.validation.constraints.NotBlank;

public record WebAuthnRegistrationOptionsRequestDto(
    @NotBlank(message = "Informe sua senha atual")
    String password
) {}
