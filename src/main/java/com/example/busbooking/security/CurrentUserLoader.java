package com.example.busbooking.security;

import com.example.busbooking.business.port.repository.UserRepository;
import com.example.busbooking.domain.enums.UserStatus;
import com.example.busbooking.security.cache.CachedAuthUser;
import com.example.busbooking.security.cache.RedisCurrentUserCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import java.util.Optional;

public final class CurrentUserLoader {
    private static final Logger log = LoggerFactory.getLogger(CurrentUserLoader.class);
    private final UserRepository users;
    private final RedisCurrentUserCache cache;

    public CurrentUserLoader(UserRepository users, RedisCurrentUserCache cache) {
        this.users = users;
        this.cache = cache;
    }

    public AuthenticatedPrincipal loadById(Long userId) {
        if (userId == null || userId <= 0) {
            throw new JwtAuthenticationException();
        }
        Optional<String> reservation;
        try {
            var cached = cache.get(userId);
            if (cached.isPresent()) {
                return principal(userId, cached.get());
            }
            reservation = cache.reserveFill(userId);
        } catch (DataAccessException unavailable) {
            log.debug("Current user cache read failed; falling back to database");
            reservation = Optional.empty();
        }
        return loadFromDatabase(userId, reservation);
    }

    private AuthenticatedPrincipal loadFromDatabase(Long userId, Optional<String> reservation) {
        try {
            var user = users.findById(userId).orElseThrow(JwtAuthenticationException::new);
            var identity = new CachedAuthUser(user.getId(), user.getEmail(), user.getStatus(), user.isEmailVerified(),
                    user.getRole() == null ? null : user.getRole().getName());
            var principal = principal(userId, identity);
            reservation.ifPresent(token -> store(userId, identity, token));
            return principal;
        } catch (RuntimeException failure) {
            reservation.ifPresent(token -> release(userId, token));
            throw failure;
        }
    }

    private void store(Long userId, CachedAuthUser identity, String token) {
        try { cache.putIfReserved(identity, token); }
        catch (DataAccessException unavailable) {
            log.debug("Current user cache write failed; using database identity");
            release(userId, token);
        }
    }

    private void release(Long userId, String token) {
        try { cache.releaseFill(userId, token); }
        catch (DataAccessException unavailable) {
            log.debug("Current user cache reservation will expire");
        }
    }

    private static AuthenticatedPrincipal principal(Long userId, CachedAuthUser user) {
        if (!userId.equals(user.userId()) || user.status() != UserStatus.ACTIVE || !user.emailVerified()
                || user.role() == null || user.email() == null || user.email().isBlank()) {
            throw new JwtAuthenticationException();
        }
        return new AuthenticatedPrincipal(user.userId(), user.email(), user.role());
    }
}
