package com.example.busbooking.data.scheduling;

import com.example.busbooking.business.port.repository.BookingIdempotencyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
public class IdempotencyKeyCleanupJob {
    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyCleanupJob.class);

    private final BookingIdempotencyRepository keys;
    private final Clock clock;

    public IdempotencyKeyCleanupJob(BookingIdempotencyRepository keys, Clock clock) {
        this.keys = keys;
        this.clock = clock;
    }

    @Scheduled(initialDelayString = "${booking.idempotency.cleanup-interval:PT30M}",
            fixedDelayString = "${booking.idempotency.cleanup-interval:PT30M}")
    public void deleteExpiredKeys() {
        try {
            int deleted = keys.deleteExpired(clock.instant());
            if (deleted > 0) {
                log.info("Deleted {} expired idempotency keys", deleted);
            }
        } catch (RuntimeException e) {
            log.warn("Could not delete expired idempotency keys", e);
        }
    }
}
