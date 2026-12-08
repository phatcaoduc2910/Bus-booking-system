package com.example.busbooking.business;

import com.example.busbooking.support.DirectTransactionRunner;
import com.example.busbooking.business.port.repository.BookingRepository;
import com.example.busbooking.business.port.repository.RouteRepository;
import com.example.busbooking.business.port.repository.TripRepository;
import com.example.busbooking.business.port.repository.VehicleRepository;
import com.example.busbooking.business.service.TripService;
import com.example.busbooking.domain.exception.BusinessException;
import com.example.busbooking.domain.exception.ResourceNotFoundException;
import com.example.busbooking.domain.model.PageSlice;
import com.example.busbooking.domain.model.Trip;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TripServiceTest {

    @Mock
    private TripRepository tripRepository;

    @Mock
    private RouteRepository routeRepository;

    @Mock
    private VehicleRepository vehicleRepository;

    @Mock
    private BookingRepository bookingRepository;

    private TripService tripService;

    @BeforeEach
    void setUp() {
        tripService = new TripService(tripRepository, routeRepository, vehicleRepository,
                bookingRepository, new DirectTransactionRunner());
    }

    @Test
    void searchTrips_whenTripsExist_shouldReturnMatchingTrips() {
        Long originId = 1L;
        Long destinationId = 2L;
        LocalDate departureDate = LocalDate.of(2026, 10, 25);
        Trip trip = mock(Trip.class);
        PageSlice<Trip> expectedTrips = new PageSlice<>(List.of(trip), 2, 10, false);

        when(tripRepository.search(originId, destinationId, departureDate, 2, 10))
                .thenReturn(expectedTrips);

        PageSlice<Trip> actualTrips = tripService.searchTrips(
                originId, destinationId, departureDate, 2, 10
        );

        assertEquals(expectedTrips, actualTrips);
        verify(tripRepository).search(originId, destinationId, departureDate, 2, 10);
    }

    @Test
    void searchTrips_whenNoTripsExist_shouldReturnEmptyList() {
        Long originId = 1L;
        Long destinationId = 2L;
        LocalDate departureDate = LocalDate.of(2026, 10, 25);

        when(tripRepository.search(originId, destinationId, departureDate, 0, 20))
                .thenReturn(new PageSlice<>(List.of(), 0, 20, false));

        PageSlice<Trip> result = tripService.searchTrips(
                originId, destinationId, departureDate, 0, 20
        );

        assertTrue(result.items().isEmpty());
        verify(tripRepository).search(originId, destinationId, departureDate, 0, 20);
    }

    @Test
    void searchTrips_whenAllFiltersAreNull_shouldDelegateNullsWithoutChangingThem() {
        when(tripRepository.search(null, null, null, 0, 20))
                .thenReturn(new PageSlice<>(List.of(), 0, 20, false));

        assertTrue(tripService.searchTrips(null, null, null, 0, 20).items().isEmpty());

        verify(tripRepository).search(null, null, null, 0, 20);
        verifyNoMoreInteractions(tripRepository);
    }

    @Test
    void searchTrips_rejectsInvalidPaginationBeforeQuerying() {
        assertThrows(BusinessException.class, () -> tripService.searchTrips(null, null, null, -1, 20));
        assertThrows(BusinessException.class, () -> tripService.searchTrips(null, null, null, 0, 0));
        assertThrows(BusinessException.class, () -> tripService.searchTrips(null, null, null, 0, 101));
        verifyNoInteractions(tripRepository);
    }

    @Test
    void getTripById_whenTripExists_shouldReturnTrip() {
        Long tripId = 10L;
        Trip expectedTrip = mock(Trip.class);

        when(tripRepository.findById(tripId))
                .thenReturn(Optional.of(expectedTrip));

        Trip actualTrip = tripService.getTripById(tripId);

        assertSame(expectedTrip, actualTrip);
        verify(tripRepository).findById(tripId);
    }

    @Test
    void getTripById_whenTripDoesNotExist_shouldThrowResourceNotFoundException() {
        Long tripId = 99L;

        when(tripRepository.findById(tripId))
                .thenReturn(Optional.empty());

        ResourceNotFoundException exception = assertThrows(
                ResourceNotFoundException.class,
                () -> tripService.getTripById(tripId)
        );

        assertEquals("Trip not found with id: 99", exception.getMessage());
        verify(tripRepository).findById(tripId);
    }
}
