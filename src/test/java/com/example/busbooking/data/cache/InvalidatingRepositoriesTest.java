package com.example.busbooking.data.cache;

import com.example.busbooking.data.adapter.BusOperatorRepositoryAdapter;
import com.example.busbooking.data.adapter.RouteRepositoryAdapter;
import com.example.busbooking.data.adapter.VehicleRepositoryAdapter;
import com.example.busbooking.domain.model.Operator;
import com.example.busbooking.domain.model.Route;
import com.example.busbooking.domain.model.Vehicle;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InvalidatingRepositoriesTest {

    private final CatalogCache cache = mock(CatalogCache.class);

    @Test
    void routeSaveInvalidatesButReadsDoNot() {
        RouteRepositoryAdapter adapter = mock(RouteRepositoryAdapter.class);
        Route route = mock(Route.class);
        when(adapter.save(route)).thenReturn(route);
        InvalidatingRouteRepository repository = new InvalidatingRouteRepository(adapter, cache);

        repository.findById(1L);
        repository.search(null, null, null);
        verifyNoInteractions(cache);

        assertThat(repository.save(route)).isSameAs(route);
        verify(cache).invalidateAfterCommit();
    }

    @Test
    void vehicleSaveInvalidates() {
        VehicleRepositoryAdapter adapter = mock(VehicleRepositoryAdapter.class);
        Vehicle vehicle = mock(Vehicle.class);
        when(adapter.save(vehicle)).thenReturn(vehicle);

        assertThat(new InvalidatingVehicleRepository(adapter, cache).save(vehicle)).isSameAs(vehicle);
        verify(cache).invalidateAfterCommit();
    }

    @Test
    void operatorSaveInvalidates() {
        BusOperatorRepositoryAdapter adapter = mock(BusOperatorRepositoryAdapter.class);
        Operator operator = mock(Operator.class);
        when(adapter.save(operator)).thenReturn(operator);

        assertThat(new InvalidatingOperatorRepository(adapter, cache).save(operator)).isSameAs(operator);
        verify(cache).invalidateAfterCommit();
    }
}
