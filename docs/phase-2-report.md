# Báo cáo Pha 2: Cải tiến thuộc tính chất lượng hệ thống

Tài liệu này trình bày quá trình phân tích điểm nghẽn từ mốc Pha 1, các giải pháp cải tiến kiến trúc trong Pha 2 và kết quả đánh giá thực nghiệm trên môi trường Kaggle CPU (4 vCPU) với tập dữ liệu 10.000 chuyến xe. Phân tích kiến trúc theo nội dung môn học nằm trong [architecture-analysis.md](architecture-analysis.md), các quyết định thiết kế nằm trong [architecture-decisions.md](architecture-decisions.md).

## 1. Tóm tắt kết quả

Pha 2 giữ nguyên phạm vi nghiệp vụ cốt lõi của Pha 1 (đặt vé, hủy vé, tra cứu chuyến và quản trị danh mục) và tập trung nâng cấp các thuộc tính chất lượng: hiệu năng đọc, tính toàn vẹn khi đặt vé đồng thời và gửi lại yêu cầu, khả năng mở rộng ngang, khả năng thay đổi kiến trúc và tự động hóa kiểm thử/triển khai.

Kết quả đo đạc chính giữa bản Before (`phase1-baseline`, commit `fd6b5f3`) và bản After (`main`, commit `7cf3afc`) trên cùng phần cứng Kaggle 4 vCPU, cùng tập dữ liệu 10.000 chuyến và cùng công cụ Locust `2.48.0`:

- Đọc danh sách và chi tiết chuyến (`20 users`): thông lượng tăng từ `9,40` lên `47,72 RPS` (+407,7%), độ trễ p95 giảm từ `3.300 ms` xuống `15 ms` (-99,5%, nhanh hơn 220 lần), CPU Java trung bình giảm từ `283,68%` xuống `57,37%`, RAM RSS tối đa giảm từ `1.339` xuống `609 MiB`. Thông lượng trên 10.000 chuyến tiệm cận mốc gốc Pha 1 trên 5 chuyến (`48,01 RPS`).
- Đặt vé phân tán nhiều chuyến (`20 users`): thông lượng tăng nhẹ từ `46,58` lên `47,25 RPS`, p95 giảm từ `26 ms` xuống `20 ms` (-23,1%), CPU Java giảm từ `86,73%` xuống `74,21%`, 0 sai lệch ghế.
- Tải đọc nặng Zipf 80/20 (`S1`, `150 users`): thông lượng tăng từ `476,42` lên `606,81 RPS` (+27,4%), p95 giảm từ `200 ms` xuống `65 ms` (-67,5%), tỷ lệ lỗi `0%`. Nghiên cứu cô lập 4 bước (Ablation Study) ghi nhận hiệu năng cải thiện đơn điệu qua từng lớp: `200 ms -> 140 ms -> 88 ms -> 65 ms`.
- Tải hỗn hợp có gửi lại sau 100 ms (`S3`, `100 users`): thông lượng tăng từ `348,84` lên `364,36 RPS` (+4,4%), p95 giảm từ `77 ms` xuống `62 ms` (-19,5%), số booking tạo trùng khi client retry giảm từ `1.149` xuống `0` (trả lại phản hồi cũ kèm `Idempotent-Replayed: true` cho toàn bộ `1.254/1.254` yêu cầu lặp).
- Tranh chấp 40 ghế cuối (`S2`, `200 users`, mỗi người gửi một yêu cầu vào `Trip 10000`): cả hai bản đều bán đúng `40/40` ghế, còn `0` ghế, `160` yêu cầu nhận `409 INSUFFICIENT_SEATS`, `0` lỗi ngoài dự kiến và `0` sai lệch ghế. Tuy nhiên p95 bản sau tăng từ `1.100 ms` lên `1.799 ms` và thông lượng giảm từ `160,92` xuống `108,83 RPS`; đây là điểm đánh đổi chưa có phép đo tách nguyên nhân riêng.
- Kiểm thử và mở rộng: bộ test tự động đạt `399/399` test xanh (gồm Testcontainers PostgreSQL 16 + Redis 7 và `ArchitectureTest` bằng ArchUnit); cấu hình local 2 backend + Nginx + Redis (`compose.ratelimit.yaml`) đã xác minh dùng chung hạn mức Throttling và đồng bộ cache đọc qua Redis.

## 2. Hiện trạng Pha 1 và nguyên nhân gốc

Bộ đo tải Pha 1 chạy trên tập dữ liệu mẫu chỉ có 5 chuyến xe (`48,01 RPS`, `p95 6 ms` cho đọc chuyến), nên chưa bộc lộ nút cổ chai khi dữ liệu tăng trưởng. Khi nâng tập dữ liệu lên `10.000` chuyến (`load-tests/datasets/phase2_seed_10k.sql`) và kiểm tra mã nguồn cùng kế hoạch thực thi SQL, nhóm xác định năm vấn đề gốc:

1. Tải toàn bộ bảng không phân trang: `GET /api/trips` và `GET /api/users/me/bookings` không giới hạn kích thước trang. Khi có 10.000 chuyến, một lần gọi `GET /api/trips` phải đọc, ánh xạ DTO và tuần tự hóa JSON hàng nghìn bản ghi, đẩy CPU Java lên `283,68%`, RAM lên `1.339 MiB` và p95 lên `3.300 ms`.
2. Quét toàn bảng do thiếu index (`V1-V16`): các index tra cứu danh mục từng bị hoãn ở `V16` và thiếu composite index cho truy vấn tìm chuyến lẫn lịch sử đặt vé. Kết quả đo `EXPLAIN (ANALYZE, BUFFERS)` trên tập 200 tuyến, 10.000 chuyến, 50.000 booking ([trước V17](explain-analyze-v17-before.md) / [sau V17](explain-analyze-v17-after.md)) cho thấy:

| Truy vấn | Kế hoạch trước V17 | Kế hoạch sau V17 | Số buffer đọc (trước -> sau) | Thời gian thực thi (trước -> sau) |
| --- | --- | --- | --- | --- |
| Tìm chuyến (`GET /api/trips`) | `Seq Scan on trips` + `Sort` | `Bitmap Index Scan on idx_trips_route_status_departure` | `128 -> 9` (-93,0%) | `0,492 ms -> 0,051 ms` (9,6x) |
| Lịch sử đặt vé (`GET /api/users/me/bookings`) | `Seq Scan on bookings` + `Sort` | `Index Scan using idx_bookings_user_booked_at` (không sort) | `771 -> 24` (-96,9%) | `5,314 ms -> 0,029 ms` (183x) |

3. Không chống trùng khi client gửi lại: `POST /api/bookings` không hỗ trợ `Idempotency-Key`. Khi client gửi lại yêu cầu sau lỗi mạng hoặc timeout (mô phỏng ở kịch bản `S3`), bản Pha 1 tạo mới `1.149` booking trùng lặp.
4. Trạng thái nằm trong RAM của từng instance: `AuthRequestRateLimiter` dùng `HashMap` kèm `synchronized` trong tiến trình Java, và mọi yêu cầu có JWT đều truy vấn lại bảng `users` trong PostgreSQL. Khi mở rộng lên nhiều backend sau reverse proxy, hạn mức bị tách rời theo từng máy.
5. Rò rỉ phụ thuộc khung ứng dụng vào tầng nghiệp vụ: 6 service trong `business/service/` gắn trực tiếp `@Service` và `@Transactional` của Spring và không có kiểm thử kiến trúc tự động để ngăn vi phạm phụ thuộc giữa các lớp.

## 3. Các cải tiến triển khai trong Pha 2

1. Kiến trúc 4 tầng sạch và kiểm soát tự động: gỡ `@Service`/`@Transactional` khỏi `business/`, tạo cổng `TransactionRunner` (`inTransaction`, `inReadOnlyTransaction`, `inNewTransaction`), đăng ký bean ở `config/` và bổ sung `ArchitectureTest` bằng ArchUnit ([chi tiết](architecture-analysis.md#1-kiểu-kiến-trúc)).
2. Tối ưu đường đọc: thêm phân trang `?page=0&size=20` (tối đa `100`) giữ nguyên body mảng JSON và trả metadata qua `X-Page`, `X-Size`, `X-Has-Next` bằng chiến lược lấy `size + 1` dòng tránh `COUNT(*)`; bổ sung 6 index trong `V17__add_performance_indexes.sql`; bổ sung lớp cache Redis theo mẫu Decorator trong `data/cache/` (TTL `10m`, tăng phiên bản `bb:cache:trips:ver` sau commit, tự fallback sang PostgreSQL khi Redis lỗi, và đọc trực tiếp `available_seats`, `status` từ DB theo khóa chính để không lệch ghế).
3. Bảo vệ đường ghi và xử lý đồng thời: bỏ khóa `FOR UPDATE` dài trong `BookingService.create` sang đọc kiểm tra điều kiện rồi chạy `UPDATE` trừ ghế có điều kiện (`available_seats >= :qty`), tinh chỉnh HikariCP tối đa `16` kết nối cho 4 vCPU; tạo bảng `V18__add_booking_idempotency.sql` và `IdempotentBookingService` dùng 2 giao dịch với `attempt_token` và cơ chế chiếm lại khóa quá hạn `stale_at` 60 giây, kèm job dọn khóa hết hạn 24 giờ mỗi 30 phút.
4. Bảo mật phân tán, giám sát và tự động hóa: chuyển `AuthRequestRateLimiter` sang Lua script trên Redis (`bb:ratelimit:{path}:{ip}`) trả `429` + `Retry-After`, thêm cache `CurrentUserLoader` trên Redis (TTL `5m`, xóa ngay khi đổi quyền/khóa tài khoản), tích hợp Actuator (`/actuator/health` công khai không lộ chi tiết, `/actuator/prometheus` cho `ADMIN`/`SUPER_ADMIN`), chuẩn hóa Testcontainers cho 399 test và dựng GitHub Actions CI + Trivy + GHCR + Dependabot.

## 4. Phương pháp đo tải và kiểm chứng

### Môi trường và dữ liệu

Cả hai bản Before và After đều đo trên cùng cấu hình Kaggle CPU để giữ phần cứng cố định:

| Thành phần | Cấu hình đo |
| --- | --- |
| Máy chạy | Kaggle CPU (4 vCPU, Linux x86_64), chạy chung 1 backend JVM, PostgreSQL 16 và Locust |
| JVM | Amazon Corretto `21.0.13.1 LTS`, tham số `-Xms256m -Xmx1024m -Duser.timezone=UTC` |
| Cơ sở dữ liệu & cache | PostgreSQL 16 (Before không bật Redis; After bật Redis 7 cùng máy) |
| Công cụ đo | Locust `2.48.0`, `psutil 5.9.5` (lấy mẫu CPU/RAM riêng của tiến trình Java) |
| Tập dữ liệu | `load-tests/datasets/phase2_seed_10k.sql` (`SHA-256: 181100ff55829c77120f0f1c2bf7f39b536753b48bdee3e20e784b921fed6109`): 10 nhà xe, 50 địa điểm, 200 tuyến (20 tuyến nóng), 100 xe 40 chỗ, 10.000 chuyến, 1.000 tài khoản đã xác minh, 5.000 booking lịch sử |
| Bằng chứng công khai | Before (`fd6b5f3`): [Kaggle Version 5](https://www.kaggle.com/code/cphtcao/busbookingp2) (chạy 7m 25s); After + Ablation (`7cf3afc`): [Kaggle Version 2](https://www.kaggle.com/code/cphtcao/busbooking-phase-2) (chạy 11m 13s) |

### Kiểm soát sai lệch làm nóng JVM và toàn vẹn dữ liệu

- Với bản After, hai bước Ablation không cache (Bước 2 và Bước 3) chạy trên một JVM tắt cache sau giai đoạn làm nóng 35 giây. Tiến trình JVM chính bật cache (`APP_CACHE_ENABLED=true`) chạy lần lượt `GET 20u`, `POST 20u`, làm nóng 30 giây + `FLUSHALL` rồi đo Bước 4 (`S1`), tiếp tục làm nóng luồng idempotency + reset dữ liệu seed rồi đo `S2` và `S3`.
- Trước các kịch bản ghi `S2` và `S3`, database được nạp lại từ `phase2_seed_10k.sql` để đảm bảo trạng thái ban đầu giống nhau (5.000 booking gốc, `Trip 10000` đủ 40/40 ghế trống).
- Sau mỗi kịch bản ghi, script kiểm tra tự động trong DB xác nhận không có chuyến âm ghế (`negative_seat_trips = 0`), không có chuyến lệch cân bằng giữa `available_seats` và tổng ghế `CONFIRMED` (`seat_balance_mismatches = 0`), riêng `S2` kiểm tra bán đúng `40/40` ghế và `S3` đối chiếu số booking tạo mới với số booking logic để đếm chính xác số vé tạo trùng.

## 5. Kết quả Before vs After trên 5 kịch bản

| Kịch bản | Users / Thời gian | RPS trước | RPS sau | Thay đổi RPS | p95 trước | p95 sau | Thay đổi p95 | CPU Java trước -> sau | RAM RSS trước -> sau | Toàn vẹn / ghi chú |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |
| Đọc danh sách & chi tiết (`phase1_orig_get_u20`) | 20u / 60s | 9,40 | 47,72 | +407,7% | 3.300 ms | 15 ms | -99,5% | 283,68% -> 57,37% | 1.339 -> 609 MiB | 0% lỗi; tổng hợp `Aggregated` tỷ lệ 3:1; After mặc định 20 chuyến/trang |
| Đặt vé phân tán (`phase1_orig_post_u20`) | 20u / 60s | 46,58 | 47,25 | +1,4% | 26 ms | 20 ms | -23,1% | 86,73% -> 74,21% | 1.035 -> 685 MiB | 0% lỗi; 0 sai lệch ghế (`7.777` vs `7.821` tổng booking) |
| `S1`: Read-heavy Zipf 80/20 | 150u / 60s | 476,42 | 606,81 | +27,4% | 200 ms | 65 ms | -67,5% | 116,63% -> 101,55% | 669 -> 698 MiB | 0% lỗi; Redis bước 4 ghi nhận `4.937` keys, `27.750` hits |
| `S2`: Tranh 40 ghế cuối (`Trip 10000`) | 200u / 1 req | 160,92 | 108,83 | -32,4% | 1.100 ms | 1.799 ms | +63,5% | 6,25% -> 12,78% | 695 -> 715 MiB | Cả hai bán đúng `40/40` ghế, `160` nhận `409`, 0 lệch ghế |
| `S3`: Mixed + retry sau 100 ms | 100u / 60s | 348,84 | 364,36 | +4,4% | 77 ms | 62 ms | -19,5% | 118,58% -> 144,59% | 731 -> 752 MiB | Before: `1.149` vé trùng; After: `0` vé trùng (`1.254/1.254` replay) |

![Đối chiếu mốc gốc Pha 1 (5 chuyến), Before/After (10.000 chuyến) và chống trùng vé S3](../load-tests/results/phase2_after/phase2_phase1_scale_and_retry.png)
<sub>Bấm vào ảnh hoặc <a href="../load-tests/results/phase2_after/phase2_phase1_scale_and_retry.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

![So sánh Throughput và p95 Latency trên 5 kịch bản Before vs After](../load-tests/results/phase2_after/phase2_before_after_throughput_latency.png)
<sub>Bấm vào ảnh hoặc <a href="../load-tests/results/phase2_after/phase2_before_after_throughput_latency.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

![So sánh Java CPU trung bình và RAM RSS tối đa Before vs After](../load-tests/results/phase2_after/phase2_cpu_ram_comparison.png)
<sub>Bấm vào ảnh hoặc <a href="../load-tests/results/phase2_after/phase2_cpu_ram_comparison.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

### Nhận xét từng kịch bản

- Kịch bản đọc Pha 1 (`20 users`): ở 10.000 chuyến, bản Before sụp hiệu năng mạnh so với mốc 5 chuyến (`48,01 -> 9,40 RPS`, p95 tăng từ `6 ms` lên `3.300 ms`). Bản After đưa thông lượng về `47,72 RPS` và p95 về `15 ms`, giảm 80% tải CPU Java và hơn 54% RAM RSS.
- Kịch bản `S1` (80% truy vấn tập trung vào 20 tuyến nóng trong 3 ngày gần nhất, 20% trải đều 50 địa điểm trong 30 ngày): bản After xử lý `36.271` request trong 60 giây so với `28.458` request của Before với 0% lỗi. Do luôn đọc trực tiếp `available_seats` từ DB theo khóa chính, kết quả tìm chuyến không bị cũ số ghế.
- Kịch bản `S2` (200 người đồng thời đặt 40 ghế cuối trên `Trip 10000`): tính đúng dữ liệu được giữ tuyệt đối (`created_201 = 40`, `rejected_409_insufficient_seats = 160`, `unexpected_errors = 0`, `available_seats = 0`). Tuy nhiên p95 tăng từ `1.100 ms` lên `1.799 ms`. Vì bản After thay đổi đồng thời nhiều lớp trên đường ghi (thêm bảng `V18` / `IdempotentBookingService`, điều chỉnh pool HikariCP và tầng transaction) và nhóm chưa chạy phép đo cô lập riêng trên `S2`, báo cáo giữ nhận định trung thực đây là điểm đánh đổi về độ trễ dưới tranh chấp tập trung vào một dòng dữ liệu.
- Kịch bản `S3` (tải hỗn hợp đọc/ghi, sau khi `POST /api/bookings` trả `201`, 20% lượt chờ 100 ms rồi gửi lại cùng `Idempotency-Key` và body cũ): bản Before sinh ra `1.149` booking trùng trên `1.149` lần gửi lại. Bản After chặn triệt để toàn bộ `1.254` lần gửi lại (trả `201` kèm `Idempotent-Replayed: true`, `0` vé trùng) trong khi vẫn nhanh hơn Before cả về RPS (`+4,4%`) lẫn p95 (`-19,5%`) nhờ phần đọc được tăng tốc bởi phân trang, `V17` và Redis cache. Trường hợp 10 luồng gửi trùng key hoàn toàn song song (rơi vào trạng thái `IN_PROGRESS` trả `409`) được kiểm chứng riêng bằng JUnit `CountDownLatch` trong `BookingIdempotencyIntegrationTest`.

## 6. Nghiên cứu cô lập 4 bước (Ablation Study trên S1)

Để tách đóng góp của từng lớp tối ưu trên kịch bản `S1` (150 users, 60 giây, 10.000 chuyến, 0% lỗi ở cả 4 bước), nhóm giữ nguyên một file JAR build từ `main` cho các bước 2, 3, 4 theo [ADR-07](architecture-decisions.md#adr-07-chạy-ablation-4-bước-trên-một-file-jar-duy-nhất):

| Bước đo | Cấu hình chạy | Requests | Throughput (RPS) | p50 (ms) | p95 (ms) | p99 (ms) | CPU Java (%) | RAM RSS (MiB) |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Bước 1: Baseline | `phase1-baseline` (`fd6b5f3`), chưa phân trang, chưa `V17`, chưa cache | 28.458 | 476,42 | 67 | 200 | 240 | 116,63% | 668,98 |
| Bước 2: + Phân trang* | `main` (`7cf3afc`), `APP_CACHE_ENABLED=false`, `DROP INDEX` 6 index `V17` + `ANALYZE` | 30.308 | 506,51 (+6,3%) | 61 | 140 (-30,0%) | 240 | 95,27% | 666,10 |
| Bước 3: + Index `V17` | `main` (`7cf3afc`), `APP_CACHE_ENABLED=false`, tạo lại 6 index `V17` + `ANALYZE` | 34.299 | 574,52 (+20,6%) | 38 | 88 (-56,0%) | 110 | 79,14% | 658,41 |
| Bước 4: Full After (+ Redis cache) | `main` (`7cf3afc`), `APP_CACHE_ENABLED=true`, đủ 6 index `V17` | 36.271 | 606,81 (+27,4%) | 29 | 65 (-67,5%) | 90 | 101,55% | 698,21 |

<sub>*Bước 2 chạy bản build `main` tắt cache và gỡ 6 index `V17` nên bao gồm tác động của phân trang cùng các thay đổi khác của bản sau (như cấu hình HikariCP, JWT cache), chưa cô lập tuyệt đối riêng phân trang so với Bước 1.</sub>

![Ablation Study 4 bước trên kịch bản S1 Read-heavy Zipf 80/20](../load-tests/results/phase2_after/phase2_ablation_4steps.png)
<sub>Bấm vào ảnh hoặc <a href="../load-tests/results/phase2_after/phase2_ablation_4steps.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

Phân tích đóng góp từng nấc:

- Bước 1 -> Bước 2: p95 giảm `60 ms` (`-30,0%`), CPU giảm từ `116,63%` xuống `95,27%` nhờ cắt kích thước payload trả về còn tối đa 20 chuyến/trang (bù lại PostgreSQL vẫn phải quét bảng nên p99 vẫn giữ mức `240 ms`).
- Bước 2 -> Bước 3 (tác động thuần của 6 index `V17`): là bước cải thiện lớn nhất về truy vấn, đưa p95 từ `140 ms` xuống `88 ms`, p99 giảm hơn một nửa (`240 -> 110 ms`), CPU Java hạ xuống mức thấp nhất `79,14%` và RPS tăng thêm `+68,01 RPS`.
- Bước 3 -> Bước 4 (tác động thuần của Redis cache): p95 tiếp tục giảm từ `88 ms` xuống `65 ms` (-26,1% so với Bước 3), p50 giảm từ `38 ms` xuống `29 ms`, RPS vượt mốc `606,81 RPS`. Thống kê Redis sau Bước 4 (`db_verifications.json`) ghi nhận `4.937` key trong bộ nhớ, `27.750` `keyspace_hits` và `37.635` `keyspace_misses` (keyspace hit rate `42,44%` vì mỗi yêu cầu đọc kiểm tra cả khóa phiên bản `bb:cache:trips:ver` chưa tồn tại trước khi ghi admin và các truy vấn đuôi dài 20%). CPU Java ở Bước 4 tăng nhẹ lên `101,55%` do tiến trình xử lý nhiều hơn gần 2.000 request trong cùng 60 giây kèm tuần tự hóa/giải tuần tự hóa JSON với Redis.

## 7. Kiểm chứng mở rộng ngang 2 backend, kiểm thử và CI/CD

- Mở rộng ngang 2 backend local: bài test `compose.ratelimit.yaml` dựng 2 container `backend1`, `backend2` sau reverse proxy `nginx` dùng chung một PostgreSQL 16 và một Redis 7. Script `scripts/test-distributed-rate-limit.py` gửi các yêu cầu đăng nhập qua Nginx kèm header IP giả mạo (`X-Forwarded-For`, `X-Real-IP`, `Forwarded`) và gọi thẳng hai backend: xác nhận cả hai backend chia sẻ chung bộ đếm `bb:ratelimit:/api/auth/login:*`, trả `429` kèm `Retry-After` khi vượt hạn mức, bỏ qua IP giả mạo từ bên ngoài và đồng bộ xóa cache danh mục qua Redis.
- Kiểm thử hồi quy: lệnh `.\mvnw.cmd test` trên `main` tự động bật container PostgreSQL 16 và Redis 7 qua Testcontainers và vượt qua `399/399` test (unit test, integration test HTTP/JPA/Redis, concurrency `CountDownLatch` 10 luồng và `ArchitectureTest`). Ba lớp `*SmokeIT` được tách chạy riêng.
- CI/CD và an toàn chuỗi cung ứng: workflow `.github/workflows/ci.yml` tự động chạy 399 test, đóng gói JAR, build Docker image, quét lỗ hổng bằng Trivy (`exit-code: "0"`, ghi báo cáo trong log) và đẩy image lên GitHub Container Registry (GHCR) khi push lên `main`. File `.github/dependabot.yml` kiểm tra cập nhật định kỳ hàng tuần.

## 8. Giới hạn phép đo và hướng phát triển

1. Độ lặp phép đo: mỗi kịch bản trên Kaggle chạy 1 lượt 60 giây (sau làm nóng JVM) thay vì chạy lặp nhiều session độc lập để tính trung vị và khoảng tin cậy; tuy nhiên mức chênh lệch ở các kịch bản cải thiện lớn hơn nhiều so với dao động thông thường (`-99,5%` p95 ở GET 20u, `-67,5%` ở S1, `1.149 -> 0` vé trùng ở S3).
2. Môi trường đồng vị trí (co-located): backend, PostgreSQL, Redis và Locust chạy chung trên 1 máy Kaggle 4 vCPU nên không có độ trễ mạng thực tế và Locust tranh CPU với backend ở tải cao.
3. Cô lập nguyên nhân `S2`: cần bổ sung phép đo tách riêng chi phí của `IdempotentBookingService` và tinh chỉnh HikariCP trên `S2` để hiểu chính xác phần nào làm p95 tăng từ `1.100 ms` lên `1.799 ms`.
4. Các hạng mục kỹ thuật ngoài phạm vi Pha 2: bổ sung `Correlation ID` (MDC) và lọc dữ liệu nhạy cảm trên log, thiết lập quy tắc cảnh báo (alerting) trên Prometheus/Grafana, và hoàn thiện bước triển khai tự động (CD) từ GHCR lên máy chủ thực tế.
