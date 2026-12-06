package com.example.busbooking.security.cache;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

@Component
public final class CurrentUserCacheInvalidation {
    private static final Logger log = LoggerFactory.getLogger(CurrentUserCacheInvalidation.class);
    private final RedisCurrentUserCache cache;

    public CurrentUserCacheInvalidation(RedisCurrentUserCache cache) {
        this.cache = cache;
    }

    public void invalidateOnCommit(Long userId) {
        String token = UUID.randomUUID().toString();
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            private boolean attempted;

            @Override
            public void beforeCommit(boolean readOnly) {
                attempted = true;
                cache.beginInvalidation(userId, token);
            }

            @Override
            public void afterCompletion(int status) {
                if (!attempted || status == STATUS_UNKNOWN) { return; }
                try {
                    cache.finishInvalidation(userId, token);
                } catch (DataAccessException unavailable) {
                    log.warn("Could not clear auth cache invalidation for user {}", userId);
                }
            }
        });
    }
}
