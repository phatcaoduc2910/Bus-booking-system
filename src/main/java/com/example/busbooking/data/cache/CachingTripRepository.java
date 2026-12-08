package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.repository.TripRepository;
import com.example.busbooking.data.adapter.TripRepositoryAdapter;
import com.example.busbooking.domain.enums.TripStatus;
import com.example.busbooking.domain.model.PageSlice;
import com.example.busbooking.domain.model.RouteSummary;
import com.example.busbooking.domain.model.Trip;
import com.example.busbooking.domain.model.VehicleSummary;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Caches the static part of a trip search page. Seats and status change on every booking,
 * so they are always re-read from the database by primary key on a cache hit.
 */
@Primary
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class CachingTripRepository implements TripRepository {

    record CachedTrip(Long id, Long routeId, Long vehicleId, LocalDateTime departureTime,
                      LocalDateTime arrivalTime, BigDecimal price, RouteSummary route, VehicleSummary vehicle) {
    }

    record CachedPage(List<CachedTrip> items, boolean hasNext) {
    }

    private record LiveState(int availableSeats, TripStatus status) {
    }

    private final TripRepositoryAdapter delegate;
    private final CatalogCache cache;
    private final ObjectMapper json;
    private final NamedParameterJdbcTemplate jdbc;

    public CachingTripRepository(TripRepositoryAdapter delegate, CatalogCache cache, ObjectMapper json,
                                 NamedParameterJdbcTemplate jdbc) {
        this.delegate = delegate;
        this.cache = cache;
        this.json = json;
        this.jdbc = jdbc;
    }

    @Override
    public PageSlice<Trip> search(Long originId, Long destinationId, LocalDate departureDate, int page, int size) {
        Optional<Long> version = cache.version();
        if (version.isEmpty()) {
            return delegate.search(originId, destinationId, departureDate, page, size);
        }
        String key = key(version.get(), originId, destinationId, departureDate, page, size);
        Optional<PageSlice<Trip>> cached = cache.get(key).flatMap(this::read)
                .flatMap(hit -> withLiveState(hit, page, size));
        if (cached.isPresent()) {
            return cached.get();
        }
        PageSlice<Trip> fresh = delegate.search(originId, destinationId, departureDate, page, size);
        cache.put(key, json.writeValueAsString(new CachedPage(
                fresh.items().stream().map(CachingTripRepository::toCached).toList(), fresh.hasNext())));
        return fresh;
    }

    static String key(long version, Long originId, Long destinationId, LocalDate departureDate, int page, int size) {
        return CatalogCache.TRIPS_PREFIX + version + ":" + part(originId) + ":" + part(destinationId) + ":"
                + part(departureDate) + ":" + page + ":" + size;
    }

    private static String part(Object value) {
        return value == null ? "-" : value.toString();
    }

    private Optional<CachedPage> read(String value) {
        try {
            CachedPage page = json.readValue(value, CachedPage.class);
            return page.items() == null ? Optional.empty() : Optional.of(page);
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    /** Empty when a cached trip no longer exists, so the caller falls back to the database. */
    private Optional<PageSlice<Trip>> withLiveState(CachedPage hit, int page, int size) {
        if (hit.items().isEmpty()) {
            return Optional.of(new PageSlice<>(List.of(), page, size, hit.hasNext()));
        }
        List<Long> ids = hit.items().stream().map(CachedTrip::id).toList();
        Map<Long, LiveState> live = new HashMap<>();
        jdbc.query("SELECT id, available_seats, status FROM trips WHERE id IN (:ids)", Map.of("ids", ids),
                (RowCallbackHandler) row -> live.put(row.getLong("id"),
                        new LiveState(row.getInt("available_seats"), TripStatus.valueOf(row.getString("status")))));
        if (live.size() != ids.size()) {
            return Optional.empty();
        }
        List<Trip> trips = hit.items().stream().map(trip -> {
            LiveState state = live.get(trip.id());
            return new Trip(trip.id(), trip.routeId(), trip.vehicleId(), trip.departureTime(), trip.arrivalTime(),
                    trip.price(), state.availableSeats(), state.status(), trip.route(), trip.vehicle());
        }).toList();
        return Optional.of(new PageSlice<>(trips, page, size, hit.hasNext()));
    }

    private static CachedTrip toCached(Trip trip) {
        return new CachedTrip(trip.getId(), trip.getRouteId(), trip.getVehicleId(), trip.getDepartureTime(),
                trip.getArrivalTime(), trip.getPrice(), trip.getRoute(), trip.getVehicle());
    }

    @Override
    public List<Trip> findForAdmin(Long routeId, TripStatus status, LocalDate departureDate) {
        return delegate.findForAdmin(routeId, status, departureDate);
    }

    @Override
    public Trip save(Trip trip) {
        Trip saved = delegate.save(trip);
        cache.invalidateAfterCommit();
        return saved;
    }

    @Override
    public Optional<Trip> findById(Long tripId) {
        return delegate.findById(tripId);
    }

    @Override
    public Optional<Trip> findByIdForUpdate(Long tripId) {
        return delegate.findByIdForUpdate(tripId);
    }

    @Override
    public boolean updateAvailableSeats(Long tripId, int seatDelta) {
        return delegate.updateAvailableSeats(tripId, seatDelta);
    }
}
