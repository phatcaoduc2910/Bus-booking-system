package com.example.busbooking.data;

import com.example.busbooking.data.adapter.TripRepositoryAdapter;
import com.example.busbooking.data.entity.TripEntity;
import com.example.busbooking.data.mapper.TripPersistenceMapper;
import com.example.busbooking.data.repository.OffsetLimitPageable;
import com.example.busbooking.data.repository.SpringDataTripRepository;
import com.example.busbooking.domain.model.PageSlice;
import com.example.busbooking.domain.model.Trip;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TripRepositoryAdapterTest {

    @Mock
    private SpringDataTripRepository repository;

    @Mock
    private TripPersistenceMapper mapper;

    @Mock
    private Trip trip;

    @Test
    void search_withoutDatePassesBothDateBoundsAsNull() {
        when(repository.search(isNull(), eq(2L), isNull(), isNull(), any(Pageable.class))).thenReturn(List.of());
        TripRepositoryAdapter adapter = new TripRepositoryAdapter(repository, mapper);

        PageSlice<Trip> slice = adapter.search(null, 2L, null, 2, 10);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).search(isNull(), eq(2L), isNull(), isNull(), pageableCaptor.capture());
        assertEquals(20L, pageableCaptor.getValue().getOffset());
        assertEquals(11, pageableCaptor.getValue().getPageSize());
        assertEquals(List.of(), slice.items());
        assertFalse(slice.hasNext());
        verifyNoInteractions(mapper);
    }

    @Test
    void search_withDateUsesHalfOpenWholeDayRange() {
        TripEntity entity = mock(TripEntity.class);
        when(repository.search(eq(1L), eq(2L),
                eq(LocalDate.of(2026, 10, 25).atStartOfDay()),
                eq(LocalDate.of(2026, 10, 26).atStartOfDay()), any(Pageable.class)))
                .thenReturn(List.of(entity));
        when(mapper.toDomain(entity)).thenReturn(trip);
        TripRepositoryAdapter adapter = new TripRepositoryAdapter(repository, mapper);

        PageSlice<Trip> slice = adapter.search(1L, 2L, LocalDate.of(2026, 10, 25), 0, 20);

        assertEquals(List.of(trip), slice.items());
        assertFalse(slice.hasNext());
        verify(mapper).toDomain(entity);
    }

    @Test
    void searchPaginated_fetchesSizePlusOneWithExactPageOffsetAndSetsHasNext() {
        TripEntity e1 = mock(TripEntity.class);
        TripEntity e2 = mock(TripEntity.class);
        TripEntity e3 = mock(TripEntity.class);
        Trip t1 = mock(Trip.class);
        Trip t2 = mock(Trip.class);
        Trip t3 = mock(Trip.class);

        when(repository.search(isNull(), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(List.of(e1, e2, e3));
        when(mapper.toDomain(e1)).thenReturn(t1);
        when(mapper.toDomain(e2)).thenReturn(t2);
        when(mapper.toDomain(e3)).thenReturn(t3);

        TripRepositoryAdapter adapter = new TripRepositoryAdapter(repository, mapper);
        PageSlice<Trip> slice = adapter.search(null, null, null, 2, 2);

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).search(isNull(), isNull(), isNull(), isNull(), pageableCaptor.capture());

        assertInstanceOf(OffsetLimitPageable.class, pageableCaptor.getValue());
        assertEquals(4L, pageableCaptor.getValue().getOffset());
        assertEquals(3, pageableCaptor.getValue().getPageSize());

        assertEquals(List.of(t1, t2), slice.items());
        assertEquals(2, slice.page());
        assertEquals(2, slice.size());
        assertTrue(slice.hasNext());
    }
}
