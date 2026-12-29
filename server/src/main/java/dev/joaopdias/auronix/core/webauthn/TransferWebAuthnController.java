package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnChallengeOptionsDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnVerificationRequestDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnVerificationResultDto;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import jakarta.validation.Valid;

import dev.joaopdias.auronix.shared.security.AuthenticatedUser;

@RestController
@RequestMapping("/transaction/request/{requestId}/webauthn")
public class TransferWebAuthnController {
    private final WebAuthnService webAuthnService;

    public TransferWebAuthnController(WebAuthnService webAuthnService) {
        this.webAuthnService = webAuthnService;
    }

    @PostMapping("/options")
    public WebAuthnChallengeOptionsDto options(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID requestId
    ) {
        return webAuthnService.authorizationOptions(user.id(), requestId);
    }

    @PostMapping("/verify")
    public WebAuthnVerificationResultDto verify(
        @AuthenticationPrincipal AuthenticatedUser user,
        @PathVariable UUID requestId,
        @RequestBody @Valid WebAuthnVerificationRequestDto verification
    ) {
        if (!webAuthnService.verifyReviewedTransfer(user.id(), requestId, verification))
            throw new org.springframework.web.server.ResponseStatusException(
                HttpStatus.UNAUTHORIZED, "A autorização não foi confirmada. Solicite uma nova tentativa."
            );
        return new WebAuthnVerificationResultDto("AUTHORIZED_FOR_SETTLEMENT", requestId);
    }
}
