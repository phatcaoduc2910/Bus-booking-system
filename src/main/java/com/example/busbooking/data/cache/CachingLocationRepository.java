package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.repository.LocationRepository;
import com.example.busbooking.data.adapter.LocationRepositoryAdapter;
import com.example.busbooking.domain.model.Location;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

@Primary
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class CachingLocationRepository implements LocationRepository {

    record CachedLocations(long version, List<Location> items) {
    }

    private final LocationRepositoryAdapter delegate;
    private final CatalogCache cache;
    private final ObjectMapper json;

    public CachingLocationRepository(LocationRepositoryAdapter delegate, CatalogCache cache, ObjectMapper json) {
        this.delegate = delegate;
        this.cache = cache;
        this.json = json;
    }

    @Override
    public List<Location> search(String query) {
        return LocationSearchFilter.filter(allInDatabaseOrder(), query);
    }

    private List<Location> allInDatabaseOrder() {
        Optional<Long> version = cache.version();
        if (version.isEmpty()) {
            return delegate.search("");
        }
        Optional<List<Location>> cached = cache.get(CatalogCache.LOCATIONS_KEY)
                .flatMap(value -> read(value, version.get()));
        if (cached.isPresent()) {
            return cached.get();
        }
        List<Location> all = delegate.search("");
        cache.put(CatalogCache.LOCATIONS_KEY, json.writeValueAsString(new CachedLocations(version.get(), all)));
        return all;
    }

    private Optional<List<Location>> read(String value, long currentVersion) {
        try {
            CachedLocations cached = json.readValue(value, CachedLocations.class);
            return cached.version() == currentVersion && cached.items() != null
                    ? Optional.of(cached.items()) : Optional.empty();
        } catch (JacksonException e) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<Location> findById(Long id) {
        return delegate.findById(id);
    }

    @Override
    public boolean existsByIdentity(String name, String province, String address, Long excludedId) {
        return delegate.existsByIdentity(name, province, address, excludedId);
    }

    @Override
    public Location save(Location location) {
        Location saved = delegate.save(location);
        cache.invalidateAfterCommit();
        return saved;
    }
}
