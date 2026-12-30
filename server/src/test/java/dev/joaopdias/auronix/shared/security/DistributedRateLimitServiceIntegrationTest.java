package dev.joaopdias.auronix.shared.security;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers(disabledWithoutDocker = true)
class DistributedRateLimitServiceIntegrationTest {
    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8-alpine"))
        .withExposedPorts(6379);

    private LettuceConnectionFactory firstFactory;
    private LettuceConnectionFactory secondFactory;
    private DistributedRateLimitService firstInstance;
    private DistributedRateLimitService secondInstance;

    @BeforeEach
    void setUp() {
        firstFactory = factory();
        secondFactory = factory();
        firstInstance = service(template(firstFactory), 2, Duration.ofMinutes(1), 100, Duration.ofMinutes(1),
            1, Duration.ofMillis(300));
        secondInstance = service(template(secondFactory), 2, Duration.ofMinutes(1), 100, Duration.ofMinutes(1),
            1, Duration.ofMillis(300));
    }

    @AfterEach
    void tearDown() {
        if (firstFactory != null) firstFactory.destroy();
        if (secondFactory != null) secondFactory.destroy();
    }

    @Test
    void limitsNormalizedAccountIdentifierAcrossServiceInstancesAndReturnsRetryAfter() {
        firstInstance.checkLogin("  Joao@Example.com ", "198.51.100.30");
        firstInstance.checkLogin("joao@example.com", "198.51.100.32");
        assertThatThrownBy(() -> secondInstance.checkLogin("joao@example.com", "198.51.100.31"))
            .isInstanceOfSatisfying(ResponseStatusException.class, exception -> {
                org.assertj.core.api.Assertions.assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                org.assertj.core.api.Assertions.assertThat(exception.getHeaders().getFirst("Retry-After")).isNotBlank();
            });
    }

    @Test
    void limitsLoginByClientIpAcrossDifferentAccountIdentifiers() {
        DistributedRateLimitService ipLimited = service(template(firstFactory), 100, Duration.ofMinutes(1),
            1, Duration.ofMinutes(1), 100, Duration.ofMinutes(1));
        DistributedRateLimitService secondIpLimited = service(template(secondFactory), 100, Duration.ofMinutes(1),
            1, Duration.ofMinutes(1), 100, Duration.ofMinutes(1));
        ipLimited.checkLogin("first@example.com", "198.51.100.40");

        assertThatThrownBy(() -> secondIpLimited.checkLogin("second@example.com", "198.51.100.40"))
            .isInstanceOfSatisfying(ResponseStatusException.class, exception ->
                org.assertj.core.api.Assertions.assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
    }

    @Test
    void registrationIpLimitResetsAfterItsConfiguredWindow() throws InterruptedException {
        firstInstance.checkRegistration("198.51.100.50");
        assertThatThrownBy(() -> secondInstance.checkRegistration("198.51.100.50"))
            .isInstanceOfSatisfying(ResponseStatusException.class, exception ->
                org.assertj.core.api.Assertions.assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));

        Thread.sleep(400);
        secondInstance.checkRegistration("198.51.100.50");
    }

    private static LettuceConnectionFactory factory() {
        LettuceConnectionFactory factory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        factory.afterPropertiesSet();
        return factory;
    }

    private static StringRedisTemplate template(LettuceConnectionFactory factory) {
        StringRedisTemplate template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        return template;
    }

    private static DistributedRateLimitService service(
        StringRedisTemplate template,
        int accountLimit,
        Duration accountWindow,
        int loginIpLimit,
        Duration loginIpWindow,
        int registrationIpLimit,
        Duration registrationIpWindow
    ) {
        return new DistributedRateLimitService(template, accountLimit, accountWindow, loginIpLimit, loginIpWindow,
            registrationIpLimit, registrationIpWindow);
    }
}
