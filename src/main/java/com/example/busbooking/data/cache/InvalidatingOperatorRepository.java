package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.repository.OperatorRepository;
import com.example.busbooking.data.adapter.BusOperatorRepositoryAdapter;
import com.example.busbooking.domain.enums.OperatorStatus;
import com.example.busbooking.domain.model.Operator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/** Operator names appear in cached trip pages, so every save invalidates them. */
@Primary
@Component
@ConditionalOnProperty(name = "app.cache.enabled", havingValue = "true", matchIfMissing = true)
public class InvalidatingOperatorRepository implements OperatorRepository {
    private final BusOperatorRepositoryAdapter delegate;
    private final CatalogCache cache;

    public InvalidatingOperatorRepository(BusOperatorRepositoryAdapter delegate, CatalogCache cache) {
        this.delegate = delegate;
        this.cache = cache;
    }

    @Override
    public List<Operator> search(String query, OperatorStatus status) {
        return delegate.search(query, status);
    }

    @Override
    public Optional<Operator> findByIdForUpdate(Long id) {
        return delegate.findByIdForUpdate(id);
    }

    @Override
    public boolean existsByName(String name, Long excludedId) {
        return delegate.existsByName(name, excludedId);
    }

    @Override
    public boolean existsByEmail(String email, Long excludedId) {
        return delegate.existsByEmail(email, excludedId);
    }

    @Override
    public boolean hasOperationalDependencies(Long id) {
        return delegate.hasOperationalDependencies(id);
    }

    @Override
    public Operator save(Operator operator) {
        Operator saved = delegate.save(operator);
        cache.invalidateAfterCommit();
        return saved;
    }
}
