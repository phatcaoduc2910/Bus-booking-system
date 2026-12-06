package com.example.busbooking.security.cache;

import com.example.busbooking.domain.enums.RoleName;
import com.example.busbooking.domain.enums.UserStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RedisCurrentUserCacheTest {
    private static final String KEY = "bb:auth:user:42";
    private static final String RESERVATION = "fill:test";
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final ObjectMapper json = JsonMapper.builder().build();
    private final CachedAuthUser user = new CachedAuthUser(42L, "user@example.com", UserStatus.ACTIVE, true, RoleName.USER);
    private final RedisCurrentUserCache cache = new RedisCurrentUserCache(redis, json,
            new CurrentUserCacheProperties(Duration.ofMinutes(5)));

    @Test
    void roundTripsOnlyAuthFieldsAndPassesExpiryToTheConditionalWrite() {
        cache.putIfReserved(user, RESERVATION);

        var payload = ArgumentCaptor.forClass(String.class);
        verify(redis).execute(any(RedisScript.class), eq(List.of(KEY)), eq(RESERVATION), payload.capture(), eq("300000"));
        var tree = json.readTree(payload.getValue());
        assertThat(tree.propertyNames()).containsExactlyInAnyOrder("userId", "email", "status", "emailVerified", "role");
        assertThat(tree.get("role").asString()).isEqualTo("USER");
        assertThat(tree.get("status").asString()).isEqualTo("ACTIVE");

        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenReturn(payload.getValue());
        assertThat(cache.get(42L)).contains(user);
        verify(values).get(KEY);
        verifyNoMoreInteractions(values);
        verify(redis, never()).expire(anyString(), any(Duration.class));
    }

    @Test
    void missingKeyIsAMissWithoutDeletingAnything() {
        when(redis.opsForValue()).thenReturn(values);
        assertThat(cache.get(42L)).isEmpty();
        verify(redis, never()).delete(anyString());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-json", "null", "{}", "[]",
            "{\"userId\":42,\"email\":\"user@example.com\",\"status\":\"ACTIVE\",\"role\":\"USER\"}",
            "{\"userId\":42,\"email\":\"user@example.com\",\"status\":\"ACTIVE\",\"emailVerified\":null,\"role\":\"USER\"}",
            "{\"userId\":42,\"email\":\"user@example.com\",\"status\":\"ACTIVE\",\"emailVerified\":true,\"role\":1}",
            "{\"userId\":42,\"email\":\"user@example.com\",\"status\":\"ACTIVE\",\"emailVerified\":true,\"role\":\"UNKNOWN\"}",
            "{\"userId\":99,\"email\":\"user@example.com\",\"status\":\"ACTIVE\",\"emailVerified\":true,\"role\":\"ADMIN\"}",
            "{\"userId\":42,\"email\":\" \",\"status\":\"ACTIVE\",\"emailVerified\":true,\"role\":\"USER\"}",
            "{\"userId\":42,\"email\":\"user@example.com\",\"status\":null,\"emailVerified\":true,\"role\":\"USER\"}",
            "{\"userId\":42,\"email\":\"user@example.com\",\"status\":\"ACTIVE\",\"emailVerified\":true,\"role\":\"USER\"} {}"
    })
    void corruptIncompleteOrMismatchedIdentityIsDeletedAndTreatedAsAMiss(String payload) {
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenReturn(payload);
        assertThat(cache.get(42L)).isEmpty();
        verify(redis).execute(any(RedisScript.class), eq(List.of(KEY)), eq(payload));
    }

    @Test
    void evictionDeletesOnlyTheRequestedUser() {
        cache.evict(42L);
        verify(redis).delete(KEY);
        verifyNoMoreInteractions(redis);
    }

    @Test
    void redisFailuresAreNotDisguisedAsMissesOrSuccessfulEvictions() {
        var unavailable = new RedisConnectionFailureException("Redis unavailable");
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(KEY)).thenThrow(unavailable);
        assertThatThrownBy(() -> cache.get(42L)).isSameAs(unavailable);

        when(values.setIfAbsent(eq(KEY), anyString(), any(Duration.class))).thenThrow(unavailable);
        assertThatThrownBy(() -> cache.reserveFill(42L)).isSameAs(unavailable);

        when(redis.delete(KEY)).thenThrow(unavailable);
        assertThatThrownBy(() -> cache.evict(42L)).isSameAs(unavailable);
    }

    @Test
    void rejectsInvalidIdsAndIncompleteWritesBeforeTouchingRedis() {
        for (Long id : new Long[] {null, 0L, -1L}) {
            assertThatThrownBy(() -> cache.get(id)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> cache.evict(id)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> cache.putIfReserved(new CachedAuthUser(id, user.email(), user.status(), true, user.role()), RESERVATION))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> cache.putIfReserved(null, RESERVATION)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> cache.putIfReserved(new CachedAuthUser(42L, user.email(), user.status(), true, null), RESERVATION))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(redis);
    }

    @Test
    void springBindsMinuteTtlAndCreatesCacheUsingTheProvidedRedisTemplate() {
        new ApplicationContextRunner()
                .withUserConfiguration(CacheConfig.class)
                .withBean(StringRedisTemplate.class, () -> redis)
                .withBean(ObjectMapper.class, () -> json)
                .withPropertyValues("auth.user-cache.ttl=5m")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(RedisCurrentUserCache.class);
                    assertThat(context.getBean(CurrentUserCacheProperties.class).ttl()).isEqualTo(Duration.ofMinutes(5));
                    context.getBean(RedisCurrentUserCache.class).putIfReserved(user, RESERVATION);
                    verify(redis).execute(any(RedisScript.class), eq(List.of(KEY)), eq(RESERVATION), anyString(), eq("300000"));
                });
    }

    @Test
    void rejectsMissingOrNonpositiveTtl() {
        for (Duration ttl : new Duration[] {null, Duration.ZERO, Duration.ofSeconds(-1), Duration.ofNanos(1)}) {
            assertThatThrownBy(() -> new CurrentUserCacheProperties(ttl)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("auth.user-cache.ttl");
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(CurrentUserCacheProperties.class)
    @Import(RedisCurrentUserCache.class)
    static class CacheConfig {}
}
