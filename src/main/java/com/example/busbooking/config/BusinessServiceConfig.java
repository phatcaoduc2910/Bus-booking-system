package com.example.busbooking.config;

import com.example.busbooking.business.port.TransactionRunner;
import com.example.busbooking.business.port.repository.BookingRepository;
import com.example.busbooking.business.port.repository.LocationRepository;
import com.example.busbooking.business.port.repository.OperatorRepository;
import com.example.busbooking.business.port.repository.RouteRepository;
import com.example.busbooking.business.port.repository.TripRepository;
import com.example.busbooking.business.port.repository.VehicleRepository;
import com.example.busbooking.business.service.BookingService;
import com.example.busbooking.business.service.LocationService;
import com.example.busbooking.business.service.OperatorService;
import com.example.busbooking.business.service.RouteService;
import com.example.busbooking.business.service.TripService;
import com.example.busbooking.business.service.VehicleService;
import com.example.busbooking.data.transaction.SpringTransactionRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
public class BusinessServiceConfig {
    @Bean
    public TransactionRunner transactionRunner(PlatformTransactionManager manager) {
        return new SpringTransactionRunner(manager);
    }

    @Bean
    public LocationService locationService(LocationRepository locations, TransactionRunner transactions) {
        return new LocationService(locations, transactions);
    }

    @Bean
    public OperatorService operatorService(OperatorRepository operators, TransactionRunner transactions) {
        return new OperatorService(operators, transactions);
    }

    @Bean
    public RouteService routeService(RouteRepository routes, LocationRepository locations, TransactionRunner transactions) {
        return new RouteService(routes, locations, transactions);
    }

    @Bean
    public VehicleService vehicleService(VehicleRepository vehicles, OperatorRepository operators, TransactionRunner transactions) {
        return new VehicleService(vehicles, operators, transactions);
    }

    @Bean
    public TripService tripService(TripRepository trips, RouteRepository routes, VehicleRepository vehicles, BookingRepository bookings, TransactionRunner transactions) {
        return new TripService(trips, routes, vehicles, bookings, transactions);
    }

    @Bean
    public BookingService bookingService(BookingRepository bookings, TripRepository trips, TransactionRunner transactions) {
        return new BookingService(bookings, trips, transactions);
    }
}
