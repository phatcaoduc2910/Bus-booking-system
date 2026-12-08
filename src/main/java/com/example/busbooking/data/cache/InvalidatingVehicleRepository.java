package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.repository.VehicleRepository;
import com.example.busbooking.data.adapter.VehicleRepositoryAdapter;
import com.example.busbooking.domain.enums.VehicleStatus;
import com.example.busbooking.domain.model.Vehicle;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** Vehicle type and capacity appear in cached trip pages, so every save invalidates them. */
@Primary
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class InvalidatingVehicleRepository implements VehicleRepository {
    private final VehicleRepositoryAdapter delegate;
    private final CatalogCache cache;

    public InvalidatingVehicleRepository(VehicleRepositoryAdapter delegate, CatalogCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    @Override
    public List<Vehicle> search(String query, Long operatorId, VehicleStatus status) {
        return delegate.search(query, operatorId, status);
    }

    @Override
    public Optional<Vehicle> findById(Long id) {
        return delegate.findById(id);
    }

    @Override
    public Optional<Vehicle> findByIdForUpdate(Long id) {
        return delegate.findByIdForUpdate(id);
    }

    @Override
    public boolean existsByLicensePlate(String licensePlate, Long excludedId) {
        return delegate.existsByLicensePlate(licensePlate, excludedId);
    }

    @Override
    public boolean hasAnyTrips(Long id) {
        return delegate.hasAnyTrips(id);
    }

    @Override
    public boolean hasOperationalTrips(Long id) {
        return delegate.hasOperationalTrips(id);
    }

    @Override
    public Vehicle save(Vehicle vehicle) {
        Vehicle saved = delegate.save(vehicle);
        cache.invalidateAfterCommit();
        return saved;
    }
}
