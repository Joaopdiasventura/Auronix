package dev.joaopdias.auronix.shared.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class DistributedRateLimitService {
    private static final long STORAGE_RETRY_AFTER_SECONDS = 5;
    private static final DefaultRedisScript<Long> CONSUME_SCRIPT = new DefaultRedisScript<>("""
        local retryAfter = 0
        for i = 1, #KEYS do
          local limit = tonumber(ARGV[(i - 1) * 2 + 1])
          local window = tonumber(ARGV[(i - 1) * 2 + 2])
          local current = tonumber(redis.call('GET', KEYS[i]) or '0')
          if current >= limit then
            local ttl = redis.call('PTTL', KEYS[i])
            if ttl < 0 then
              redis.call('PEXPIRE', KEYS[i], window)
              ttl = window
            elseif ttl < 1 then
              ttl = 1
            end
            if ttl > retryAfter then retryAfter = ttl end
          end
        end
        if retryAfter > 0 then return retryAfter end
        for i = 1, #KEYS do
          local window = tonumber(ARGV[(i - 1) * 2 + 2])
          local count = redis.call('INCR', KEYS[i])
          if count == 1 then redis.call('PEXPIRE', KEYS[i], window) end
        end
        return 0
        """, Long.class);

    private final StringRedisTemplate redis;
    private final int loginAccountLimit;
    private final Duration loginAccountWindow;
    private final int loginIpLimit;
    private final Duration loginIpWindow;
    private final int registrationIpLimit;
    private final Duration registrationIpWindow;

    public DistributedRateLimitService(
        StringRedisTemplate redis,
        @Value("${security.rate-limit.login-account.max-attempts:5}") int loginAccountLimit,
        @Value("${security.rate-limit.login-account.window:15m}") Duration loginAccountWindow,
        @Value("${security.rate-limit.login-ip.max-attempts:30}") int loginIpLimit,
        @Value("${security.rate-limit.login-ip.window:15m}") Duration loginIpWindow,
        @Value("${security.rate-limit.registration-ip.max-attempts:10}") int registrationIpLimit,
        @Value("${security.rate-limit.registration-ip.window:1h}") Duration registrationIpWindow
    ) {
        this.redis = redis;
        this.loginAccountLimit = loginAccountLimit;
        this.loginAccountWindow = loginAccountWindow;
        this.loginIpLimit = loginIpLimit;
        this.loginIpWindow = loginIpWindow;
        this.registrationIpLimit = registrationIpLimit;
        this.registrationIpWindow = registrationIpWindow;
    }

    public void checkLogin(String accountIdentifier, String clientIp) {
        String normalizedIdentifier = accountIdentifier.trim().toLowerCase(Locale.ROOT);
        enforce(List.of(
            new Bucket("login-account", normalizedIdentifier, loginAccountLimit, loginAccountWindow),
            new Bucket("login-ip", clientIp, loginIpLimit, loginIpWindow)
        ));
    }

    public void checkRegistration(String clientIp) {
        enforce(List.of(new Bucket("registration-ip", clientIp, registrationIpLimit, registrationIpWindow)));
    }

    private void enforce(List<Bucket> buckets) {
        List<String> keys = buckets.stream().map(bucket -> key(bucket.scope(), bucket.value())).toList();
        List<String> arguments = buckets.stream()
            .flatMap(bucket -> java.util.stream.Stream.of(
                Integer.toString(bucket.limit()), Long.toString(bucket.window().toMillis())
            ))
            .toList();
        try {
            Long retryAfterMillis = redis.execute(CONSUME_SCRIPT, keys, arguments.toArray());
            if (retryAfterMillis == null) throw storageUnavailable();
            if (retryAfterMillis > 0) {
                long seconds = Math.max(1, (retryAfterMillis + 999) / 1000);
                throw new RetryAfterException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Muitas tentativas. Aguarde antes de tentar novamente.",
                    seconds
                );
            }
        } catch (DataAccessException exception) {
            throw storageUnavailable();
        }
    }

    private ResponseStatusException storageUnavailable() {
        return new RetryAfterException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "Autenticação temporariamente indisponível. Tente novamente em instantes.",
            STORAGE_RETRY_AFTER_SECONDS
        );
    }

    private String key(String scope, String value) {
        return "security:rate-limit:" + scope + ":" + sha256(value == null ? "unknown" : value);
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private record Bucket(String scope, String value, int limit, Duration window) {}

    private static final class RetryAfterException extends ResponseStatusException {
        private final HttpHeaders responseHeaders = new HttpHeaders();

        private RetryAfterException(HttpStatus status, String reason, long retryAfterSeconds) {
            super(status, reason);
            responseHeaders.set("Retry-After", Long.toString(retryAfterSeconds));
        }

        @Override
        public HttpHeaders getHeaders() {
            return responseHeaders;
        }
    }
}
