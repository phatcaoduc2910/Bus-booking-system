package com.example.busbooking.domain.model;

import java.util.List;

public record PageSlice<T>(
        List<T> items,
        int page,
        int size,
        boolean hasNext
) {
    public static <T> PageSlice<T> fromFetched(List<T> fetchedPlusOne, int page, int size) {
        boolean hasNext = fetchedPlusOne.size() > size;
        List<T> content = hasNext ? fetchedPlusOne.subList(0, size) : fetchedPlusOne;
        return new PageSlice<>(List.copyOf(content), page, size, hasNext);
    }
}
