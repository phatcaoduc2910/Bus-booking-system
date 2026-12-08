package com.example.busbooking.business.port.repository;

import com.example.busbooking.domain.model.PageSlice;
import com.example.busbooking.domain.model.Trip;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface TripRepository {
    List<Trip> findForAdmin(Long routeId, com.example.busbooking.domain.enums.TripStatus status, LocalDate departureDate);

    Trip save(Trip trip);

    /** Returns a page slice of trips ordered by departure time then ID; page is zero-based. */
    PageSlice<Trip> search(
            Long originId,
            Long destinationId,
            LocalDate departureDate,
            int page,
            int size
    );

    Optional<Trip> findById(Long tripId);

    Optional<Trip> findByIdForUpdate(Long tripId);

    boolean updateAvailableSeats(Long tripId, int seatDelta);
}
