package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnChallengeOptionsDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnCredentialSummaryDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnVerificationRequestDto;
import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnAuthorizationAudit;
import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnChallenge;
import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnCredential;
import dev.joaopdias.auronix.core.webauthn.enums.WebAuthnChallengePurpose;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.yubico.webauthn.AssertionRequest;
import com.yubico.webauthn.FinishAssertionOptions;
import com.yubico.webauthn.FinishRegistrationOptions;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.StartAssertionOptions;
import com.yubico.webauthn.StartRegistrationOptions;
import com.yubico.webauthn.data.AuthenticatorSelectionCriteria;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredential;
import com.yubico.webauthn.data.PublicKeyCredentialCreationOptions;
import com.yubico.webauthn.data.UserIdentity;
import com.yubico.webauthn.data.UserVerificationRequirement;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestRepository;
import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;
import dev.joaopdias.auronix.core.transaction.TransactionProducer;
import dev.joaopdias.auronix.core.transaction.events.CreateTransferEvent;
import dev.joaopdias.auronix.core.transaction.events.TransferRequestStateEvent;
import dev.joaopdias.auronix.core.user.UserRepository;
import dev.joaopdias.auronix.core.user.entities.User;
import dev.joaopdias.auronix.shared.services.SecurityService;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class WebAuthnService {
    private static final Duration CHALLENGE_TTL = Duration.ofMinutes(3);
    private static final String INVALID_AUTHORIZATION = "A autorização WebAuthn não foi aceita";

    private final RelyingParty relyingParty;
    private final UserRepository users;
    private final SecurityService securityService;
    private final FraudTransferRequestRepository requests;
    private final WebAuthnCredentialRepository credentials;
    private final WebAuthnChallengeRepository challenges;
    private final WebAuthnAuthorizationAuditRepository auditRepository;
    private final TransactionProducer transactionProducer;
    private final ObjectMapper objectMapper;

    public WebAuthnService(
        RelyingParty relyingParty,
        UserRepository users,
        SecurityService securityService,
        FraudTransferRequestRepository requests,
        WebAuthnCredentialRepository credentials,
        WebAuthnChallengeRepository challenges,
        WebAuthnAuthorizationAuditRepository auditRepository,
        TransactionProducer transactionProducer,
        ObjectMapper objectMapper
    ) {
        this.relyingParty = relyingParty;
        this.users = users;
        this.securityService = securityService;
        this.requests = requests;
        this.credentials = credentials;
        this.challenges = challenges;
        this.auditRepository = auditRepository;
        this.transactionProducer = transactionProducer;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public List<WebAuthnCredentialSummaryDto> listCredentials(UUID userId) {
        return credentials.findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(userId).stream()
            .map(WebAuthnCredentialSummaryDto::from)
            .toList();
    }

    @Transactional
    public WebAuthnChallengeOptionsDto registrationOptions(UUID userId, String currentPassword) {
        User user = users.findById(userId).orElseThrow(() -> notFound("Usuário não encontrado"));
        if (!securityService.matchesPassword(currentPassword, user.getPassword())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Email ou senha inválidos");
        }
        UserIdentity identity = UserIdentity.builder()
            .name(user.getEmail())
            .displayName(user.getName())
            .id(new ByteArray(DatabaseCredentialRepository.userHandle(userId)))
            .build();
        AuthenticatorSelectionCriteria selection = AuthenticatorSelectionCriteria.builder()
            .userVerification(UserVerificationRequirement.REQUIRED)
            .build();
        PublicKeyCredentialCreationOptions options = relyingParty.startRegistration(
            StartRegistrationOptions.builder().user(identity).authenticatorSelection(selection).build()
        );
        try {
            return saveChallenge(user, WebAuthnChallengePurpose.REGISTRATION, null, null,
                options.getChallenge(), options.toJson(), options.toCredentialsCreateJson());
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("WebAuthn options could not be serialized", exception);
        }
    }

    @Transactional
    public boolean verifyRegistration(UUID userId, WebAuthnVerificationRequestDto verification) {
        WebAuthnChallenge challenge = lockedChallenge(verification.challengeId());
        if (!matches(challenge, userId, WebAuthnChallengePurpose.REGISTRATION, null)) return false;
        if (!consumeIfExpired(challenge)) return false;

        var result = registrationResult(challenge, verification);
        if (result == null) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        if (!result.isUserVerified()) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }

        User user = users.findById(userId).orElseThrow(() -> notFound("Usuário não encontrado"));
        WebAuthnCredential credential = new WebAuthnCredential();
        credential.setId(UUID.randomUUID());
        credential.setUser(user);
        credential.setCredentialId(result.getKeyId().getId().getBytes());
        credential.setPublicKeyCose(result.getPublicKeyCose().getBytes());
        credential.setUserHandle(DatabaseCredentialRepository.userHandle(userId));
        credential.setSignatureCount(result.getSignatureCount());
        credential.setBackupEligible(result.isBackupEligible());
        credential.setBackedUp(result.isBackedUp());
        credential.setCreatedAt(Instant.now());
        credentials.save(credential);
        challenge.setConsumedAt(Instant.now());
        return true;
    }

    private com.yubico.webauthn.RegistrationResult registrationResult(
        WebAuthnChallenge challenge,
        WebAuthnVerificationRequestDto verification
    ) {
        try {
            PublicKeyCredentialCreationOptions request = PublicKeyCredentialCreationOptions.fromJson(
                challenge.getRequestOptionsJson()
            );
            if (!MessageDigest.isEqual(request.getChallenge().getBytes(), challenge.getChallenge())) return null;
            PublicKeyCredential<com.yubico.webauthn.data.AuthenticatorAttestationResponse,
                com.yubico.webauthn.data.ClientRegistrationExtensionOutputs> response =
                    PublicKeyCredential.parseRegistrationResponseJson(verification.credential().toString());
            return relyingParty.finishRegistration(FinishRegistrationOptions.builder()
                .request(request)
                .response(response)
                .build());
        } catch (IOException | com.yubico.webauthn.exception.RegistrationFailedException exception) {
            return null;
        }
    }

    @Transactional
    public void revokeCredential(UUID userId, UUID credentialId) {
        WebAuthnCredential credential = credentials.findByIdAndUser_IdAndRevokedAtIsNull(credentialId, userId)
            .orElseThrow(() -> notFound("Credencial não encontrada"));
        credential.setRevokedAt(Instant.now());
    }

    @Transactional
    public WebAuthnChallengeOptionsDto authorizationOptions(UUID userId, UUID requestId) {
        FraudTransferRequest request = requests.findByIdAndPayerUserId(requestId, userId)
            .orElseThrow(() -> notFound("Solicitação não encontrada"));
        if (request.getStatus() != FraudTransferStatus.UNDER_REVIEW)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Esta solicitação não aguarda autorização");
        User user = request.getPayerUser();
        if (credentials.findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(userId).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cadastre uma chave de acesso antes de autorizar");

        AssertionRequest options = relyingParty.startAssertion(StartAssertionOptions.builder()
            .username(user.getEmail())
            .userVerification(UserVerificationRequirement.REQUIRED)
            .build());
        try {
            return saveChallenge(user, WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION, request,
                transferFingerprint(request), options.getPublicKeyCredentialRequestOptions().getChallenge(),
                options.toJson(), options.toCredentialsGetJson());
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("WebAuthn options could not be serialized", exception);
        }
    }

    @Transactional
    public boolean verifyReviewedTransfer(UUID userId, UUID requestId, WebAuthnVerificationRequestDto verification) {
        WebAuthnChallenge challenge = lockedChallenge(verification.challengeId());
        if (!matches(challenge, userId, WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION, requestId)) return false;
        FraudTransferRequest request = requests.findForUpdate(requestId).orElseThrow(() -> notFound("Solicitação não encontrada"));
        if (!request.getPayerUser().getId().equals(userId)) throw notFound("Solicitação não encontrada");
        if (request.getStatus() != FraudTransferStatus.UNDER_REVIEW) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        byte[] fingerprint = transferFingerprint(request);
        if (!MessageDigest.isEqual(fingerprint, challenge.getTransferFingerprint())) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        if (!consumeIfExpired(challenge)) return false;

        PublicKeyCredential<com.yubico.webauthn.data.AuthenticatorAssertionResponse,
            com.yubico.webauthn.data.ClientAssertionExtensionOutputs> response;
        try {
            response = PublicKeyCredential.parseAssertionResponseJson(verification.credential().toString());
        } catch (IOException exception) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        WebAuthnCredential credential = credentials.findActiveForUpdate(response.getId().getBytes(), userId)
            .orElse(null);
        if (credential == null) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        var suppliedHandle = response.getResponse().getUserHandle();
        if (suppliedHandle.isPresent() && !MessageDigest.isEqual(
            suppliedHandle.get().getBytes(), credential.getUserHandle()
        )) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        com.yubico.webauthn.AssertionResult result;
        try {
            AssertionRequest assertionRequest = AssertionRequest.fromJson(challenge.getRequestOptionsJson());
            if (!MessageDigest.isEqual(
                assertionRequest.getPublicKeyCredentialRequestOptions().getChallenge().getBytes(),
                challenge.getChallenge()
            )) {
                challenge.setConsumedAt(Instant.now());
                return false;
            }
            result = relyingParty.finishAssertion(FinishAssertionOptions.builder()
                .request(assertionRequest)
                .response(response)
                .build());
        } catch (IOException | com.yubico.webauthn.exception.AssertionFailedException exception) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }
        if (!result.isSuccess() || !result.isUserVerified() ||
            !userId.equals(credential.getUser().getId()) ||
            !MessageDigest.isEqual(credential.getUserHandle(), DatabaseCredentialRepository.userHandle(userId))) {
            challenge.setConsumedAt(Instant.now());
            return false;
        }

        {
            Instant now = Instant.now();
            credential.setSignatureCount(result.getSignatureCount());
            credential.setBackupEligible(result.isBackupEligible());
            credential.setBackedUp(result.isBackedUp());
            credential.setLastUsedAt(now);
            challenge.setConsumedAt(now);

            WebAuthnAuthorizationAudit audit = new WebAuthnAuthorizationAudit();
            audit.setId(UUID.randomUUID());
            audit.setRequest(request);
            audit.setPayerUser(request.getPayerUser());
            audit.setCredential(credential);
            audit.setChallenge(challenge);
            audit.setTransferFingerprint(fingerprint);
            audit.setAuthorizationReason("WEBAUTHN_STEP_UP_VERIFIED");
            audit.setAuthorizedAt(now);
            auditRepository.save(audit);

            request.setStatus(FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT);
            request.setUpdatedAt(now);
            requests.save(request);
            transactionProducer.publishTransferRequestUpdated(new TransferRequestStateEvent(
                UUID.randomUUID(), request.getId(), userId, request.getStatus().name(), now
            ));
            transactionProducer.publishAuthorizedTransfer(new CreateTransferEvent(
                request.getId(), userId, request.getPayeeAccount().getId(), request.getAmount()
            ));
            return true;
        }
    }

    private WebAuthnChallengeOptionsDto saveChallenge(
        User user,
        WebAuthnChallengePurpose purpose,
        FraudTransferRequest request,
        byte[] fingerprint,
        ByteArray challengeValue,
        String storedOptions,
        String publicOptions
    ) {
        WebAuthnChallenge challenge = new WebAuthnChallenge();
        challenge.setId(UUID.randomUUID());
        challenge.setUser(user);
        challenge.setPurpose(purpose);
        challenge.setRequest(request);
        challenge.setTransferFingerprint(fingerprint);
        challenge.setChallenge(challengeValue.getBytes());
        challenge.setRequestOptionsJson(storedOptions);
        challenge.setCreatedAt(Instant.now());
        challenge.setExpiresAt(Instant.now().plus(CHALLENGE_TTL));
        challenges.save(challenge);
        try {
            JsonNode options = objectMapper.readTree(publicOptions);
            return new WebAuthnChallengeOptionsDto(challenge.getId(), options);
        } catch (JacksonException exception) {
            throw new IllegalStateException("WebAuthn options could not be serialized", exception);
        }
    }

    private WebAuthnChallenge lockedChallenge(UUID id) {
        return challenges.findForUpdate(id).orElseThrow(() -> notFound(INVALID_AUTHORIZATION));
    }

    private boolean matches(
        WebAuthnChallenge challenge,
        UUID userId,
        WebAuthnChallengePurpose purpose,
        UUID requestId
    ) {
        if (!challenge.getUser().getId().equals(userId) || challenge.getPurpose() != purpose) return false;
        UUID storedRequestId = challenge.getRequest() == null ? null : challenge.getRequest().getId();
        if (!java.util.Objects.equals(storedRequestId, requestId)) return false;
        return challenge.getConsumedAt() == null;
    }

    private boolean consumeIfExpired(WebAuthnChallenge challenge) {
        if (challenge.getExpiresAt().isAfter(Instant.now())) return true;
        challenge.setConsumedAt(Instant.now());
        return false;
    }

    private byte[] transferFingerprint(FraudTransferRequest request) {
        String canonical = request.getAmount() + "\n" + request.getPayerUser().getId() + "\n" +
            request.getPayerAccount().getId() + "\n" + request.getPayeeAccount().getId();
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private ResponseStatusException notFound(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }
}
