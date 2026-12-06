package com.example.busbooking.security.ratelimit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = "management.health.mail.enabled=false")
@ActiveProfiles("test")
class AuthRequestRateLimiterTest {
    private static final String LOGIN = "/api/auth/login";
    private static final String REGISTER = "/api/auth/register";

    @Autowired
    StringRedisTemplate redis;

    private AuthRateLimitProperties properties;
    private AuthRequestRateLimiter first;
    private AuthRequestRateLimiter second;
    private String ip;

    @BeforeEach
    void setup() {
        ip = "limiter-test-" + UUID.randomUUID();

        properties = new AuthRateLimitProperties();
        properties.setLoginLimit(2);

        first = new AuthRequestRateLimiter(properties, redis);
        second = new AuthRequestRateLimiter(properties, redis);
    }

    @AfterEach
    void cleanup() {
        redis.delete(List.of(
                key(ip, LOGIN),
                key(ip + "-other", LOGIN),
                key(ip, REGISTER)
        ));
    }

    @Test
    void sharesQuotaAcrossInstancesAndSeparatesIpAndEndpoint() {
        assertThat(first.consume(ip, LOGIN).allowed()).isTrue();
        assertThat(second.consume(ip, LOGIN).allowed()).isTrue();

        var blocked = first.consume(ip, LOGIN);

        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.retryAfterSeconds()).isBetween(1L, 60L);
        assertThat(second.consume(ip, LOGIN).allowed()).isFalse();

        assertThat(first.consume(ip + "-other", LOGIN).allowed())
                .isTrue();
        assertThat(first.consume(ip, REGISTER).allowed()).isTrue();

        assertThat(redis.getExpire(key(ip, LOGIN)))
                .isBetween(1L, 60L);
    }

    @Test
    void requestsDoNotExtendExistingTtl() {
        assertThat(first.consume(ip, LOGIN).allowed()).isTrue();

        assertThat(redis.expire(
                key(ip, LOGIN), Duration.ofSeconds(5))).isTrue();

        assertThat(second.consume(ip, LOGIN).allowed()).isTrue();
        assertThat(first.consume(ip, LOGIN).allowed()).isFalse();

        assertThat(redis.getExpire(key(ip, LOGIN), MILLISECONDS))
                .isBetween(1L, 5_000L);

        assertThat(redis.opsForValue().get(key(ip, LOGIN)))
                .isEqualTo("2");
    }

    @Test
    void allowsRequestsAgainAfterExpiry() {
        properties.setWindowSeconds(1);
        properties.setLoginLimit(1);

        var limiter = new AuthRequestRateLimiter(properties, redis);

        assertThat(limiter.consume(ip, LOGIN).allowed()).isTrue();
        assertThat(limiter.consume(ip, LOGIN).allowed()).isFalse();

        await().atMost(5, SECONDS).untilAsserted(() ->
                assertThat(redis.hasKey(key(ip, LOGIN))).isFalse()
        );

        assertThat(limiter.consume(ip, LOGIN).allowed()).isTrue();
    }

    @Test
    void concurrentRequestsAcrossInstancesNeverExceedQuota()
            throws Exception {
        properties.setLoginLimit(5);

        var backend1 = new AuthRequestRateLimiter(properties, redis);
        var backend2 = new AuthRequestRateLimiter(properties, redis);
        var executor = Executors.newFixedThreadPool(8);

        try {
            List<Callable<Boolean>> requests = new ArrayList<>();

            for (int i = 0; i < 40; i++) {
                var target = i % 2 == 0 ? backend1 : backend2;
                requests.add(() -> target.consume(ip, LOGIN).allowed());
            }

            long allowed = 0;

            for (var result : executor.invokeAll(
                    requests, 15, SECONDS)) {
                if (result.get()) {
                    allowed++;
                }
            }

            assertThat(allowed).isEqualTo(5);
        } finally {
            executor.shutdownNow();
            executor.awaitTermination(5, SECONDS);
        }
    }

    @Test
    void rejectsInvalidConfiguration() {
        properties.setLoginLimit(0);

        assertThatThrownBy(() ->
                new AuthRequestRateLimiter(properties, redis))
                .isInstanceOf(IllegalStateException.class);

        properties.setLoginLimit(2);
        properties.setWindowSeconds(-1);

        assertThatThrownBy(() ->
                new AuthRequestRateLimiter(properties, redis))
                .isInstanceOf(IllegalStateException.class);
    }

    private static String key(String address, String path) {
        return "bb:ratelimit:" + path + ":" + address;
    }
}