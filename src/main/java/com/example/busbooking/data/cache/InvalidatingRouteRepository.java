package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.repository.RouteRepository;
import com.example.busbooking.data.adapter.RouteRepositoryAdapter;
import com.example.busbooking.domain.enums.RouteStatus;
import com.example.busbooking.domain.model.Route;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** Route endpoints and duration appear in cached trip pages, so every save invalidates them. */
@Primary
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class InvalidatingRouteRepository implements RouteRepository {
    private final RouteRepositoryAdapter delegate;
    private final CatalogCache cache;

    public InvalidatingRouteRepository(RouteRepositoryAdapter delegate, CatalogCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    @Override
    public List<Route> search(Long originId, Long destinationId, RouteStatus status) {
        return delegate.search(originId, destinationId, status);
    }

    @Override
    public Optional<Route> findById(Long id) {
        return delegate.findById(id);
    }

    @Override
    public Optional<Route> findByIdForUpdate(Long id) {
        return delegate.findByIdForUpdate(id);
    }

    @Override
    public boolean existsByEndpoints(Long originId, Long destinationId, Long excludedId) {
        return delegate.existsByEndpoints(originId, destinationId, excludedId);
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
    public Route save(Route route) {
        Route saved = delegate.save(route);
        cache.invalidateAfterCommit();
        return saved;
    }
}
