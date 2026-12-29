package dev.joaopdias.auronix.core.webauthn;

import dev.joaopdias.auronix.core.webauthn.entities.WebAuthnCredential;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.yubico.webauthn.RegisteredCredential;
import com.yubico.webauthn.data.ByteArray;
import com.yubico.webauthn.data.PublicKeyCredentialDescriptor;
import com.yubico.webauthn.CredentialRepository;
import org.springframework.stereotype.Component;

import dev.joaopdias.auronix.core.user.UserRepository;
import dev.joaopdias.auronix.core.user.entities.User;

@Component
public class DatabaseCredentialRepository implements CredentialRepository {
    private final WebAuthnCredentialRepository credentials;
    private final UserRepository users;

    public DatabaseCredentialRepository(WebAuthnCredentialRepository credentials, UserRepository users) {
        this.credentials = credentials;
        this.users = users;
    }

    @Override
    public Set<PublicKeyCredentialDescriptor> getCredentialIdsForUsername(String username) {
        User user = users.findByEmail(username);
        if (user == null) return Set.of();
        return credentials.findByUser_IdAndRevokedAtIsNullOrderByCreatedAtDesc(user.getId()).stream()
            .map(credential -> PublicKeyCredentialDescriptor.builder()
                .id(new ByteArray(credential.getCredentialId()))
                .build())
            .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Optional<ByteArray> getUserHandleForUsername(String username) {
        User user = users.findByEmail(username);
        return user == null ? Optional.empty() : Optional.of(new ByteArray(userHandle(user.getId())));
    }

    @Override
    public Optional<String> getUsernameForUserHandle(ByteArray userHandle) {
        return uuidFromUserHandle(userHandle.getBytes())
            .flatMap(users::findById)
            .map(User::getEmail);
    }

    @Override
    public Optional<RegisteredCredential> lookup(ByteArray credentialId, ByteArray userHandle) {
        return credentials.findByCredentialIdAndUser_IdAndRevokedAtIsNull(credentialId.getBytes(), userId(userHandle))
            .filter(credential -> java.security.MessageDigest.isEqual(credential.getUserHandle(), userHandle.getBytes()))
            .map(this::toRegisteredCredential);
    }

    @Override
    public Set<RegisteredCredential> lookupAll(ByteArray credentialId) {
        return credentials.findByCredentialId(credentialId.getBytes()).stream()
            .map(this::toRegisteredCredential)
            .collect(Collectors.toUnmodifiableSet());
    }

    private RegisteredCredential toRegisteredCredential(WebAuthnCredential credential) {
        return RegisteredCredential.builder()
            .credentialId(new ByteArray(credential.getCredentialId()))
            .userHandle(new ByteArray(credential.getUserHandle()))
            .publicKeyCose(new ByteArray(credential.getPublicKeyCose()))
            .signatureCount(credential.getSignatureCount())
            .backupEligible(credential.isBackupEligible())
            .backupState(credential.isBackedUp())
            .build();
    }

    private UUID userId(ByteArray userHandle) {
        return uuidFromUserHandle(userHandle.getBytes()).orElse(new UUID(0, 0));
    }

    private Optional<UUID> uuidFromUserHandle(byte[] bytes) {
        if (bytes.length != 16) return Optional.empty();
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return Optional.of(new UUID(buffer.getLong(), buffer.getLong()));
    }

    static byte[] userHandle(UUID userId) {
        return ByteBuffer.allocate(16)
            .putLong(userId.getMostSignificantBits())
            .putLong(userId.getLeastSignificantBits())
            .array();
    }
}
