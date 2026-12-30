package dev.joaopdias.auronix.shared.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ClientIpResolverTest {
    @Test
    void ignoresForwardedAddressWhenNoTrustedProxyIsConfigured() {
        ClientIpResolver resolver = new ClientIpResolver("");
        MockHttpServletRequest request = request("198.51.100.11", "203.0.113.20");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.11");
    }

    @Test
    void ignoresForwardedAddressWhenImmediatePeerIsNotTrusted() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        MockHttpServletRequest request = request("198.51.100.11", "203.0.113.20");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.11");
    }

    @Test
    void resolvesClientAddressThroughTrustedProxyChainAndIgnoresSpoofedLeftEntries() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        MockHttpServletRequest request = request("10.0.0.12", "192.0.2.99, 198.51.100.11, 10.0.0.4");

        assertThat(resolver.resolve(request)).isEqualTo("198.51.100.11");
    }

    @Test
    void malformedForwardedEntryFallsBackToTrustedPeerAddress() {
        ClientIpResolver resolver = new ClientIpResolver("10.0.0.0/8");
        MockHttpServletRequest request = request("10.0.0.12", "not-an-ip");

        assertThat(resolver.resolve(request)).isEqualTo("10.0.0.12");
    }

    private static MockHttpServletRequest request(String remoteAddress, String forwardedFor) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr(remoteAddress);
        request.addHeader("X-Forwarded-For", forwardedFor);
        return request;
    }
}
