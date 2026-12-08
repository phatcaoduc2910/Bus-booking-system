package com.example.busbooking.config;

import com.example.busbooking.business.port.TransactionRunner;
import com.example.busbooking.business.port.repository.BookingIdempotencyRepository;
import com.example.busbooking.business.service.BookingService;
import com.example.busbooking.business.service.IdempotentBookingService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class IdempotencyConfig {
    @Bean
    public IdempotentBookingService idempotentBookingService(BookingService bookingService,
                                                             BookingIdempotencyRepository keys,
                                                             TransactionRunner transactions,
                                                             Clock clock) {
        return new IdempotentBookingService(bookingService, keys, transactions, clock);
    }
}
