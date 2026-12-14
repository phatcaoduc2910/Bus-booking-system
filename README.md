# Bus Booking System - Nền tảng đặt vé xe khách trực tuyến

Backend REST API đặt vé xe khách trực tuyến viết bằng Java 21, Spring Boot 4.0.8, PostgreSQL 16 và Redis 7, hỗ trợ tìm kiếm chuyến xe, đặt và hủy vé theo sức chứa thực tế của phương tiện cùng quản trị danh mục nhà xe, tuyến đường và lịch chạy.

---

## 1. Tổng quan Pha 1

Xem chi tiết phạm vi chức năng, kiến trúc ban đầu và kết quả đo tải Pha 1 tại [README-phase1.md](README-phase1.md).

---

## 2. Tổng quan Pha 2

Pha 2 nâng cấp chất lượng hệ thống trên nền ứng dụng Pha 1 theo bốn hướng chính: tách sạch tầng nghiệp vụ theo Clean Architecture (kiểm tra bằng ArchUnit), tối ưu đường đọc với phân trang, index V17 và Redis cache, bảo vệ đường ghi bằng cập nhật ghế nguyên tử cùng `Idempotency-Key` (V18), và bổ sung rate limit phân tán, giám sát Actuator/Prometheus cùng CI/CD.

| Vai trò | Phạm vi thao tác |
| --- | --- |
| Khách | Tìm kiếm và xem chi tiết chuyến xe, tra cứu địa điểm, đăng ký tài khoản và xác minh email qua OTP |
| `USER` | Đăng nhập, cập nhật hồ sơ, đặt vé, xem lịch sử và hủy booking của chính mình |
| `ADMIN` | Quản lý nhà xe, phương tiện, địa điểm, tuyến đường, chuyến xe và tra cứu booking toàn hệ thống |
| `SUPER_ADMIN` | Có toàn bộ quyền của `ADMIN` và được nâng hoặc hạ vai trò giữa `USER` và `ADMIN` |

### 2.1. Kiến trúc hệ thống (4-Layer Architecture)

Ứng dụng viết bằng Java 21 và Spring Boot 4.0.8, tổ chức theo kiến trúc 4 tầng (Presentation, Business, Persistence, Database) kết hợp Ports và Adapters:

```mermaid
flowchart LR
    Client["Client / Swagger"] --> Security["Security Filters\n(JWT & Redis Rate Limit)"]
    Security --> L1["1. Presentation\n(Controllers, DTO)"]
    L1 --> L2["2. Business\n(Services, Domain, Ports)"]
    L2 --> L3["3. Persistence\n(JPA Adapters, Redis Cache)"]
    L3 --> L4[("4. Database\n(PostgreSQL 16 & Redis 7)")]
    L2 -.-> SMTP["SMTP / Mailpit"]
    Prom["Prometheus"] -.-> Actuator["Actuator"]
```

| Tầng | Vai trò chính | Công nghệ / nâng cấp Pha 2 |
| --- | --- | --- |
| 1. Presentation (`api/`, `exception/`) | Nhận HTTP request, kiểm tra dữ liệu, trả JSON chuẩn | Spring WebMVC, DTO, `GlobalExceptionHandler` |
| 2. Business (`business/`, `domain/`) | Xử lý nghiệp vụ qua interface port và `TransactionRunner` | Java thuần, không import Spring/JPA (kiểm tra bằng ArchUnit) |
| 3. Persistence (`data/`) | Triển khai truy cập DB, transaction và lớp cache đọc | Spring Data JPA, Redis cache decorator, job dọn key hết hạn |
| 4. Database | Lưu dữ liệu giao dịch, cache đọc và hạn mức | PostgreSQL 16 (Flyway `V1`-`V18`, HikariCP max 16), Redis 7 |

Các thành phần trong `security/`, `notification/` và `config/` lo xác thực stateless JWT (cache user trên Redis 5 phút), băm mật khẩu BCrypt, gửi OTP qua SMTP/Mailpit, giới hạn tần suất trên Redis và mở Actuator tại `/actuator/health` công khai, `/actuator/prometheus` cho `ADMIN`/`SUPER_ADMIN`.

### 2.2. Tối ưu đường đọc (Phân trang, Index V17 và Redis Cache)

- `GET /api/trips` và `GET /api/users/me/bookings` phân trang mặc định `20` dòng mỗi trang (tối đa `100`), giữ nguyên response body dạng mảng JSON và trả thông tin trang qua các header `X-Page`, `X-Size`, `X-Has-Next`.
- Migration `V17` thêm 6 index cho truy vấn tìm chuyến và lịch sử đặt vé ([EXPLAIN trước](docs/explain-analyze-v17-before.md) / [sau V17](docs/explain-analyze-v17-after.md)), tránh quét toàn bảng trên 10.000 chuyến.
- Redis lưu cache danh sách địa điểm và phần ít thay đổi của trang tìm chuyến với TTL `10m`, tự xóa sau khi transaction ghi commit và có thể tắt bằng `APP_CACHE_ENABLED=false`. Số ghế trống và trạng thái chuyến vẫn đọc trực tiếp theo khóa chính từ PostgreSQL để tránh lệch ghế.

### 2.3. Xử lý đặt vé đồng thời và Idempotency-Key (V18)

- Khi tạo booking, `POST /api/bookings` đọc thông tin chuyến để kiểm tra điều kiện trước, sau đó mới khóa ở bước trừ ghế có điều kiện trong transaction.
- Header tùy chọn `Idempotency-Key` (lưu ở bảng `V18`) ngăn tạo vé trùng khi client gửi lại yêu cầu. Gửi lại cùng key và cùng nội dung sẽ nhận về `201 Created` với booking cũ kèm `Idempotent-Replayed: true`, không trừ ghế lần hai. Key đang xử lý trả `409`, trùng key nhưng khác nội dung trả `422`, key không hợp lệ trả `400` ([chi tiết hợp đồng](docs/04-api-design.md#434-booking)). Bản ghi quá 24 giờ được job tự dọn mỗi 30 phút.

### 2.4. Kiểm thử, chạy hai backend local và CI/CD

Hướng dẫn cài đặt Docker Compose (cổng `8086`), chạy Maven local (cổng `8085`) và cấu hình biến môi trường xem tại [docs/06-running-guide.md](docs/06-running-guide.md).

- Chạy `.\mvnw.cmd test` để Testcontainers tự bật PostgreSQL 16 và Redis 7 cho integration test. Bộ test mặc định trên `main` đạt 399/399 test (gồm unit test, integration test và `ArchitectureTest`); 3 lớp `*SmokeIT` chạy riêng.
- File `compose.ratelimit.yaml` dựng 2 backend sau Nginx cùng một Redis ở local. Script `scripts/test-distributed-rate-limit.py` kiểm tra việc dùng chung hạn mức đăng nhập và bỏ qua IP giả mạo; bài test này tách riêng với benchmark 1 backend trên Kaggle.
- Workflow [`.github/workflows/ci.yml`](.github/workflows/ci.yml) chạy 399 test, đóng gói JAR, quét Trivy (`exit-code: "0"`, chỉ in báo cáo trong log) và đẩy Docker image lên GHCR khi push vào `main`. File [`.github/dependabot.yml`](.github/dependabot.yml) kiểm tra cập nhật hàng tuần.

### 2.5. Kết quả đo tải (Kaggle CPU)

Các lượt đo thực hiện trên Kaggle CPU (4 vCPU, 1 backend JVM `-Xms256m -Xmx1024m`, PostgreSQL chạy cùng máy) với bộ dữ liệu 10.000 chuyến tại `load-tests/datasets/phase2_seed_10k.sql`. Bản trước chạy trên `phase1-baseline` (`fd6b5f3`, [Kaggle Version 5](https://www.kaggle.com/code/cphtcao/busbookingp2)), bản sau chạy trên `main` (`7cf3afc`, bật Redis 7 cùng máy và làm nóng JVM trước khi đo, [Kaggle Version 2](https://www.kaggle.com/code/cphtcao/busbooking-phase-2)).

| Kịch bản | RPS trước | RPS sau | p95 trước | p95 sau | Kết quả đối chiếu |
| --- | ---: | ---: | ---: | ---: | --- |
| Đọc danh sách và chi tiết chuyến (20 users) | 9,40 | 47,72 | 3.300 ms | 15 ms | Tổng hợp `Aggregated` của `get_trip_locust.py` (tỷ lệ 3:1); lượt sau mặc định 20 chuyến/trang; CPU Java giảm 283,68% xuống 57,37% |
| Đặt vé phân tán nhiều chuyến (20 users) | 46,58 | 47,25 | 26 ms | 20 ms | 0 sai lệch ghế; CPU Java giảm 86,73% xuống 74,21% |
| S1: Tải đọc Zipf 80/20 (150 users) | 476,42 | 606,81 | 200 ms | 65 ms | Lượt sau bật phân trang, V17 và Redis cache; 0% lỗi |
| S2: 200 người, mỗi người gửi một yêu cầu tranh 40 ghế cuối | 160,92 | 108,83 | 1.100 ms | 1.799 ms | Cả hai lượt bán đúng 40/40 ghế, còn 0 ghế (`409 INSUFFICIENT_SEATS` tính là phản hồi nghiệp vụ); chưa có phép đo riêng tách nguyên nhân tăng p95 |
| S3: Tải hỗn hợp có gửi lại sau 100 ms (100 users) | 348,84 | 364,36 | 77 ms | 62 ms | Lượt trước phát sinh 1.149 booking trùng; lượt sau nhận 1.254 yêu cầu gửi lại sau `201`, trả kết quả cũ cho cả 1.254 và không tạo booking trùng |

Với S1, phép đo bốn bước ghi nhận p95 và RPS lần lượt: baseline (`fd6b5f3`) đạt `200 ms` / `476,42 RPS`; mã `7cf3afc` tắt cache đọc và gỡ 6 index V17 đạt `140 ms` / `506,51 RPS` (gồm phân trang cùng các thay đổi khác của bản sau, chưa cô lập riêng phân trang); khôi phục 6 index V17 (tắt cache) đạt `88 ms` / `574,52 RPS`; bật thêm Redis cache đạt `65 ms` / `606,81 RPS`.

![Đối chiếu mốc gốc Pha 1 (5 chuyến), Before/After (10.000 chuyến) và chống trùng vé S3](load-tests/results/phase2_after/phase2_phase1_scale_and_retry.png)
<sub>Bấm vào ảnh hoặc <a href="load-tests/results/phase2_after/phase2_phase1_scale_and_retry.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

![So sánh Throughput và p95 Latency trên 5 kịch bản Before vs After](load-tests/results/phase2_after/phase2_before_after_throughput_latency.png)
<sub>Bấm vào ảnh hoặc <a href="load-tests/results/phase2_after/phase2_before_after_throughput_latency.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

![Ablation Study 4 bước trên kịch bản S1 Read-heavy Zipf 80/20](load-tests/results/phase2_after/phase2_ablation_4steps.png)
<sub>Bấm vào ảnh hoặc <a href="load-tests/results/phase2_after/phase2_ablation_4steps.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

![So sánh Java CPU trung bình và RAM RSS tối đa Before vs After](load-tests/results/phase2_after/phase2_cpu_ram_comparison.png)
<sub>Bấm vào ảnh hoặc <a href="load-tests/results/phase2_after/phase2_cpu_ram_comparison.png?raw=true">mở ảnh gốc (phóng to)</a></sub>

### 2.6. Tài liệu chi tiết và giới hạn hiện tại

| Tài liệu | Nội dung |
| --- | --- |
| [README Pha 1](README-phase1.md) | Bản README gốc trước khi tối ưu Pha 2 (giữ nguyên mốc từ `phase1-baseline`) |
| [Hướng dẫn cài đặt và chạy](docs/06-running-guide.md) | Cài đặt Docker Compose, chạy Maven local, biến môi trường, bootstrap `SUPER_ADMIN`, kiểm thử 2 backend, xử lý lỗi và [cấu hình cache/idempotency](docs/06-running-guide.md#cache-đọc-và-idempotency-key) |
| [Thiết kế API](docs/04-api-design.md) | Hợp đồng endpoint, phân quyền, phân trang và `Idempotency-Key` |
| [OpenAPI JSON (tĩnh)](docs/openapi.json) | Bản xuất tĩnh Pha 1 (còn `/error`, chưa có `Idempotency-Key`); dùng `/v3/api-docs` khi backend chạy để lấy bản mới |
| [Tổng quan và yêu cầu hệ thống](docs/01-overview-and-requirements.md) | Yêu cầu chức năng, tác nhân và quy tắc nghiệp vụ |
| [Thiết kế database](docs/02-database-design.md) | ERD, ràng buộc dữ liệu và lịch sử migration |
| [Kiến trúc hệ thống](docs/03-system-architecture.md) | Phân lớp, thành phần và hướng phụ thuộc |
| [Tổ chức mã nguồn](docs/05-source-code-design.md) | Cấu trúc package, service, port và adapter |
| [EXPLAIN trước V17](docs/explain-analyze-v17-before.md) và [sau V17](docs/explain-analyze-v17-after.md) | Kế hoạch truy vấn `EXPLAIN (ANALYZE, BUFFERS)` trên 10.000 chuyến |
| [Dữ liệu đo tải Pha 2](load-tests/results/phase2_after/after_summary.json) và [mốc Before](load-tests/results/phase2_before/before_summary.json) | Số liệu JSON tổng hợp Kaggle CPU (10.000 chuyến, Before vs After và Ablation 4 bước); log và output gốc lưu tại [Kaggle Before v5](https://www.kaggle.com/code/cphtcao/busbookingp2) và [Kaggle After v2](https://www.kaggle.com/code/cphtcao/busbooking-phase-2) |
| [Kết quả đo tải Pha 1](load-tests/README.md) và [Hướng dẫn Locust](load-tests/scripts/load_testing.md) | Baseline Pha 1 (5 chuyến) và hướng dẫn tái lập kịch bản đo tải |

Các hạng mục chưa triển khai ở bản hiện tại gồm gắn mã liên kết request (Correlation ID / MDC) và lọc dữ liệu nhạy cảm trên log, cảnh báo (alerting) kèm metric chờ khóa DB riêng, và bước triển khai tự động (CD) từ GHCR lên máy chủ thực tế.
