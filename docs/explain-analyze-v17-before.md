# EXPLAIN (ANALYZE, BUFFERS) Baseline — Before V17 Indexes

- **Dataset:** 200 routes, 10,000 trips, 50,000 bookings (PostgreSQL 16)
- **Schema state:** Migration V1–V16 (deferred catalog indexes `idx_routes_destination_id`, `idx_trips_route_id`, `idx_vehicles_operator_id`, `idx_trips_vehicle_id`)

## 1. Trip Search Query (`GET /api/trips`)

```text
 Limit  (cost=307.60..307.61 rows=1 width=67) (actual time=0.480..0.481 rows=3 loops=1)
   Buffers: shared hit=128
   InitPlan 1 (returns $0)
     ->  Limit  (cost=0.00..0.02 rows=1 width=8) (actual time=0.001..0.001 rows=1 loops=1)
           Buffers: shared hit=1
           ->  Seq Scan on routes  (cost=0.00..4.00 rows=200 width=8) (actual time=0.001..0.001 rows=1 loops=1)
                 Buffers: shared hit=1
   InitPlan 2 (returns $1)
     ->  Limit  (cost=0.00..0.02 rows=1 width=8) (actual time=0.001..0.001 rows=1 loops=1)
           Buffers: shared hit=1
           ->  Seq Scan on routes routes_1  (cost=0.00..4.00 rows=200 width=8) (actual time=0.001..0.001 rows=1 loops=1)
                 Buffers: shared hit=1
   ->  Sort  (cost=307.56..307.56 rows=1 width=67) (actual time=0.479..0.479 rows=3 loops=1)
         Sort Key: t.departure_time, t.id
         Sort Method: quicksort  Memory: 25kB
         Buffers: shared hit=128
         ->  Nested Loop  (cost=0.00..307.55 rows=1 width=67) (actual time=0.070..0.473 rows=3 loops=1)
               Join Filter: (r.id = t.route_id)
               Rows Removed by Join Filter: 267
               Buffers: shared hit=128
               ->  Seq Scan on routes r  (cost=0.00..5.00 rows=1 width=8) (actual time=0.006..0.012 rows=1 loops=1)
                     Filter: ((origin_id = $0) AND (destination_id = $1))
                     Rows Removed by Filter: 199
                     Buffers: shared hit=4
               ->  Seq Scan on trips t  (cost=0.00..299.00 rows=284 width=67) (actual time=0.006..0.451 rows=270 loops=1)
                     Filter: ((departure_time >= '2026-12-10 00:00:00'::timestamp without time zone) AND (departure_time < '2026-12-11 00:00:00'::timestamp without time zone) AND ((status)::text = 'SCHEDULED'::text))
                     Rows Removed by Filter: 9730
                     Buffers: shared hit=124
 Planning:
   Buffers: shared hit=99
 Planning Time: 0.203 ms
 Execution Time: 0.492 ms
```

## 2. User Booking History Query (`GET /api/users/me/bookings`)

```text
 Limit  (cost=2725.63..2725.68 rows=20 width=94) (actual time=5.307..5.309 rows=20 loops=1)
   Buffers: shared hit=771
   InitPlan 1 (returns $0)
     ->  Limit  (cost=0.00..0.15 rows=1 width=8) (actual time=0.001..0.001 rows=1 loops=1)
           Buffers: shared hit=1
           ->  Seq Scan on users  (cost=0.00..10.70 rows=70 width=8) (actual time=0.001..0.001 rows=1 loops=1)
                 Buffers: shared hit=1
   ->  Sort  (cost=2725.48..2850.48 rows=50000 width=94) (actual time=5.307..5.308 rows=20 loops=1)
         Sort Key: bookings.booked_at DESC, bookings.id DESC
         Sort Method: top-N heapsort  Memory: 29kB
         Buffers: shared hit=771
         ->  Seq Scan on bookings  (cost=0.00..1395.00 rows=50000 width=94) (actual time=0.003..2.420 rows=50000 loops=1)
               Filter: (user_id = $0)
               Buffers: shared hit=771
 Planning:
   Buffers: shared hit=61
 Planning Time: 0.068 ms
 Execution Time: 5.314 ms
```
