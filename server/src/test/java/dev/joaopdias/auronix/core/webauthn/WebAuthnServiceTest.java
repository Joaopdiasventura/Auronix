package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnChallengeOptionsDto;
import dev.joaopdias.auronix.core.webauthn.dto.WebAuthnVerificationRequestDto;
import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnAuthorizationAudit;
import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnChallenge;
import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnCredential;
import dev.joaopdias.auronix.core.webauthn.enums.WebAuthnChallengePurpose;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.lenient;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;

import com.upokecenter.cbor.CBORObject;
import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

import dev.joaopdias.auronix.core.account.entities.Account;
import dev.joaopdias.auronix.core.fraud.entities.FraudTransferRequest;
import dev.joaopdias.auronix.core.fraud.FraudTransferRequestRepository;
import dev.joaopdias.auronix.core.fraud.enums.FraudTransferStatus;
import dev.joaopdias.auronix.core.transaction.TransactionProducer;
import dev.joaopdias.auronix.core.user.UserRepository;
import dev.joaopdias.auronix.core.user.entities.User;
import dev.joaopdias.auronix.shared.services.SecurityService;
import tools.jackson.databind.ObjectMapper;

@ExtendWith(MockitoExtension.class)
class WebAuthnServiceTest {
    private static final UUID PAYER_ID = UUID.fromString("019b1f0d-9b5c-7c5f-9a57-34e2d66fbd10");
    private static final UUID OTHER_USER_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd11");
    private static final UUID REQUEST_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd12");
    private static final UUID PAYER_ACCOUNT_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd13");
    private static final UUID PAYEE_ACCOUNT_ID = UUID.fromString("019b1f0d-9b5c-76ab-9a57-34e2d66fbd14");

    @Mock private RelyingParty relyingParty;
    @Mock private UserRepository users;
    @Mock private SecurityService securityService;
    @Mock private FraudTransferRequestRepository requests;
    @Mock private WebAuthnCredentialRepository credentials;
    @Mock private WebAuthnChallengeRepository challenges;
    @Mock private WebAuthnAuthorizationAuditRepository auditRepository;
    @Mock private TransactionProducer transactionProducer;
    @Mock private ObjectMapper objectMapper;

    private WebAuthnService service;

    @BeforeEach
    void setUp() {
        service = new WebAuthnService(relyingParty, users, securityService, requests, credentials, challenges,
            auditRepository, transactionProducer, objectMapper);
    }

    @Test
    void registrationOptionsCreatesChallengeAfterCurrentPasswordMatches() {
        User user = new User();
        user.setId(PAYER_ID);
        user.setEmail("joao@example.com");
        user.setName("Joao");
        user.setPassword("stored-hash");
        when(users.findById(PAYER_ID)).thenReturn(Optional.of(user));
        when(securityService.matchesPassword("Password1!", "stored-hash")).thenReturn(true);
        when(relyingParty.startRegistration(any())).thenReturn(com.yubico.webauthn.data.PublicKeyCredentialCreationOptions.builder()
            .rp(com.yubico.webauthn.data.RelyingPartyIdentity.builder().id("example.com").name("Auronix").build())
            .user(com.yubico.webauthn.data.UserIdentity.builder()
                .name("joao@example.com").displayName("Joao").id(new ByteArray(new byte[] { 1 })).build())
            .challenge(new ByteArray(new byte[] { 1, 2, 3 }))
            .pubKeyCredParams(java.util.List.of(com.yubico.webauthn.data.PublicKeyCredentialParameters.ES256))
            .build());
        when(challenges.save(any(WebAuthnChallenge.class))).thenAnswer(invocation -> invocation.getArgument(0));

        WebAuthnChallengeOptionsDto options = service.registrationOptions(PAYER_ID, "Password1!");

        assertThat(options.challengeId()).isNotNull();
        verify(securityService).matchesPassword("Password1!", "stored-hash");
        verify(challenges).save(any(WebAuthnChallenge.class));
    }

    @Test
    void registrationOptionsRejectsIncorrectCurrentPasswordBeforeCreatingChallenge() {
        User user = new User();
        user.setId(PAYER_ID);
        user.setPassword("stored-hash");
        when(users.findById(PAYER_ID)).thenReturn(Optional.of(user));
        when(securityService.matchesPassword("Wrong1!", "stored-hash")).thenReturn(false);

        assertThatThrownBy(() -> service.registrationOptions(PAYER_ID, "Wrong1!"))
            .isInstanceOf(ResponseStatusException.class)
            .extracting("statusCode")
            .isEqualTo(org.springframework.http.HttpStatus.UNAUTHORIZED);

        verify(relyingParty, never()).startRegistration(any());
        verify(challenges, never()).save(any(WebAuthnChallenge.class));
    }

    @Test
    void authorizationOptionsHideARequestOwnedBySomeoneElse() {
        when(requests.findByIdAndPayerUserId(REQUEST_ID, OTHER_USER_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.authorizationOptions(OTHER_USER_ID, REQUEST_ID))
            .isInstanceOf(ResponseStatusException.class)
            .hasMessageContaining("Solicitação não encontrada");
        verify(relyingParty, never()).startAssertion(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void verificationRejectsAChallengeBoundToAnotherUserWithoutLookingUpTheRequest() throws Exception {
        WebAuthnChallenge challenge = challenge(OTHER_USER_ID, REQUEST_ID, WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION);
        when(challenges.findForUpdate(challenge.getId())).thenReturn(Optional.of(challenge));

        boolean result = service.verifyReviewedTransfer(PAYER_ID, REQUEST_ID,
            new WebAuthnVerificationRequestDto(challenge.getId(), null));

        assertThat(result).isFalse();
        verify(requests, never()).findForUpdate(REQUEST_ID);
        verify(relyingParty, never()).finishAssertion(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void verificationRejectsAReplayedChallenge() throws Exception {
        WebAuthnChallenge challenge = challenge(PAYER_ID, REQUEST_ID, WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION);
        challenge.setConsumedAt(Instant.now().minusSeconds(1));
        when(challenges.findForUpdate(challenge.getId())).thenReturn(Optional.of(challenge));

        boolean result = service.verifyReviewedTransfer(PAYER_ID, REQUEST_ID,
            new WebAuthnVerificationRequestDto(challenge.getId(), null));

        assertThat(result).isFalse();
        verify(requests, never()).findForUpdate(REQUEST_ID);
        verify(relyingParty, never()).finishAssertion(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void verificationConsumesAnExpiredChallengeAndDoesNotInvokeTheAuthenticatorVerifier() throws Exception {
        FraudTransferRequest request = reviewedRequest(500);
        WebAuthnChallenge challenge = challenge(PAYER_ID, REQUEST_ID, WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION);
        challenge.setRequest(request);
        challenge.setTransferFingerprint(fingerprint(request));
        challenge.setExpiresAt(Instant.now().minusSeconds(1));
        when(challenges.findForUpdate(challenge.getId())).thenReturn(Optional.of(challenge));
        when(requests.findForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));

        boolean result = service.verifyReviewedTransfer(PAYER_ID, REQUEST_ID,
            new WebAuthnVerificationRequestDto(challenge.getId(), null));

        assertThat(result).isFalse();
        assertThat(challenge.getConsumedAt()).isNotNull();
        verify(relyingParty, never()).finishAssertion(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void verificationRejectsChangedTransferDetails() throws Exception {
        FraudTransferRequest request = reviewedRequest(501);
        WebAuthnChallenge challenge = challenge(PAYER_ID, REQUEST_ID, WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION);
        challenge.setRequest(request);
        challenge.setTransferFingerprint(fingerprint(reviewedRequest(500)));
        when(challenges.findForUpdate(challenge.getId())).thenReturn(Optional.of(challenge));
        when(requests.findForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));

        boolean result = service.verifyReviewedTransfer(PAYER_ID, REQUEST_ID,
            new WebAuthnVerificationRequestDto(challenge.getId(), null));

        assertThat(result).isFalse();
        assertThat(challenge.getConsumedAt()).isNotNull();
        verify(relyingParty, never()).finishAssertion(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void assertionValidationEnforcesOriginRpUserVerificationSignatureCredentialAndRequestBinding() throws Exception {
        assertThat(tryRealAssertion("https://example.test", "example.test", 0x05, false, true, REQUEST_ID)).isTrue();
        assertThat(tryRealAssertion("https://attacker.test", "example.test", 0x05, false, true, REQUEST_ID)).isFalse();
        assertThat(tryRealAssertion("https://example.test", "attacker.test", 0x05, false, true, REQUEST_ID)).isFalse();
        assertThat(tryRealAssertion("https://example.test", "example.test", 0x01, false, true, REQUEST_ID)).isFalse();
        assertThat(tryRealAssertion("https://example.test", "example.test", 0x05, true, true, REQUEST_ID)).isFalse();
        assertThat(tryRealAssertion("https://example.test", "example.test", 0x05, false, false, REQUEST_ID)).isFalse();
        assertThat(tryRealAssertion("https://example.test", "example.test", 0x05, false, true, OTHER_USER_ID)).isFalse();
    }

    private boolean tryRealAssertion(
        String origin,
        String authenticatorRpId,
        int flags,
        boolean corruptSignature,
        boolean credentialActive,
        UUID verificationRequestId
    ) throws Exception {
        String rpId = "example.test";
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair keyPair = generator.generateKeyPair();
        byte[] credentialId = new byte[32];
        new java.security.SecureRandom().nextBytes(credentialId);
        byte[] userHandle = DatabaseCredentialRepository.userHandle(PAYER_ID);
        ByteArray credentialIdValue = new ByteArray(credentialId);
        ByteArray userHandleValue = new ByteArray(userHandle);
        ByteArray publicKeyCose = new ByteArray(publicKeyCose((ECPublicKey) keyPair.getPublic()));
        RegisteredCredential registeredCredential = RegisteredCredential.builder()
            .credentialId(credentialIdValue)
            .userHandle(userHandleValue)
            .publicKeyCose(publicKeyCose)
            .signatureCount(0)
            .build();
        CredentialRepository repository = new CredentialRepository() {
            @Override public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
                return Set.of(PublicKeyCredentialDescriptor.builder().id(credentialIdValue).build());
            }
            @Override public Optional<ByteArray> getUserHandleForUsername(String username) {
                return Optional.of(userHandleValue);
            }
            @Override public Optional<String> getUsernameForUserHandle(ByteArray suppliedUserHandle) {
                return userHandleValue.equals(suppliedUserHandle) ? Optional.of("payer@example.test") : Optional.empty();
            }
            @Override public Optional<RegisteredCredential> lookup(ByteArray suppliedCredentialId, ByteArray suppliedUserHandle) {
                return credentialIdValue.equals(suppliedCredentialId) && userHandleValue.equals(suppliedUserHandle)
                    ? Optional.of(registeredCredential) : Optional.empty();
            }
            @Override public Set<RegisteredCredential> lookupAll(ByteArray suppliedCredentialId) {
                return credentialIdValue.equals(suppliedCredentialId) ? Set.of(registeredCredential) : Set.of();
            }
        };
        RelyingParty verifiedRelyingParty = RelyingParty.builder()
            .identity(RelyingPartyIdentity.builder().id(rpId).name("Auronix Test").build())
            .credentialRepository(repository)
            .origins(Set.of("https://example.test"))
            .validateSignatureCounter(true)
            .build();

        FraudTransferRequest request = reviewedRequest(500);
        User payer = request.getPayerUser();
        WebAuthnCredential credential = new WebAuthnCredential();
        credential.setId(UUID.randomUUID());
        credential.setUser(payer);
        credential.setCredentialId(credentialId);
        credential.setPublicKeyCose(publicKeyCose.getBytes());
        credential.setUserHandle(userHandle);
        credential.setSignatureCount(0);
        when(requests.findByIdAndPayerUserId(REQUEST_ID, PAYER_ID)).thenReturn(Optional.of(request));
        when(credentials.findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(PAYER_ID)).thenReturn(java.util.List.of(credential));
        lenient().when(credentials.findActiveForUpdate(any(byte[].class), eq(PAYER_ID)))
            .thenReturn(credentialActive ? Optional.of(credential) : Optional.empty());
        Map<UUID, WebAuthnChallenge> storedChallenges = new HashMap<>();
        when(challenges.save(any(WebAuthnChallenge.class))).thenAnswer(invocation -> {
            WebAuthnChallenge saved = invocation.getArgument(0);
            storedChallenges.put(saved.getId(), saved);
            return saved;
        });
        when(challenges.findForUpdate(any())).thenAnswer(invocation ->
            Optional.ofNullable(storedChallenges.get(invocation.getArgument(0))));
        lenient().when(requests.findForUpdate(REQUEST_ID)).thenReturn(Optional.of(request));
        WebAuthnService verifiedService = new WebAuthnService(verifiedRelyingParty, users, securityService, requests, credentials,
            challenges, auditRepository, transactionProducer, new ObjectMapper());
        WebAuthnChallengeOptionsDto options = verifiedService.authorizationOptions(PAYER_ID, REQUEST_ID);
        WebAuthnChallenge challenge = storedChallenges.get(options.challengeId());

        byte[] authenticatorData = authenticatorData(authenticatorRpId, flags, 1);
        String clientDataJson = "{\"type\":\"webauthn.get\",\"challenge\":\"" +
            encode(challenge.getChallenge()) + "\",\"origin\":\"" + origin + "\",\"crossOrigin\":false}";
        byte[] clientData = clientDataJson.getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(authenticatorData);
        signer.update(MessageDigest.getInstance("SHA-256").digest(clientData));
        byte[] signature = signer.sign();
        if (corruptSignature) signature[signature.length - 1] ^= 1;
        String assertionJson = """
            {"id":"%s","rawId":"%s","type":"public-key","response":{
              "clientDataJSON":"%s","authenticatorData":"%s","signature":"%s","userHandle":"%s"
            },"clientExtensionResults":{}}
            """.formatted(encode(credentialId), encode(credentialId), encode(clientData),
                encode(authenticatorData), encode(signature), encode(userHandle));

        boolean accepted = verifiedService.verifyReviewedTransfer(PAYER_ID, verificationRequestId,
            new WebAuthnVerificationRequestDto(options.challengeId(), new ObjectMapper().readTree(assertionJson)));

        if (accepted) {
            assertThat(request.getStatus()).isEqualTo(FraudTransferStatus.AUTHORIZED_FOR_SETTLEMENT);
            assertThat(challenge.getConsumedAt()).isNotNull();
            assertThat(credential.getSignatureCount()).isEqualTo(1);
            verify(auditRepository).save(any(WebAuthnAuthorizationAudit.class));
            verify(transactionProducer).publishAuthorizedTransfer(any());
            verify(transactionProducer).publishTransferRequestUpdated(any());
        }
        return accepted;
    }

    private WebAuthnChallenge challenge(UUID userId, UUID requestId, WebAuthnChallengePurpose purpose) {
        WebAuthnChallenge challenge = new WebAuthnChallenge();
        challenge.setId(UUID.randomUUID());
        challenge.setUser(user(userId));
        challenge.setPurpose(purpose);
        challenge.setRequest(purpose == WebAuthnChallengePurpose.REGISTRATION ? null : reviewedRequest(500));
        if (purpose == WebAuthnChallengePurpose.TRANSFER_AUTHORIZATION) {
            challenge.getRequest().setId(requestId);
            challenge.setTransferFingerprint(fingerprint(challenge.getRequest()));
        }
        challenge.setChallenge(new byte[] {1, 2, 3});
        challenge.setRequestOptionsJson("{}");
        challenge.setCreatedAt(Instant.now().minusSeconds(5));
        challenge.setExpiresAt(Instant.now().plusSeconds(60));
        return challenge;
    }

    private FraudTransferRequest reviewedRequest(long amount) {
        User payer = user(PAYER_ID);
        Account payerAccount = new Account();
        payerAccount.setId(PAYER_ACCOUNT_ID);
        Account payeeAccount = new Account();
        payeeAccount.setId(PAYEE_ACCOUNT_ID);
        FraudTransferRequest request = new FraudTransferRequest();
        request.setId(REQUEST_ID);
        request.setPayerUser(payer);
        request.setPayerAccount(payerAccount);
        request.setPayeeAccount(payeeAccount);
        request.setAmount(amount);
        request.setStatus(FraudTransferStatus.UNDER_REVIEW);
        return request;
    }

    private User user(UUID id) {
        User user = new User();
        user.setId(id);
        user.setEmail(id + "@example.test");
        user.setName("Test User");
        user.setPassword("unused");
        user.setCreatedAt(Instant.now());
        return user;
    }

    private byte[] fingerprint(FraudTransferRequest request) {
        String canonical = request.getAmount() + "\n" + request.getPayerUser().getId() + "\n" +
            request.getPayerAccount().getId() + "\n" + request.getPayeeAccount().getId();
        try {
            return MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private byte[] publicKeyCose(ECPublicKey publicKey) {
        CBORObject key = CBORObject.NewMap();
        key.Add(1, 2).Add(3, -7).Add(-1, 1).Add(-2, unsignedCoordinate(publicKey.getW().getAffineX()))
            .Add(-3, unsignedCoordinate(publicKey.getW().getAffineY()));
        return key.EncodeToBytes();
    }

    private byte[] unsignedCoordinate(BigInteger coordinate) {
        byte[] encoded = coordinate.toByteArray();
        int offset = encoded.length == 33 && encoded[0] == 0 ? 1 : 0;
        byte[] fixed = new byte[32];
        int length = encoded.length - offset;
        System.arraycopy(encoded, offset, fixed, fixed.length - length, length);
        return fixed;
    }

    private byte[] authenticatorData(String rpId, int flags, int signCount) throws Exception {
        byte[] data = new byte[37];
        System.arraycopy(MessageDigest.getInstance("SHA-256").digest(rpId.getBytes(StandardCharsets.UTF_8)), 0, data, 0, 32);
        data[32] = (byte) flags;
        data[33] = (byte) (signCount >>> 24);
        data[34] = (byte) (signCount >>> 16);
        data[35] = (byte) (signCount >>> 8);
        data[36] = (byte) signCount;
        return data;
    }

    private String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
