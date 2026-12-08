package com.example.busbooking.integration;

import com.example.busbooking.security.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BookingIdempotencyIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper json;

    private final String suffix = "idem_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    private Long userId;
    private Long originId;
    private Long destinationId;
    private Long routeId;
    private Long operatorId;
    private Long vehicleId;
    private Long tripId;
    private String token;

    @BeforeEach
    void seed() {
        Long userRole = jdbc.queryForObject("SELECT id FROM roles WHERE name = 'USER'", Long.class);
        userId = jdbc.queryForObject("""
                INSERT INTO users (full_name, email, password, phone, role_id, status, email_verified)
                VALUES (?, ?, 'test-hash', '0900000000', ?, 'ACTIVE', TRUE) RETURNING id
                """, Long.class, suffix, suffix + "@example.com", userRole);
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
                """, Long.class, operatorId, ("I-" + suffix.substring(5)).toUpperCase());
        LocalDateTime departure = LocalDateTime.of(2026, 10, 25, 8, 0);
        tripId = jdbc.queryForObject("""
                INSERT INTO trips (route_id, vehicle_id, departure_time, arrival_time, price, available_seats, status)
                VALUES (?, ?, ?, ?, ?, 10, 'SCHEDULED') RETURNING id
                """, Long.class, routeId, vehicleId, departure, departure.plusHours(2), new BigDecimal("150000.00"));
        token = jwt.issue(userId).value();
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM booking_idempotency_keys WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM bookings WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM trips WHERE id = ?", tripId);
        jdbc.update("DELETE FROM vehicles WHERE id = ?", vehicleId);
        jdbc.update("DELETE FROM bus_operators WHERE id = ?", operatorId);
        jdbc.update("DELETE FROM routes WHERE id = ?", routeId);
        jdbc.update("DELETE FROM locations WHERE id IN (?, ?)", originId, destinationId);
        jdbc.update("DELETE FROM users WHERE id = ?", userId);
    }

    @Test
    void retryWithSameKeyReplaysSameBookingAndTakesSeatsOnce() throws Exception {
        String first = book("retry-1", 2)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn().getResponse().getContentAsString();

        String second = book("retry-1", 2)
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(json.readTree(second)).isEqualTo(json.readTree(first));
        assertThat(bookingCount()).isEqualTo(1L);
        assertThat(availableSeats()).isEqualTo(8);
    }

    @Test
    void sameKeyWithDifferentPayloadIsRejected() throws Exception {
        book("mismatch-1", 1).andExpect(status().isCreated());

        book("mismatch-1", 3)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("IDEMPOTENCY_KEY_PAYLOAD_MISMATCH"));
        assertThat(bookingCount()).isEqualTo(1L);
        assertThat(availableSeats()).isEqualTo(9);
    }

    @Test
    void blankOrTooLongKeyIsRejected() throws Exception {
        for (String key : List.of(" ", "k".repeat(256))) {
            book(key, 1)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("VALIDATION_ERROR"));
        }
        assertThat(bookingCount()).isZero();
        assertThat(availableSeats()).isEqualTo(10);
    }

    @Test
    void failedBookingReleasesKeySoRetryCanSucceed() throws Exception {
        jdbc.update("UPDATE trips SET available_seats = 1 WHERE id = ?", tripId);
        book("release-1", 2)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INSUFFICIENT_SEATS"));

        jdbc.update("UPDATE trips SET available_seats = 5 WHERE id = ?", tripId);
        book("release-1", 2)
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        assertThat(bookingCount()).isEqualTo(1L);
    }

    @Test
    void tenConcurrentRequestsWithSameKeyCreateExactlyOneBooking() throws Exception {
        int threads = 10;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<MockHttpServletResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    return book("race-1", 2).andReturn().getResponse();
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            int created = 0;
            int replayed = 0;
            int inProgress = 0;
            Set<Long> bookingIds = new HashSet<>();
            for (Future<MockHttpServletResponse> future : futures) {
                MockHttpServletResponse response = future.get(30, TimeUnit.SECONDS);
                if (response.getStatus() == 201) {
                    bookingIds.add(json.readTree(response.getContentAsString()).get("id").asLong());
                    if ("true".equals(response.getHeader("Idempotent-Replayed"))) {
                        replayed++;
                    } else {
                        created++;
                    }
                } else if (response.getStatus() == 409) {
                    assertThat(json.readTree(response.getContentAsString()).get("error").asString())
                            .isEqualTo("IDEMPOTENCY_IN_PROGRESS");
                    inProgress++;
                } else {
                    throw new AssertionError("Unexpected HTTP status: " + response.getStatus());
                }
            }

            assertThat(created).isEqualTo(1);
            assertThat(replayed + inProgress).isEqualTo(threads - 1);
            assertThat(bookingIds).hasSize(1);
            assertThat(bookingCount()).isEqualTo(1L);
            assertThat(availableSeats()).isEqualTo(8);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void openApiDocumentsIdempotencyHeaders() throws Exception {
        String operation = "$.paths['/api/bookings'].post";
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'Idempotency-Key')].in").value("header"))
                .andExpect(jsonPath(operation + ".parameters[?(@.name == 'Idempotency-Key')].required").value(false))
                .andExpect(jsonPath(operation + ".responses['201'].headers['Idempotent-Replayed']").exists())
                .andExpect(jsonPath(operation + ".responses['409']").exists())
                .andExpect(jsonPath(operation + ".responses['422']").exists());
    }

    private ResultActions book(String key, int quantity) throws Exception {
        String body = """
                {"tripId":%d,"passengerName":"Idem Runner","passengerPhone":"0901234567","quantity":%d}
                """.formatted(tripId, quantity);
        return mvc.perform(post("/api/bookings")
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", key)
                .contentType(APPLICATION_JSON)
                .content(body));
    }

    private Long insertLocation(String name) {
        return jdbc.queryForObject("""
                INSERT INTO locations (name, province, address)
                VALUES (?, 'Test Province', ?) RETURNING id
                """, Long.class, name, name + " address");
    }

    private long bookingCount() {
        return jdbc.queryForObject("SELECT count(*) FROM bookings WHERE trip_id = ?", Long.class, tripId);
    }

    private int availableSeats() {
        return jdbc.queryForObject("SELECT available_seats FROM trips WHERE id = ?", Integer.class, tripId);
    }
}
