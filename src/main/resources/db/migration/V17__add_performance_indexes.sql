-- V17: Restore catalog foreign-key lookup indexes deferred in V16 and add
-- composite indexes for trip search and user booking history queries.

SET LOCAL lock_timeout = '5s';

-- 1. Restore catalog foreign-key join indexes from V14/V15
CREATE INDEX idx_routes_destination_id
    ON public.routes (destination_id);

CREATE INDEX idx_vehicles_operator_id
    ON public.vehicles (operator_id);

CREATE INDEX idx_trips_vehicle_id
    ON public.trips (vehicle_id);

-- 2. Composite index for route lookup by origin, destination, and active status
CREATE INDEX idx_routes_origin_dest_status
    ON public.routes (origin_id, destination_id, status);

-- 3. Composite index for trip search (covers route_id prefix lookups, status filter,
--    departure_time range scan, and pre-sorted pagination by departure_time ASC, id ASC)
CREATE INDEX idx_trips_route_status_departure
    ON public.trips (route_id, status, departure_time ASC, id ASC);

-- 4. Composite index for user booking history sorted by newest first
CREATE INDEX idx_bookings_user_booked_at
    ON public.bookings (user_id, booked_at DESC, id DESC);
