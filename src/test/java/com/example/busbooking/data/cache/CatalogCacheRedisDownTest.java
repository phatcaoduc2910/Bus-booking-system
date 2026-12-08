package com.example.busbooking.data.cache;

import com.example.busbooking.data.adapter.LocationRepositoryAdapter;
import com.example.busbooking.data.adapter.TripRepositoryAdapter;
import com.example.busbooking.domain.model.Location;
import com.example.busbooking.domain.model.PageSlice;
import com.example.busbooking.domain.model.Trip;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CatalogCacheRedisDownTest {

    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final CatalogCache cache = new CatalogCache(redis, Duration.ofMinutes(10));

    CatalogCacheRedisDownTest() {
        when(redis.opsForValue()).thenReturn(values);
        RedisConnectionFailureException down = new RedisConnectionFailureException("down");
        when(values.get(anyString())).thenThrow(down);
        when(values.increment(anyString())).thenThrow(down);
    }

    @Test
    void locationsFallBackToDatabase() {
        LocationRepositoryAdapter adapter = mock(LocationRepositoryAdapter.class);
        List<Location> all = List.of(new Location(1L, "Bến xe Mỹ Đình", "Hà Nội", "Phạm Hùng"),
                new Location(2L, "Bến xe Đà Nẵng", "Đà Nẵng", "Tôn Đức Thắng"));
        when(adapter.search("")).thenReturn(all);

        CachingLocationRepository repository = new CachingLocationRepository(adapter, cache, JsonMapper.builder().build());

        assertThat(repository.search("đà")).extracting(Location::id).containsExactly(2L);
    }

    @Test
    void tripsFallBackToDatabaseWithoutTouchingLiveStateQuery() {
        TripRepositoryAdapter adapter = mock(TripRepositoryAdapter.class);
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        PageSlice<Trip> page = new PageSlice<>(List.of(), 0, 20, false);
        when(adapter.search(1L, 2L, LocalDate.of(2026, 10, 25), 0, 20)).thenReturn(page);

        CachingTripRepository repository =
                new CachingTripRepository(adapter, cache, JsonMapper.builder().build(), jdbc);

        assertThat(repository.search(1L, 2L, LocalDate.of(2026, 10, 25), 0, 20)).isSameAs(page);
        verifyNoInteractions(jdbc);
    }

    @Test
    void invalidationFailureDoesNotBreakTheWrite() {
        assertThatCode(cache::invalidateAfterCommit).doesNotThrowAnyException();
    }
}
