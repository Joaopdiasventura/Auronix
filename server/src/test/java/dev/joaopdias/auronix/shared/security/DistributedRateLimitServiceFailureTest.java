package dev.joaopdias.auronix.shared.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class DistributedRateLimitServiceFailureTest {
    @Test
    void failsClosedWithUnavailableStatusAndRetryAfterWhenRedisIsUnavailable() {
        StringRedisTemplate redis = org.mockito.Mockito.mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), any(Object[].class)))
            .thenThrow(new RedisConnectionFailureException("Redis is unavailable"));
        DistributedRateLimitService service = new DistributedRateLimitService(
            redis, 5, Duration.ofMinutes(15), 30, Duration.ofMinutes(15), 10, Duration.ofHours(1)
        );

        assertThatThrownBy(() -> service.checkLogin("user@example.com", "198.51.100.2"))
            .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                org.assertj.core.api.Assertions.assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                org.assertj.core.api.Assertions.assertThat(exception.getHeaders().getFirst("Retry-After")).isEqualTo("5");
            });
    }
}
