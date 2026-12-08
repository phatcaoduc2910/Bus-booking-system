package com.example.busbooking.data.cache;

import com.example.busbooking.business.port.repository.LocationRepository;
import com.example.busbooking.business.port.repository.OperatorRepository;
import com.example.busbooking.business.port.repository.RouteRepository;
import com.example.busbooking.business.port.repository.TripRepository;
import com.example.busbooking.business.port.repository.VehicleRepository;
import com.example.busbooking.data.adapter.BusOperatorRepositoryAdapter;
import com.example.busbooking.data.adapter.LocationRepositoryAdapter;
import com.example.busbooking.data.adapter.RouteRepositoryAdapter;
import com.example.busbooking.data.adapter.TripRepositoryAdapter;
import com.example.busbooking.data.adapter.VehicleRepositoryAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = "app.cache.enabled=false")
@ActiveProfiles("test")
class CatalogCacheDisabledTest {

    @Autowired ApplicationContext context;

    @Test
    void disabledFlagWiresPlainSqlAdapters() {
        assertThat(context.getBeansOfType(CatalogCache.class)).isEmpty();
        assertThat(context.getBean(LocationRepository.class)).isInstanceOf(LocationRepositoryAdapter.class);
        assertThat(context.getBean(TripRepository.class)).isInstanceOf(TripRepositoryAdapter.class);
        assertThat(context.getBean(RouteRepository.class)).isInstanceOf(RouteRepositoryAdapter.class);
        assertThat(context.getBean(VehicleRepository.class)).isInstanceOf(VehicleRepositoryAdapter.class);
        assertThat(context.getBean(OperatorRepository.class)).isInstanceOf(BusOperatorRepositoryAdapter.class);
    }
}
