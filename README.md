# Hệ thống đặt vé xe khách trực tuyến (Bus Booking System)

Bài tập lớn môn Kiến trúc phần mềm (Nhóm 4)

## Giới thiệu

Backend đặt vé xe khách trực tuyến viết bằng Java 21, Spring Boot 4.0.8, PostgreSQL 16 và Redis 7. Hệ thống tập trung giữ đúng số ghế trống theo sức chứa phương tiện, chống tạo vé trùng khi client gửi lại yêu cầu và tối ưu hiệu năng khi số lượng chuyến xe tăng lớn.

Dự án gồm hai pha:

- Pha 1: xây dựng hệ thống đầy đủ chức năng cốt lõi và đo tải mốc ban đầu. Xem chi tiết tại [README-phase1.md](README-phase1.md).
- Pha 2: cải tiến các thuộc tính chất lượng, phân tích kiến trúc theo môn học và đánh giá thực nghiệm trước/sau cải tiến. Chi tiết tại [docs/phase-2-report.md](docs/phase-2-report.md) và [docs/architecture-analysis.md](docs/architecture-analysis.md).

## Phạm vi Pha 1

- Tra cứu địa điểm, tìm kiếm và xem chi tiết chuyến xe công khai.
- Đăng ký tài khoản kèm xác minh email qua mã OTP (SMTP/Mailpit), đăng nhập nhận JWT và cập nhật hồ sơ.
- Đặt vé, xem lịch sử đặt vé và hủy booking của chính mình theo phân quyền `USER`.
- Quản trị nhà xe, phương tiện, địa điểm, tuyến đường, chuyến xe và tra cứu booking theo phân quyền `ADMIN` và `SUPER_ADMIN`.
- REST API, JSON, OpenAPI 3 / Swagger UI (không xây dựng giao diện frontend riêng).

Chi tiết nghiệp vụ và tài liệu Pha 1: [README-phase1.md](README-phase1.md) và [docs/01-overview-and-requirements.md](docs/01-overview-and-requirements.md).

## Pha 2

Pha 2 giữ nguyên nghiệp vụ của Pha 1, tập trung cải tiến hiệu năng, độ tin cậy, khả năng mở rộng ngang và khả năng bảo trì:

- Tách sạch tầng nghiệp vụ theo kiến trúc 4 tầng kết hợp Ports và Adapters; gỡ `@Service`/`@Transactional` khỏi `business/`, thay bằng `TransactionRunner` và khóa luật phụ thuộc bằng ArchUnit (`ArchitectureTest`).
- Phân trang `GET /api/trips` và `GET /api/users/me/bookings` (mặc định 20 dòng, tối đa 100), giữ nguyên body dạng mảng JSON và trả `X-Page`, `X-Size`, `X-Has-Next` theo chiến lược `size + 1` tránh `COUNT(*)`.
- Bổ sung 6 index trong `V17__add_performance_indexes.sql` cho truy vấn tìm chuyến và lịch sử đặt vé.
- Thêm lớp Redis cache đọc (TTL `10m`, cờ bật/tắt `APP_CACHE_ENABLED`) cho danh sách địa điểm và phần tĩnh của trang tìm chuyến; số ghế trống và trạng thái chuyến luôn đọc trực tiếp từ PostgreSQL theo khóa chính để tránh lệch ghế.
- Bỏ khóa `FOR UPDATE` dài trong `BookingService.create`, chuyển sang `UPDATE` trừ ghế có điều kiện (`available_seats >= :qty`) và tinh chỉnh HikariCP tối đa 16 kết nối.
- Bổ sung `Idempotency-Key` (`V18__add_booking_idempotency.sql`) dùng hai giao dịch kèm `attempt_token` và `stale_at` (60 giây) chống tạo vé trùng khi retry và chống kẹt khóa khi JVM gặp sự cố.
- Chuyển giới hạn tần suất (Throttling `429` + `Retry-After`) và cache xác thực người dùng JWT (TTL `5m`) sang Redis dùng chung để hỗ trợ chạy nhiều backend sau Nginx.
- Tích hợp Spring Boot Actuator (`/actuator/health`, `/actuator/prometheus`), Testcontainers (PostgreSQL 16 + Redis 7) và CI/CD GitHub Actions (test, build JAR, Trivy scan, đẩy image lên GHCR, Dependabot).

Báo cáo đo tải: [docs/phase-2-report.md](docs/phase-2-report.md). Phân tích kiến trúc theo môn học: [docs/architecture-analysis.md](docs/architecture-analysis.md). Nhật ký quyết định kiến trúc: [docs/architecture-decisions.md](docs/architecture-decisions.md).


## Kiến trúc và công nghệ

| Thành phần | Lựa chọn |
| --- | --- |
| Ngôn ngữ, framework | Java 21, Spring Boot 4.0.8, Spring Security |
| Truy cập dữ liệu | Spring Data JPA, Hibernate (`ddl-auto=validate`), Flyway (`V1`-`V18`) |
| Cơ sở dữ liệu | PostgreSQL 16 (HikariCP tối đa 16 kết nối) |
| Cache và trạng thái dùng chung | Redis 7 (`bb:cache:*`, `bb:auth:user:*`, `bb:ratelimit:*`) |
| Giám sát | Spring Boot Actuator, Micrometer Prometheus |
| Kiểm thử | JUnit 5, Testcontainers (PostgreSQL 16, Redis 7), ArchUnit |
| Build, đóng gói, CI | Maven Wrapper, Docker Compose, GitHub Actions, Trivy, GHCR |

Ứng dụng tổ chức theo kiểu Layered Architecture 4 tầng (`Presentation`, `Business`, `Persistence`, `Database`) kết hợp Ports và Adapters. Hai package `business/` và `domain/` không phụ thuộc Spring, JPA, Hibernate hay Servlet (kiểm soát tự động bằng `ArchitectureTest`):

![Luồng hoạt động trên kiến trúc 4 tầng Bus Booking System](docs/assets/luong-kien-truc.gif)

Bản trình chiếu: [Sơ đồ luồng tương tác](https://phatcaoduc2910.github.io/Bus-booking-system/interactive-flows.html).

Cấu trúc mã nguồn trong `src/main/java/com/example/busbooking/`:

- `api/`, `exception/`: tầng Presentation gồm REST controller, DTO, kiểm tra đầu vào (`@Valid`), ánh xạ header phân trang/idempotency và `GlobalExceptionHandler`.
- `business/`, `domain/`: tầng Business chứa các service nghiệp vụ thuần Java (`BookingService`, `IdempotentBookingService`, `TripService`, ...), model miền, ngoại lệ miền và các interface port (`business/port/`, `TransactionRunner`).
- `data/`: tầng Persistence triển khai các port bằng JPA adapter, `SpringTransactionRunner`, lớp Decorator cache Redis (`data/cache/`), và job định kỳ dọn khóa idempotency hết hạn (`data/scheduling/`).
- `security/`, `notification/`, `config/`: thành phần cross-cutting cho JWT stateless + cache người dùng Redis, Throttling bằng Lua script trên Redis, gửi OTP qua SMTP/Mailpit và cấu hình bean Spring.

PostgreSQL là nguồn dữ liệu gốc cho mọi nghiệp vụ ghi. Redis dùng chung để tăng tốc đường đọc và chia sẻ trạng thái giữa nhiều instance backend; nếu Redis không sẵn sàng, lớp cache đọc tự chuyển sang đọc thẳng PostgreSQL.

### Luồng đọc chuyến qua Redis cache

![Luồng đọc chuyến xe qua Redis Cache và đọc trực tiếp số ghế còn trống theo khóa chính](docs/assets/luong-doc-chuyen-cache.gif)

Mọi thao tác lưu `Location`, `Trip`, `Route`, `Vehicle`, `Operator` tăng `bb:cache:trips:ver` (`INCR`, O(1)) và xóa `bb:cache:locations:all` sau khi transaction ghi commit (`AFTER_COMMIT`). Đặt hoặc hủy vé không cần xóa cache vì số ghế trống luôn đọc trực tiếp theo khóa chính.

### Luồng đặt vé có Idempotency-Key

![Luồng đặt vé an toàn với UPDATE trừ ghế có điều kiện và Idempotency-Key V18](docs/assets/luong-dat-ve-idempotency.gif)

Khi gặp lỗi nghiệp vụ (như hết ghế `409 INSUFFICIENT_SEATS`) hoặc lỗi DB, hệ thống xóa dòng `IN_PROGRESS` của đúng `attempt_token` để client có thể thử lại. Nếu tiến trình cũ bị kẹt quá 60 giây (`stale_at`), lượt gửi lại chiếm khóa bằng `attempt_token` mới; lượt cũ nếu tiếp tục chạy sẽ bị rollback ở bước ghi `COMPLETED` nên không sinh hai vé.

## Bảo mật

- Xác thực stateless bằng JWT HS256 (khóa ký `JWT_SECRET` tách riêng với `EMAIL_OTP_SECRET`, yêu cầu tối thiểu 32 byte sau giải mã Base64); kết quả tra cứu tài khoản được cache trên Redis 5 phút (`bb:auth:user:{userId}`) và xóa ngay khi đổi quyền hoặc khóa tài khoản.
- Phân quyền theo 4 vai trò: Khách (tra cứu công khai, đăng ký/OTP), `USER` (đặt, xem, hủy booking của mình), `ADMIN` (quản lý danh mục, chuyến và tra cứu booking), `SUPER_ADMIN` (thêm quyền nâng/hạ vai trò giữa `USER` và `ADMIN`).
- Mật khẩu băm bằng BCrypt; OTP xác minh email không lưu dạng văn bản gốc; cấu hình `logServerErrorDetail=false` để không lộ dữ liệu hàng lỗi từ PostgreSQL.
- Chống brute-force và spam trên 4 endpoint `/api/auth/*` (`register`, `login`, `verify-email`, `resend-verification`) theo mẫu Throttling bằng Lua script trên Redis (`bb:ratelimit:{path}:{ip}`), trả `429 RATE_LIMITED` kèm header `Retry-After`.
- `/actuator/health` mở công khai với `show-details=never`; `/actuator/prometheus` yêu cầu JWT vai trò `ADMIN` hoặc `SUPER_ADMIN`.
- CI chạy Trivy quét lỗ hổng trên Docker image trước khi phát hành lên GHCR.

## Kết quả đo tải Pha 2

Các lượt đo thực hiện trên Kaggle CPU (4 vCPU, 1 backend JVM `-Xms256m -Xmx1024m`, PostgreSQL 16 chạy cùng máy, Locust `2.48.0`) với bộ dữ liệu 10.000 chuyến tại `load-tests/datasets/phase2_seed_10k.sql`. Bản trước chạy trên `phase1-baseline` (`fd6b5f3`, [Kaggle Version 5](https://www.kaggle.com/code/cphtcao/busbookingp2)), bản sau chạy trên `main` (`7cf3afc`, bật Redis 7 cùng máy và làm nóng JVM trước khi đo, [Kaggle Version 2](https://www.kaggle.com/code/cphtcao/busbooking-phase-2)).

| Kịch bản | RPS trước | RPS sau | p95 trước | p95 sau | Kết quả đối chiếu |
| --- | ---: | ---: | ---: | ---: | --- |
| Đọc danh sách và chi tiết chuyến (20 users) | 9,40 | 47,72 | 3.300 ms | 15 ms | Tổng hợp `Aggregated` tỷ lệ 3:1; lượt sau mặc định 20 chuyến/trang; CPU Java giảm 283,68% xuống 57,37% |
| Đặt vé phân tán nhiều chuyến (20 users) | 46,58 | 47,25 | 26 ms | 20 ms | 0 sai lệch ghế; CPU Java giảm 86,73% xuống 74,21% |
| S1: Tải đọc Zipf 80/20 (150 users) | 476,42 | 606,81 | 200 ms | 65 ms | Lượt sau bật phân trang, V17 và Redis cache; 0% lỗi |
| S2: 200 người tranh 40 ghế cuối (`Trip 10000`) | 160,92 | 108,83 | 1.100 ms | 1.799 ms | Cả hai bán đúng 40/40 ghế, còn 0 ghế (`409 INSUFFICIENT_SEATS` tính là phản hồi nghiệp vụ); điểm đánh đổi chưa có phép đo tách nguyên nhân |
| S3: Tải hỗn hợp có gửi lại sau 100 ms (100 users) | 348,84 | 364,36 | 77 ms | 62 ms | Before phát sinh 1.149 vé trùng; After replay đủ 1.254/1.254 yêu cầu gửi lại, 0 vé trùng |

Với S1, nghiên cứu cô lập 4 bước (Ablation Study) trên cùng một bản JAR `main` ghi nhận p95 và RPS lần lượt: baseline (`fd6b5f3`) đạt `200 ms` / `476,42 RPS`; bản `7cf3afc` tắt cache và gỡ 6 index `V17` đạt `140 ms` / `506,51 RPS` (gồm phân trang cùng các thay đổi khác của bản sau); khôi phục 6 index `V17` (tắt cache) đạt `88 ms` / `574,52 RPS`; bật thêm Redis cache đạt `65 ms` / `606,81 RPS`. Chi tiết phân tích và số liệu đầy đủ nằm trong [docs/phase-2-report.md](docs/phase-2-report.md).

![Đối chiếu mốc gốc Pha 1 (5 chuyến), Before/After (10.000 chuyến) và chống trùng vé S3](load-tests/results/phase2_after/phase2_phase1_scale_and_retry.png)

![So sánh Throughput và p95 Latency trên 5 kịch bản Before vs After](load-tests/results/phase2_after/phase2_before_after_throughput_latency.png)


![Ablation Study 4 bước trên kịch bản S1 Read-heavy Zipf 80/20](load-tests/results/phase2_after/phase2_ablation_4steps.png)


![So sánh Java CPU trung bình và RAM RSS tối đa Before vs After](load-tests/results/phase2_after/phase2_cpu_ram_comparison.png)


## Chạy backend và kiểm thử

Yêu cầu Docker Desktop (Linux containers) và JDK 21 (không cần cài Maven rời vì có `mvnw.cmd`). Hướng dẫn chi tiết cả chạy Docker Compose (`8086`) lẫn chạy Maven local (`8085`) xem tại [docs/06-running-guide.md](docs/06-running-guide.md); kịch bản trình diễn từng bước xem tại [docs/demo-script.md](docs/demo-script.md).

Khởi động nhanh bằng Docker Compose:

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.docker.example .env }
# Điền DB_PASSWORD, JWT_SECRET và EMAIL_OTP_SECRET vào .env (không commit .env)
docker compose up -d --build
docker compose ps
```

Sau khi các container ở trạng thái `healthy`:
- Swagger UI: `http://localhost:8086/swagger-ui/index.html`
- Health check: `http://localhost:8086/actuator/health`
- Mailpit UI: `http://localhost:8026`

Các biến môi trường chính của Pha 2:

| Biến | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `APP_CACHE_ENABLED` | `true` | Bật/tắt lớp Redis cache đọc cho `GET /api/locations` và `GET /api/trips` (dùng làm Feature Flag khi chạy Ablation) |
| `APP_CACHE_TTL` | `10m` | Thời gian sống của khóa cache danh mục trên Redis |
| `DB_POOL_MAX_SIZE` | `16` | Số kết nối tối đa của HikariCP (tối ưu cho môi trường 4 vCPU) |
| `AUTH_RATE_WINDOW_SECONDS` | `60` | Độ dài cửa sổ thời gian (giây) của bộ Throttling trên `/api/auth/*` |
| `AUTH_RATE_LOGIN_LIMIT`, `AUTH_RATE_REGISTER_LIMIT`, `AUTH_RATE_VERIFY_LIMIT`, `AUTH_RATE_RESEND_LIMIT` | `10`, `5`, `20`, `5` | Hạn mức tối đa mỗi IP trong một cửa sổ cho từng endpoint xác thực |

Chạy bộ kiểm thử tự động (Testcontainers tự bật PostgreSQL 16 và Redis 7, đạt `399/399` test gồm cả `ArchitectureTest`):

```powershell
.\mvnw.cmd test
```

Kiểm chứng mở rộng ngang 2 backend sau Nginx cùng một Redis ở local:

```powershell
python scripts/test-distributed-rate-limit.py --init-env
docker compose --env-file .env.ratelimit -f compose.ratelimit.yaml up -d --build
python scripts/test-distributed-rate-limit.py
docker compose --env-file .env.ratelimit -f compose.ratelimit.yaml down -v
```

## Tài liệu

| Tài liệu | Nội dung |
| --- | --- |
| [README-phase1.md](README-phase1.md) | Bản README gốc trước khi tối ưu Pha 2 (giữ nguyên mốc từ `phase1-baseline`) |
| [docs/architecture-analysis.md](docs/architecture-analysis.md) | Phân tích kiến trúc theo môn Kiến trúc phần mềm: kiểu kiến trúc, ADD, tactics, design patterns và giới hạn |
| [docs/phase-2-report.md](docs/phase-2-report.md) | Báo cáo Pha 2: điểm nghẽn, các cải tiến, kết quả Before/After, Ablation 4 bước và scale 2 backend |
| [docs/architecture-decisions.md](docs/architecture-decisions.md) | Nhật ký quyết định kiến trúc (ADR-01 đến ADR-07) |
| [docs/demo-script.md](docs/demo-script.md) | Kịch bản trình diễn trực tiếp trên Swagger UI và terminal |
| [docs/interactive-flows.html](docs/interactive-flows.html) | Trang trình chiếu tương tác bấm từng bước cho 3 sơ đồ kiến trúc và luồng xử lý |
| [docs/06-running-guide.md](docs/06-running-guide.md) | Hướng dẫn cài đặt Docker Compose, Maven local, biến môi trường, bootstrap `SUPER_ADMIN` và xử lý lỗi |
| [docs/04-api-design.md](docs/04-api-design.md) | Đặc tả REST API, phân quyền, phân trang và `Idempotency-Key` |
| [docs/openapi.json](docs/openapi.json) | Bản xuất OpenAPI tĩnh Pha 1; lấy bản mới có `Idempotency-Key` tại `/v3/api-docs` khi backend chạy |
| [docs/01-overview-and-requirements.md](docs/01-overview-and-requirements.md) | Tổng quan, tác nhân, yêu cầu chức năng và quy tắc nghiệp vụ |
| [docs/02-database-design.md](docs/02-database-design.md) | Thiết kế cơ sở dữ liệu, ERD, ràng buộc và lịch sử migration |
| [docs/03-system-architecture.md](docs/03-system-architecture.md) | Phân lớp, thành phần và hướng phụ thuộc |
| [docs/05-source-code-design.md](docs/05-source-code-design.md) | Tổ chức package, service, port và adapter |
| [docs/explain-analyze-v17-before.md](docs/explain-analyze-v17-before.md), [docs/explain-analyze-v17-after.md](docs/explain-analyze-v17-after.md) | Kế hoạch truy vấn `EXPLAIN (ANALYZE, BUFFERS)` trước và sau `V17` trên 10.000 chuyến |
| [load-tests/results/phase2_after/after_summary.json](load-tests/results/phase2_after/after_summary.json), [load-tests/results/phase2_before/before_summary.json](load-tests/results/phase2_before/before_summary.json) | Số liệu JSON tổng hợp Kaggle CPU (10.000 chuyến); log gốc tại [Kaggle Before v5](https://www.kaggle.com/code/cphtcao/busbookingp2) và [Kaggle After v2](https://www.kaggle.com/code/cphtcao/busbooking-phase-2) |
| [load-tests/README.md](load-tests/README.md), [load-tests/scripts/load_testing.md](load-tests/scripts/load_testing.md) | Kết quả baseline Pha 1 (5 chuyến) và hướng dẫn chạy kịch bản Locust |

## Trạng thái

| Hạng mục | Trạng thái |
| --- | --- |
| Nghiệp vụ đặt vé, hủy vé, quản trị danh mục, OTP và phân quyền 4 vai trò (Pha 1) | Đã hoàn thành |
| Kiến trúc 4 tầng thuần Java trong `business/`/`domain/` và kiểm thử ArchUnit (`ArchitectureTest`) | Đã hoàn thành |
| Phân trang `X-Page`/`X-Size`/`X-Has-Next` và 6 index `V17` | Đã hoàn thành |
| Redis cache đọc (tách phần tĩnh, đọc trực tiếp ghế còn trống theo PK, fallback DB, cờ `APP_CACHE_ENABLED`) | Đã hoàn thành |
| `UPDATE` trừ ghế có điều kiện, HikariCP 16 kết nối và `Idempotency-Key` (`V18`, `attempt_token`, dọn khóa 24h) | Đã hoàn thành |
| Throttling phân tán trên Redis (`429` + `Retry-After`) và JWT user cache 5 phút | Đã hoàn thành; xác minh trên 2 backend + Nginx local |
| Giám sát Actuator (`/actuator/health`, `/actuator/prometheus`) và Docker healthcheck | Đã hoàn thành |
| Bộ kiểm thử tự động (`.\mvnw.cmd test` với Testcontainers PG16 + Redis 7) | Đạt `399/399` test (3 lớp `*SmokeIT` chạy riêng) |
| Benchmark Kaggle CPU Before/After + Ablation 4 bước (10.000 chuyến) | Đã hoàn thành và công khai 2 phiên bản Kaggle |
| CI/CD GitHub Actions (test, build JAR, Trivy scan, đẩy GHCR) và Dependabot | Đã hoàn thành |
