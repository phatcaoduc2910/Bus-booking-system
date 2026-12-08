package com.example.busbooking.data.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.util.Optional;

/**
 * Shared Redis access for the catalog read caches.
 *
 * Every cached value is stamped with the catalog version read before the database query.
 * A write bumps the version only after its transaction commits, so a reader that raced the
 * write can only store its result under the old version, which no later reader looks up.
 */
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class CatalogCache {
    static final String VERSION_KEY = "bb:cache:trips:ver";
    static final String LOCATIONS_KEY = "bb:cache:locations:all";
    static final String TRIPS_PREFIX = "bb:cache:trips:";

    private static final Logger log = LoggerFactory.getLogger(CatalogCache.class);

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public CatalogCache(StringRedisTemplate redis, @Value("${app.cache.ttl:10m}") Duration ttl) {
        this.redis = redis;
        this.ttl = ttl;
    }

    /** Current catalog version, or empty when Redis cannot be reached. */
    Optional<Long> version() {
        try {
            String value = redis.opsForValue().get(VERSION_KEY);
            return Optional.of(value == null ? 0L : Long.parseLong(value));
        } catch (DataAccessException | NumberFormatException e) {
            log.debug("Catalog cache version unavailable", e);
            return Optional.empty();
        }
    }

    Optional<String> get(String key) {
        try {
            return Optional.ofNullable(redis.opsForValue().get(key));
        } catch (DataAccessException e) {
            log.debug("Catalog cache read failed for {}", key, e);
            return Optional.empty();
        }
    }

    void put(String key, String value) {
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (DataAccessException e) {
            log.debug("Catalog cache write failed for {}", key, e);
        }
    }

    /** Invalidates every catalog cache entry once the current transaction commits. */
    public void invalidateAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    bumpVersion();
                }
            });
        } else {
            bumpVersion();
        }
    }

    private void bumpVersion() {
        try {
            redis.opsForValue().increment(VERSION_KEY);
            redis.delete(LOCATIONS_KEY);
        } catch (DataAccessException e) {
            log.warn("Could not invalidate catalog cache; entries expire after {}", ttl, e);
        }
    }
}
