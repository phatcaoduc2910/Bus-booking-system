package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.TransactionRunner;
import com.example.busbooking.business.port.repository.LocationRepository;
import com.example.busbooking.business.port.repository.TripRepository;
import com.example.busbooking.domain.model.Location;
import com.example.busbooking.domain.model.PageSlice;
import com.example.busbooking.domain.model.Trip;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
class CatalogCacheIntegrationTest {

    private static final LocalDate DAY = LocalDate.of(2026, 10, 25);

    @Autowired LocationRepository locations;
    @Autowired TripRepository trips;
    @Autowired TransactionRunner transactions;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired CatalogCache cache;

    private final String suffix = "cc" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    private Long originId;
    private Long destinationId;
    private Long routeId;
    private Long operatorId;
    private Long vehicleId;
    private Long tripId;

    @BeforeEach
    void seed() {
        originId = insertLocation("Origin " + suffix);
        destinationId = insertLocation("Destination " + suffix);
        routeId = jdbc.queryForObject("""
                INSERT INTO routes (origin_id, destination_id, estimated_duration_minutes, status)
                VALUES (?, ?, 120, 'ACTIVE') RETURNING id
                """, Long.class, originId, destinationId);
        operatorId = jdbc.queryForObject("""
                INSERT INTO bus_operators (name, address, phone, email, status)
                VALUES (?, 'Test address', '0900000000', ?, 'ACTIVE') RETURNING id
                """, Long.class, "Operator " + suffix, "operator_" + suffix + "@example.com");
        vehicleId = jdbc.queryForObject("""
                INSERT INTO vehicles (operator_id, license_plate, vehicle_type, seat_capacity, status)
                VALUES (?, ?, 'SLEEPER', 10, 'ACTIVE') RETURNING id
                """, Long.class, operatorId, suffix.toUpperCase());
        tripId = jdbc.queryForObject("""
                INSERT INTO trips (route_id, vehicle_id, departure_time, arrival_time, price, available_seats, status)
                VALUES (?, ?, ?, ?, 150000.00, 10, 'SCHEDULED') RETURNING id
                """, Long.class, routeId, vehicleId, DAY.atTime(8, 0), DAY.atTime(10, 0));
        // The fixtures above bypass the repositories, so start every test from a cold cache.
        cache.invalidateAfterCommit();
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM trips WHERE route_id = ?", routeId);
        jdbc.update("DELETE FROM vehicles WHERE id = ?", vehicleId);
        jdbc.update("DELETE FROM bus_operators WHERE id = ?", operatorId);
        jdbc.update("DELETE FROM routes WHERE id = ?", routeId);
        jdbc.update("DELETE FROM locations WHERE name LIKE ?", "%" + suffix + "%");
    }

    @Test
    void locationsAreServedFromCacheUntilSaveCommits() {
        assertThat(locations.search(suffix)).hasSize(2);

        insertLocation("Bypass " + suffix);
        assertThat(locations.search(suffix)).as("row written behind the cache's back").hasSize(2);
        assertThat(redis.hasKey(CatalogCache.LOCATIONS_KEY)).isTrue();

        transactions.inTransaction(() -> locations.save(new Location(null, "Saved " + suffix, "P", "A " + suffix)));

        assertThat(locations.search(suffix)).extracting(Location::name)
                .contains("Bypass " + suffix, "Saved " + suffix).hasSize(4);
    }

    @Test
    void versionIsBumpedOnlyAfterCommit() {
        long before = version();

        transactions.inTransaction(() -> {
            locations.save(new Location(null, "Pending " + suffix, "P", "A " + suffix));
            assertThat(version()).as("still inside the transaction").isEqualTo(before);
            return null;
        });

        assertThat(version()).isEqualTo(before + 1);
    }

    @Test
    void rolledBackSaveDoesNotInvalidate() {
        long before = version();

        assertThatThrownBy(() -> transactions.inTransaction(() -> {
            locations.save(new Location(null, "Rolled back " + suffix, "P", "A " + suffix));
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(version()).isEqualTo(before);
    }

    @Test
    void cachedTripPageAlwaysShowsLiveSeatsAndStatus() {
        Trip first = search().items().getFirst();
        assertThat(first.getAvailableSeats()).isEqualTo(10);

        jdbc.update("UPDATE trips SET available_seats = 3, status = 'CANCELLED', price = 999 WHERE id = ?", tripId);

        Trip second = search().items().getFirst();
        assertThat(second.getAvailableSeats()).isEqualTo(3);
        assertThat(second.getStatus().name()).isEqualTo("CANCELLED");
        assertThat(second.getPrice()).as("static field comes from the cache").isEqualByComparingTo("150000.00");
        assertThat(second.getRoute().origin()).isEqualTo("Origin " + suffix);
        assertThat(second.getVehicle().operatorName()).isEqualTo("Operator " + suffix);
    }

    @Test
    void tripSaveInvalidatesCachedPages() {
        search();

        transactions.inTransaction(() -> {
            Trip current = trips.findById(tripId).orElseThrow();
            return trips.save(new Trip(tripId, current.getRouteId(), current.getVehicleId(),
                    current.getDepartureTime(), current.getArrivalTime(), new BigDecimal("200000.00"),
                    current.getAvailableSeats(), current.getStatus()));
        });

        assertThat(search().items().getFirst().getPrice()).isEqualByComparingTo("200000.00");
    }

    @Test
    void tripDeletedBehindTheCacheFallsBackToDatabase() {
        assertThat(search().items()).hasSize(1);

        jdbc.update("DELETE FROM trips WHERE id = ?", tripId);

        assertThat(search().items()).isEmpty();
    }

    @Test
    void tripPagesAreKeyedByVersionAndAllFilters() {
        search();

        String key = CachingTripRepository.key(version(), originId, destinationId, DAY, 0, 20);
        assertThat(key).isEqualTo("bb:cache:trips:" + version() + ":" + originId + ":" + destinationId
                + ":2026-10-25:0:20");
        assertThat(redis.hasKey(key)).isTrue();
        assertThat(redis.getExpire(key)).isPositive();
    }

    private PageSlice<Trip> search() {
        return trips.search(originId, destinationId, DAY, 0, 20);
    }

    private long version() {
        String value = redis.opsForValue().get(CatalogCache.VERSION_KEY);
        return value == null ? 0 : Long.parseLong(value);
    }

    private Long insertLocation(String name) {
        return jdbc.queryForObject("""
                INSERT INTO locations (name, province, address)
                VALUES (?, 'Test Province', ?) RETURNING id
                """, Long.class, name, name + " address");
    }
}
