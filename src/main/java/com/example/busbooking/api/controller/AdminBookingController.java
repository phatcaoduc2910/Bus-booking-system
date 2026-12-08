package com.example.busbooking.api.controller;

import com.example.busbooking.api.dto.booking.BookingResponse;
import com.example.busbooking.api.mapper.BookingDtoMapper;
import com.example.busbooking.business.service.BookingService;
import com.example.busbooking.domain.enums.BookingStatus;
import com.example.busbooking.domain.model.Booking;
import com.example.busbooking.domain.model.PageSlice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api/admin/bookings")
@SecurityRequirement(name = "bearerAuth")
public class AdminBookingController {
    private final BookingService service;
    private final BookingDtoMapper mapper;

    public AdminBookingController(BookingService service, BookingDtoMapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    @GetMapping
    @Operation(summary = "List bookings across all users with optional filters")
    public ResponseEntity<List<BookingResponse>> list(@RequestParam(required = false) Long userId,
                                                      @RequestParam(required = false) Long tripId,
                                                      @RequestParam(required = false) BookingStatus status,
                                                      @RequestParam(defaultValue = "0") int page,
                                                      @RequestParam(defaultValue = "20") int size) {
        PageSlice<Booking> slice = service.listForAdmin(userId, tripId, status, page, size);
        List<BookingResponse> responses = slice.items().stream().map(mapper::toResponse).toList();
        return ResponseEntity.ok()
                .header("X-Page", String.valueOf(slice.page()))
                .header("X-Size", String.valueOf(slice.size()))
                .header("X-Has-Next", String.valueOf(slice.hasNext()))
                .body(responses);
    }
}
