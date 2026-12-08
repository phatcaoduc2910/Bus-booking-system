# EXPLAIN (ANALYZE, BUFFERS) Comparison — After V17 Indexes

- **Dataset:** 200 routes, 10,000 trips, 50,000 bookings (PostgreSQL 16)
- **Schema state:** Migration V1–V17 (`V17__add_performance_indexes.sql` applied)

## Summary Comparison

| Query | Plan Before V17 | Plan After V17 | Buffers (Before $\rightarrow$ After) | Execution Time (Before $\rightarrow$ After) |
|---|---|---|---|---|
| **Trip Search** (`GET /api/trips`) | `Seq Scan on trips` + `Sort` | `Bitmap Index Scan on idx_trips_route_status_departure` | 128 $\rightarrow$ **9** (-93.0%) | 0.492 ms $\rightarrow$ **0.051 ms** (9.6x faster) |
| **User Booking History** (`GET /api/users/me/bookings`) | `Seq Scan on bookings` + `Sort` | `Index Scan using idx_bookings_user_booked_at` (no sort) | 771 $\rightarrow$ **24** (-96.9%) | 5.314 ms $\rightarrow$ **0.029 ms** (183x faster) |

## 1. Trip Search Query (`GET /api/trips`)

```text
 Limit  (cost=20.07..20.08 rows=2 width=67) (actual time=0.036..0.037 rows=3 loops=1)
   Buffers: shared hit=9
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
   ->  Sort  (cost=20.03..20.04 rows=2 width=67) (actual time=0.035..0.035 rows=3 loops=1)
         Sort Key: t.departure_time, t.id
         Sort Method: quicksort  Memory: 25kB
         Buffers: shared hit=9
         ->  Nested Loop  (cost=4.33..20.02 rows=2 width=67) (actual time=0.018..0.027 rows=3 loops=1)
               Buffers: shared hit=9
               ->  Seq Scan on routes r  (cost=0.00..5.00 rows=1 width=8) (actual time=0.006..0.012 rows=1 loops=1)
                     Filter: ((origin_id = $0) AND (destination_id = $1))
                     Rows Removed by Filter: 199
                     Buffers: shared hit=4
               ->  Bitmap Heap Scan on trips t  (cost=4.33..14.99 rows=3 width=67) (actual time=0.011..0.014 rows=3 loops=1)
                     Recheck Cond: ((route_id = r.id) AND ((status)::text = 'SCHEDULED'::text) AND (departure_time >= '2026-12-10 00:00:00'::timestamp without time zone) AND (departure_time < '2026-12-11 00:00:00'::timestamp without time zone))
                     Heap Blocks: exact=3
                     Buffers: shared hit=5
                     ->  Bitmap Index Scan on idx_trips_route_status_departure  (cost=0.00..4.33 rows=3 width=0) (actual time=0.005..0.005 rows=3 loops=1)
                           Index Cond: ((route_id = r.id) AND ((status)::text = 'SCHEDULED'::text) AND (departure_time >= '2026-12-10 00:00:00'::timestamp without time zone) AND (departure_time < '2026-12-11 00:00:00'::timestamp without time zone))
                           Buffers: shared hit=2
 Planning:
   Buffers: shared hit=128
 Planning Time: 0.275 ms
 Execution Time: 0.051 ms
```

## 2. User Booking History Query (`GET /api/users/me/bookings`)

```text
 Limit  (cost=0.57..2.14 rows=20 width=94) (actual time=0.008..0.024 rows=20 loops=1)
   Buffers: shared hit=24
   InitPlan 1 (returns $0)
     ->  Limit  (cost=0.00..0.15 rows=1 width=8) (actual time=0.002..0.002 rows=1 loops=1)
           Buffers: shared hit=1
           ->  Seq Scan on users  (cost=0.00..10.70 rows=70 width=8) (actual time=0.002..0.002 rows=1 loops=1)
                 Buffers: shared hit=1
   ->  Index Scan using idx_bookings_user_booked_at on bookings  (cost=0.41..3929.73 rows=50000 width=94) (actual time=0.008..0.023 rows=20 loops=1)
         Index Cond: (user_id = $0)
         Buffers: shared hit=24
 Planning:
   Buffers: shared hit=68
 Planning Time: 0.075 ms
 Execution Time: 0.029 ms
```
