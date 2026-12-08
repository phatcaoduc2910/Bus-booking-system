package com.example.busbooking.data.scheduling;

import com.example.busbooking.business.port.repository.BookingIdempotencyRepository;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IdempotencyKeyCleanupJobTest {

    private static final Instant NOW = Instant.parse("2026-12-08T10:00:00Z");

    private final BookingIdempotencyRepository keys = mock(BookingIdempotencyRepository.class);
    private final IdempotencyKeyCleanupJob job =
            new IdempotencyKeyCleanupJob(keys, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void deletesKeysExpiredAtCurrentClockInstant() {
        job.deleteExpiredKeys();

        verify(keys).deleteExpired(NOW);
    }

    @Test
    void databaseFailureDoesNotEscapeScheduler() {
        when(keys.deleteExpired(NOW)).thenThrow(new IllegalStateException("db down"));

        assertThatCode(job::deleteExpiredKeys).doesNotThrowAnyException();
    }
}
