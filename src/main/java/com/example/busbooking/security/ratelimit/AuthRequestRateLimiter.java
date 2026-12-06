package com.example.busbooking.security.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class AuthRequestRateLimiter {
    private static final String KEY_PREFIX = "bb:ratelimit:";
    private static final DefaultRedisScript<Long> CONSUME_SCRIPT =
            new DefaultRedisScript<>("""
                    local current = redis.call('GET', KEYS[1])
                    local quota = tonumber(ARGV[1])
                    local windowMillis = tonumber(ARGV[2])

                    if not current then
                        redis.call('SET', KEYS[1], 1, 'PX', windowMillis)
                        return 0
                    end

                    local ttl = redis.call('PTTL', KEYS[1])
                    if ttl < 0 then
                        return -1
                    end

                    if tonumber(current) >= quota then
                        return math.max(1, ttl)
                    end

                    redis.call('INCR', KEYS[1])
                    return 0
                    """, Long.class);

    private final AuthRateLimitProperties properties;
    private final StringRedisTemplate redis;
    private final long windowMillis;

    public AuthRequestRateLimiter(AuthRateLimitProperties properties, StringRedisTemplate redis) {
        properties.validate();
        this.properties = properties;
        this.redis = Objects.requireNonNull(redis);
        this.windowMillis =
                Duration.ofSeconds(properties.getWindowSeconds()).toMillis();
    }

    public Decision consume(String remoteAddress, String path) {
        int quota = properties.quota(path);
        if (quota == 0) {
            return new Decision(true, 0);
        }

        String ip = Objects.requireNonNullElse(remoteAddress, "unknown");
        String key = KEY_PREFIX + path + ":" + ip;

        Long retryMillis = redis.execute(
                CONSUME_SCRIPT,
                List.of(key),
                Integer.toString(quota),
                Long.toString(windowMillis)
        );

        if (retryMillis == null || retryMillis < 0) {
            throw new IllegalStateException(
                    "Redis rate limiter returned an invalid result");
        }

        if (retryMillis == 0) {
            return new Decision(true, 0);
        }

        long retrySeconds = Math.max(1, (retryMillis + 999) / 1000);
        return new Decision(false, retrySeconds);
    }

    public record Decision(boolean allowed, long retryAfterSeconds) { }
}