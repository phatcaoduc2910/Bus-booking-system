package com.example.busbooking.business.port.repository;

import com.example.busbooking.domain.enums.BookingStatus;
import com.example.busbooking.domain.model.Booking;
import com.example.busbooking.domain.model.PageSlice;

import java.util.List;
import java.util.Optional;

public interface BookingRepository {
    long countConfirmedSeats(Long tripId);

    List<Booking> findForAdmin(Long userId, Long tripId, BookingStatus status);

    default PageSlice<Booking> findForAdmin(Long userId, Long tripId, BookingStatus status, int page, int size) {
        List<Booking> all = findForAdmin(userId, tripId, status);
        int fromIndex = Math.min(page * size, all.size());
        int toIndex = Math.min(fromIndex + size + 1, all.size());
        return PageSlice.fromFetched(all.subList(fromIndex, toIndex), page, size);
    }

    Booking save(Booking booking);

    Optional<Booking> findById(Long bookingId);

    Optional<Booking> findByIdForUpdate(Long bookingId);

    List<Booking> findByUserId(Long userId);

    default PageSlice<Booking> findByUserId(Long userId, int page, int size) {
        List<Booking> all = findByUserId(userId);
        int fromIndex = Math.min(page * size, all.size());
        int toIndex = Math.min(fromIndex + size + 1, all.size());
        return PageSlice.fromFetched(all.subList(fromIndex, toIndex), page, size);
    }

    Booking updateStatus(Long bookingId, BookingStatus status);
}
