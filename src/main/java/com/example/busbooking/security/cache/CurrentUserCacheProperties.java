package com.example.busbooking.security.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.time.Duration;

@ConfigurationProperties(prefix = "auth.user-cache")
public record CurrentUserCacheProperties(Duration ttl) {
    public CurrentUserCacheProperties {
        if (ttl == null || ttl.toMillis() < 1) {
            throw new IllegalArgumentException("auth.user-cache.ttl must be at least 1 millisecond");
        }
    }
}
