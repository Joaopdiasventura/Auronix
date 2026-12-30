package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnChallengeOptionsDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnRegistrationOptionsRequestDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnCredentialSummaryDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnVerificationRequestDto;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import jakarta.validation.Valid;

import dev.joaopdias.auronix.shared.security.AuthenticatedUser;

@RestController
@RequestMapping("/webauthn")
public class WebAuthnController {
    private final WebAuthnService webAuthnService;

    public WebAuthnController(WebAuthnService webAuthnService) {
        this.webAuthnService = webAuthnService;
    }

    @GetMapping("/credentials")
    public List<WebAuthnCredentialSummaryDto> credentials(@AuthenticationPrincipal AuthenticatedUser user) {
        return webAuthnService.listCredentials(user.id());
    }

    @PostMapping("/registration/options")
    public WebAuthnChallengeOptionsDto registrationOptions(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestBody @Valid WebAuthnRegistrationOptionsRequestDto request
    ) {
        return webAuthnService.registrationOptions(user.id(), request.password());
    }

    @PostMapping("/registration/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verifyRegistration(
        @AuthenticationPrincipal AuthenticatedUser user,
        @RequestBody @Valid WebAuthnVerificationRequestDto verification
    ) {
        if (!webAuthnService.verifyRegistration(user.id(), verification))
            throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "A chave de acesso não foi aceita; inicie um novo cadastro"
            );
    }

    @DeleteMapping("/credentials/{credentialId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeCredential(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID credentialId
    ) {
        webAuthnService.revokeCredential(user.id(), credentialId);
    }
}
