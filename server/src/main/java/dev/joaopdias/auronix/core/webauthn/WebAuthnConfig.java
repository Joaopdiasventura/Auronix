package dev.joaopdias.auronix.core.webauthn;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import com.yubico.webauthn.CredentialRepository;
import com.yubico.webauthn.RelyingParty;
import com.yubico.webauthn.data.RelyingPartyIdentity;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebAuthnConfig {
    @Bean
    RelyingParty relyingParty(
        CredentialRepository credentialRepository,
        @Value("${app.webauthn.rp-id:localhost}") String rpId,
        @Value("${app.webauthn.rp-name:Auronix}") String rpName,
        @Value("${app.webauthn.origins:http://localhost:4200}") String configuredOrigins
    ) {
        Set<String> origins = Arrays.stream(configuredOrigins.split(","))
            .map(String::trim)
            .filter(origin -> !origin.isEmpty())
            .collect(Collectors.toUnmodifiableSet());
        if (origins.isEmpty()) throw new IllegalStateException("At least one WebAuthn origin is required");

        return RelyingParty.builder()
            .identity(RelyingPartyIdentity.builder().id(rpId).name(rpName).build())
            .credentialRepository(credentialRepository)
            .origins(origins)
            .validateSignatureCounter(true)
            .build();
    }
}
