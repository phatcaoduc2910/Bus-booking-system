package com.example.busbooking.api.controller;

import com.example.busbooking.api.dto.booking.*;
import com.example.busbooking.api.mapper.BookingDtoMapper;
import com.example.busbooking.business.result.IdempotentBookingResult;
import com.example.busbooking.business.service.BookingService;
import com.example.busbooking.business.service.IdempotentBookingService;
import com.example.busbooking.domain.exception.ForbiddenOperationException;
import com.example.busbooking.domain.model.Booking;
import com.example.busbooking.domain.model.PageSlice;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.List;

@RestController
@RequestMapping("/api")
@SecurityRequirement(name = "bearerAuth")
public class BookingController {
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final BookingService bookingService;
    private final IdempotentBookingService idempotentBookingService;
    private final BookingDtoMapper mapper;

    public BookingController(BookingService bookingService, IdempotentBookingService idempotentBookingService,
                             BookingDtoMapper mapper) {
        this.bookingService = bookingService;
        this.idempotentBookingService = idempotentBookingService;
        this.mapper = mapper;
    }

    @PostMapping("/bookings")
    @Operation(summary = "Create a booking",
            description = "Send an Idempotency-Key to retry safely after a timeout: a repeat with the same key "
                    + "and body returns the original booking without taking seats again. Keys are scoped "
                    + "to the user and remembered for 24 hours.")
    @ApiResponse(responseCode = "201", description = "Booking created, or replayed when Idempotent-Replayed is true",
            headers = @Header(name = IDEMPOTENT_REPLAYED, description = "Present with value true on a replay",
                    schema = @Schema(type = "string", allowableValues = "true")))
    @ApiResponse(responseCode = "400", description = "VALIDATION_ERROR (including a blank or over-long "
            + "Idempotency-Key) or BUSINESS_ERROR")
    @ApiResponse(responseCode = "409", description = "INSUFFICIENT_SEATS, or IDEMPOTENCY_IN_PROGRESS while "
            + "the first request with this key is still running")
    @ApiResponse(responseCode = "422", description = "IDEMPOTENCY_KEY_PAYLOAD_MISMATCH: the key was already "
            + "used with a different body")
    public ResponseEntity<BookingResponse> create(@Valid @RequestBody BookingRequest request,
                                                   @Parameter(in = ParameterIn.HEADER, name = IDEMPOTENCY_KEY,
                                                           description = "Optional client-generated key, "
                                                                   + "1 to 255 characters, for example a UUID")
                                                   @RequestHeader(name = IDEMPOTENCY_KEY, required = false)
                                                   String idempotencyKey,
                                                   Authentication authentication) {
        Long userId = userId(authentication);
        IdempotentBookingResult result = idempotentBookingService.create(userId, idempotencyKey,
                request.tripId(), request.passengerName(), request.passengerPhone(), request.quantity());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(201);
        if (result.replayed()) {
            response.header(IDEMPOTENT_REPLAYED, "true");
        }
        return response.body(mapper.toResponse(result.booking()));
    }

    @GetMapping("/bookings/{bookingId}")
    public BookingResponse get(@PathVariable Long bookingId, Authentication authentication) {
        Long userId = userId(authentication);
        return mapper.toResponse(bookingService.get(userId, isAdmin(authentication), bookingId));
    }

    @DeleteMapping("/bookings/{bookingId}")
    public BookingResponse cancel(@PathVariable Long bookingId, Authentication authentication) {
        Long userId = userId(authentication);
        return mapper.toResponse(bookingService.cancel(userId, isAdmin(authentication), bookingId));
    }

    @GetMapping("/users/me/bookings")
    public ResponseEntity<List<BookingHistoryResponse>> history(
            Authentication authentication,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageSlice<Booking> slice = bookingService.history(userId(authentication), page, size);
        List<BookingHistoryResponse> responses = slice.items().stream()
                .map(mapper::toHistoryResponse).toList();
        return ResponseEntity.ok()
                .header("X-Page", String.valueOf(slice.page()))
                .header("X-Size", String.valueOf(slice.size()))
                .header("X-Has-Next", String.valueOf(slice.hasNext()))
                .body(responses);
    }

    private Long userId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new ForbiddenOperationException("Authentication is required");
        }
        try {
            return Long.valueOf(authentication.getName());
        } catch (NumberFormatException ex) {
            throw new ForbiddenOperationException("Authenticated principal must contain a numeric user id");
        }
    }

    private boolean isAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ADMIN".equals(a.getAuthority())
                        || "ROLE_SUPER_ADMIN".equals(a.getAuthority()) || "SUPER_ADMIN".equals(a.getAuthority()));
    }
}
