package com.example.busbooking.security.cache;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.cfg.EnumFeature;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public final class RedisCurrentUserCache {
    private static final String KEY_PREFIX = "bb:auth:user:";
    private static final String FILL_PREFIX = "fill:";
    private static final String INVALIDATION_PREFIX = "invalidate:";
    private static final Duration FILL_TIMEOUT = Duration.ofSeconds(10);
    private static final DefaultRedisScript<Long> REPLACE_IF_CURRENT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            redis.call('SET', KEYS[1], ARGV[2], 'PX', ARGV[3])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> DELETE_IF_CURRENT = new DefaultRedisScript<>("""
            if redis.call('GET', KEYS[1]) ~= ARGV[1] then return 0 end
            return redis.call('DEL', KEYS[1])
            """, Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final ObjectReader reader;
    private final Duration ttl;

    public RedisCurrentUserCache(StringRedisTemplate redis, ObjectMapper json, CurrentUserCacheProperties properties) {
        this.redis = redis;
        this.json = json;
        this.ttl = properties.ttl();
        this.reader = json.readerFor(CachedAuthUser.class)
                .with(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
                        DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                        DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS);
    }

    public Optional<CachedAuthUser> get(Long userId) {
        String key = key(userId);
        String value = redis.opsForValue().get(key);
        if (value == null || value.startsWith(FILL_PREFIX) || value.startsWith(INVALIDATION_PREFIX)) {
            return Optional.empty();
        }

        CachedAuthUser user;
        try {
            user = reader.readValue(value);
        } catch (JacksonException invalidJson) {
            deleteIfCurrent(key, value);
            return Optional.empty();
        }
        if (!isComplete(user) || !userId.equals(user.userId())) {
            deleteIfCurrent(key, value);
            return Optional.empty();
        }
        return Optional.of(user);
    }

    public Optional<String> reserveFill(Long userId) {
        String reservation = FILL_PREFIX + UUID.randomUUID();
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(userId), reservation, FILL_TIMEOUT))
                ? Optional.of(reservation) : Optional.empty();
    }

    public void putIfReserved(CachedAuthUser user, String reservation) {
        if (!isComplete(user)) { throw new IllegalArgumentException("A complete cached auth user is required"); }
        redis.execute(REPLACE_IF_CURRENT, List.of(key(user.userId())), reservation,
                json.writeValueAsString(user), Long.toString(ttl.toMillis()));
    }

    public void releaseFill(Long userId, String reservation) {
        deleteIfCurrent(key(userId), reservation);
    }

    void beginInvalidation(Long userId, String token) {
        redis.opsForValue().set(key(userId), INVALIDATION_PREFIX + token);
    }

    void finishInvalidation(Long userId, String token) {
        deleteIfCurrent(key(userId), INVALIDATION_PREFIX + token);
    }

    public void evict(Long userId) {
        redis.delete(key(userId));
    }

    private void deleteIfCurrent(String key, String value) {
        redis.execute(DELETE_IF_CURRENT, List.of(key), value);
    }

    private static boolean isComplete(CachedAuthUser user) {
        return user != null && user.userId() != null && user.userId() > 0
                && user.email() != null && !user.email().isBlank()
                && user.status() != null && user.role() != null;
    }

    private static String key(Long userId) {
        if (userId == null || userId <= 0) { throw new IllegalArgumentException("A positive user ID is required"); }
        return KEY_PREFIX + userId;
    }
}
