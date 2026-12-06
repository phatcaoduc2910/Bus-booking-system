package com.example.busbooking.security;

import com.example.busbooking.business.port.repository.UserRepository;
import com.example.busbooking.domain.enums.*;
import com.example.busbooking.domain.model.*;
import com.example.busbooking.security.cache.CachedAuthUser;
import com.example.busbooking.security.cache.RedisCurrentUserCache;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class CurrentUserLoaderTest {
    private static final String RESERVATION = "fill:test";
    private final UserRepository users = mock(UserRepository.class);
    private final RedisCurrentUserCache cache = mock(RedisCurrentUserCache.class);
    private final CurrentUserLoader loader = new CurrentUserLoader(users, cache);

    @Test
    void cacheMissLoadsSafeIdentityAndSubsequentHitSkipsDatabase() {
        var identity = cached(UserStatus.ACTIVE, true, RoleName.USER);
        when(cache.get(42L)).thenReturn(Optional.empty(), Optional.of(identity));
        when(cache.reserveFill(42L)).thenReturn(Optional.of(RESERVATION));
        when(users.findById(42L)).thenReturn(Optional.of(user(UserStatus.ACTIVE, true, RoleName.USER)));
        var first = loader.loadById(42L);
        assertThat(first.getName()).isEqualTo("42");
        assertThat(first.email()).isEqualTo("hoang@example.com");
        assertThat(first.role()).isEqualTo(RoleName.USER);
        assertThat(first.toString()).doesNotContain("hash-fixture");
        assertThat(loader.loadById(42L)).isEqualTo(first);
        verify(users, times(1)).findById(42L);
        verify(cache).putIfReserved(identity, RESERVATION);
    }

    @Test
    void cacheHitUsesCachedRoleWithoutReadingDatabase() {
        when(cache.get(42L)).thenReturn(Optional.of(cached(UserStatus.ACTIVE, true, RoleName.ADMIN)));
        assertThat(loader.loadById(42L).role()).isEqualTo(RoleName.ADMIN);
        verifyNoInteractions(users);
        verify(cache, never()).reserveFill(any());
    }

    @Test
    void cacheMissAfterExpiryOrEvictionReloadsCurrentRole() {
        when(cache.get(42L)).thenReturn(Optional.of(cached(UserStatus.ACTIVE, true, RoleName.USER)), Optional.empty());
        when(cache.reserveFill(42L)).thenReturn(Optional.of(RESERVATION));
        when(users.findById(42L)).thenReturn(Optional.of(user(UserStatus.ACTIVE, true, RoleName.ADMIN)));
        assertThat(loader.loadById(42L).role()).isEqualTo(RoleName.USER);
        assertThat(loader.loadById(42L).role()).isEqualTo(RoleName.ADMIN);
        verify(users, times(1)).findById(42L);
        verify(cache).putIfReserved(cached(UserStatus.ACTIVE, true, RoleName.ADMIN), RESERVATION);
    }

    @Test
    void cachedInactiveUnverifiedOrMissingRoleAccountsAreDeniedWithoutDatabaseFallback() {
        for (CachedAuthUser invalid : new CachedAuthUser[] {cached(UserStatus.INACTIVE, true, RoleName.USER),
                cached(UserStatus.ACTIVE, false, RoleName.USER), cached(UserStatus.ACTIVE, true, null),
                new CachedAuthUser(99L, "other@example.com", UserStatus.ACTIVE, true, RoleName.ADMIN)}) {
            when(cache.get(42L)).thenReturn(Optional.of(invalid));
            assertThatThrownBy(() -> loader.loadById(42L)).isInstanceOf(JwtAuthenticationException.class);
        }
        verifyNoInteractions(users);
        verify(cache, never()).reserveFill(any());
    }

    @Test
    void deniesDeletedInactiveUnverifiedOrMissingRoleAccounts() {
        when(cache.reserveFill(42L)).thenReturn(Optional.of(RESERVATION));
        when(users.findById(42L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> loader.loadById(42L)).isInstanceOf(JwtAuthenticationException.class);
        for (User invalid : new User[] {user(UserStatus.INACTIVE, true, RoleName.USER),
                user(UserStatus.ACTIVE, false, RoleName.USER), user(UserStatus.ACTIVE, true, null),
                new User(42L, "Hoang", "hoang@example.com", "hash-fixture", "0901234567",
                        new Role(1L, null), UserStatus.ACTIVE, true, null, null)}) {
            when(users.findById(42L)).thenReturn(Optional.of(invalid));
            assertThatThrownBy(() -> loader.loadById(42L)).isInstanceOf(JwtAuthenticationException.class)
                    .hasMessage("Authentication is required");
        }
        verify(cache, never()).putIfReserved(any(), any());
        verify(cache, times(5)).releaseFill(42L, RESERVATION);
    }

    @Test
    void deniesInvalidIdsBeforeAccessingCacheOrRepository() {
        for (Long id : new Long[] {null, 0L, -1L}) {
            assertThatThrownBy(() -> loader.loadById(id)).isInstanceOf(JwtAuthenticationException.class);
        }
        verifyNoInteractions(users, cache);
    }

    @Test
    void databaseOutageIsNotDisguisedAsInvalidAuthentication() {
        when(users.findById(42L)).thenThrow(new IllegalStateException("database unavailable"));
        assertThatThrownBy(() -> loader.loadById(42L)).isInstanceOf(IllegalStateException.class)
                .hasMessage("database unavailable");
        verify(cache, never()).putIfReserved(any(), any());
    }

    @Test
    void redisReadFailureFallsBackToDatabaseWithoutAttemptingCacheWrite() {
        when(cache.get(42L)).thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        when(users.findById(42L)).thenReturn(Optional.of(user(UserStatus.ACTIVE, true, RoleName.USER)));
        assertThat(loader.loadById(42L).role()).isEqualTo(RoleName.USER);
        verify(users).findById(42L);
        verify(cache, never()).reserveFill(any());
    }

    @Test
    void redisWriteFailureStillReturnsValidatedDatabaseIdentity() {
        when(cache.reserveFill(42L)).thenReturn(Optional.of(RESERVATION));
        when(users.findById(42L)).thenReturn(Optional.of(user(UserStatus.ACTIVE, true, RoleName.USER)));
        doThrow(new RedisConnectionFailureException("Redis unavailable")).when(cache).putIfReserved(any(), eq(RESERVATION));
        assertThat(loader.loadById(42L)).isEqualTo(new AuthenticatedPrincipal(42L, "hoang@example.com", RoleName.USER));
        verify(cache).releaseFill(42L, RESERVATION);
    }

    @Test
    void redisReadFailureStillRejectsInactiveDatabaseAccount() {
        when(cache.get(42L)).thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        when(users.findById(42L)).thenReturn(Optional.of(user(UserStatus.INACTIVE, true, RoleName.USER)));
        assertThatThrownBy(() -> loader.loadById(42L)).isInstanceOf(JwtAuthenticationException.class);
        verify(cache, never()).reserveFill(any());
    }

    @Test
    void readsDatabaseWithoutWritingWhenUserHasAnInvalidationMarkerOrAnotherFill() {
        when(cache.reserveFill(42L)).thenReturn(Optional.empty());
        when(users.findById(42L)).thenReturn(Optional.of(user(UserStatus.ACTIVE, true, RoleName.USER)));
        assertThat(loader.loadById(42L).role()).isEqualTo(RoleName.USER);
        verify(cache, never()).putIfReserved(any(), any());
    }

    @Test
    void databaseFailureDuringRedisOutageIsNotDisguisedAsInvalidAuthentication() {
        when(cache.get(42L)).thenThrow(new RedisConnectionFailureException("Redis unavailable"));
        var unavailable = new IllegalStateException("database unavailable");
        when(users.findById(42L)).thenThrow(unavailable);
        assertThatThrownBy(() -> loader.loadById(42L)).isSameAs(unavailable);
    }

    private CachedAuthUser cached(UserStatus status, boolean verified, RoleName role) {
        return new CachedAuthUser(42L, "hoang@example.com", status, verified, role);
    }

    private User user(UserStatus status, boolean verified, RoleName role) {
        return new User(42L, "Hoang", "hoang@example.com", "hash-fixture", "0901234567",
                role == null ? null : new Role(1L, role), status, verified, null, null);
    }
}
