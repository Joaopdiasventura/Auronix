package dev.joaopdias.auronix.shared.security;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.HttpServletRequest;

@Component
public class ClientIpResolver {
    private final List<IpAddressMatcher> trustedProxies;

    public ClientIpResolver(@Value("${security.rate-limit.trusted-proxy-cidrs:}") String trustedProxyCidrs) {
        this.trustedProxies = Arrays.stream(trustedProxyCidrs.split(","))
            .map(String::trim)
            .filter(cidr -> !cidr.isEmpty())
            .map(IpAddressMatcher::new)
            .toList();
    }

    public String resolve(HttpServletRequest request) {
        String remoteAddress = request.getRemoteAddr();
        if (remoteAddress == null || remoteAddress.isBlank() || !isTrusted(remoteAddress)) return remoteAddress;

        String forwardedFor = request.getHeader("X-Forwarded-For");
        if (forwardedFor == null || forwardedFor.isBlank()) return remoteAddress;

        String[] forwardedAddresses = forwardedFor.split(",");
        String currentAddress = remoteAddress;
        for (int index = forwardedAddresses.length - 1; index >= 0; index--) {
            if (!isTrusted(currentAddress)) return currentAddress;
            String forwardedAddress = forwardedAddresses[index].trim();
            if (!isIpLiteral(forwardedAddress)) return currentAddress;
            currentAddress = forwardedAddress;
        }
        return currentAddress;
    }

    private boolean isTrusted(String address) {
        return trustedProxies.stream().anyMatch(matcher -> matcher.matches(address));
    }

    private boolean isIpLiteral(String value) {
        if (value == null || value.isBlank() || !value.matches("[0-9a-fA-F:.]+")
            || (!value.contains(":") && !value.contains("."))) return false;
        try {
            InetAddress.getByName(value);
            return true;
        } catch (UnknownHostException exception) {
            return false;
        }
    }
}
