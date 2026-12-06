package com.example.busbooking.data;

import com.example.busbooking.domain.enums.RoleName;
import com.example.busbooking.domain.enums.UserStatus;
import com.example.busbooking.security.cache.CachedAuthUser;
import com.example.busbooking.security.cache.CurrentUserCacheInvalidation;
import com.example.busbooking.security.cache.RedisCurrentUserCache;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "management.health.mail.enabled=false")
@ActiveProfiles("test")
@AutoConfigureMockMvc
class RedisInfrastructureIntegrationTest {
    @Autowired ApplicationContext context;
    @Autowired RedisConnectionFactory connections;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired RedisCurrentUserCache authCache;
    @Autowired CurrentUserCacheInvalidation invalidation;
    @Autowired PlatformTransactionManager transactions;

    @Test
    void sharedInfrastructurePingsAndRoundTripsStringsWithTtl() {
        assertThat(context.getBeansOfType(RedisConnectionFactory.class)).hasSize(1);
        assertThat(context.getBeansOfType(StringRedisTemplate.class)).hasSize(1);
        assertThat(redis.getConnectionFactory()).isSameAs(connections);
        try (var connection = connections.getConnection()) {
            assertThat(connection.ping()).isEqualTo("PONG");
        }

        String key = "busbooking:test:stage0:" + UUID.randomUUID();
        try {
            redis.opsForValue().set(key, "ready", Duration.ofSeconds(30));
            assertThat(redis.opsForValue().get(key)).isEqualTo("ready");
            assertThat(redis.getExpire(key)).isBetween(1L, 30L);
        } finally {
            redis.delete(key);
        }
    }

    @Test
    void aCacheFillStartedBeforeCommitCannotRestoreOldPermissions() {
        long id = Long.MAX_VALUE;
        var old = new CachedAuthUser(id, "cache@example.com", UserStatus.ACTIVE, true, RoleName.ADMIN);
        var current = new CachedAuthUser(id, old.email(), old.status(), true, RoleName.USER);
        String key = "bb:auth:user:" + id;
        try {
            var staleReservation = authCache.reserveFill(id).orElseThrow();
            new TransactionTemplate(transactions).executeWithoutResult(tx -> invalidation.invalidateOnCommit(id));
            assertThat(redis.hasKey(key)).isFalse();
            authCache.putIfReserved(old, staleReservation);
            assertThat(authCache.get(id)).isEmpty();

            String currentReservation = authCache.reserveFill(id).orElseThrow();
            authCache.putIfReserved(current, currentReservation);
            authCache.putIfReserved(old, staleReservation);
            assertThat(authCache.get(id)).contains(current);
            assertThat(redis.getExpire(key)).isBetween(1L, 300L);

            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                invalidation.invalidateOnCommit(id);
                tx.setRollbackOnly();
            });
            assertThat(authCache.get(id)).contains(current);
        } finally {
            authCache.evict(id);
        }
    }

    @Test
    void healthChecksPostgresAndRedisWithoutAuthentication() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }
}
