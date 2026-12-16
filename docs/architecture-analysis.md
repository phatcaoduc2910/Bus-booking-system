# Phân tích kiến trúc theo môn Kiến trúc phần mềm

Backend `Bus Booking System` viết bằng Java 21 và Spring Boot 4.0.8, tổ chức theo kiến trúc phân lớp 4 tầng kết hợp Ports và Adapters, sử dụng PostgreSQL 16 làm nguồn dữ liệu gốc và Redis 7 dùng chung cho cache đọc, cache xác thực và giới hạn tần suất phân tán. Tài liệu này đối chiếu kiến trúc thực tế của hệ thống trên nhánh `main` với các chủ đề trọng tâm của môn Kiến trúc phần mềm: kiểu kiến trúc, quy trình thiết kế hướng thuộc tính (ADD / Microsoft), thuộc tính chất lượng cùng chiến thuật (tactics), các mẫu thiết kế (design patterns) và các giới hạn hiện tại.

## 1. Kiểu kiến trúc

Hệ thống áp dụng kiểu kiến trúc phân lớp (Layered Architecture Style) gồm 4 tầng logic (`Presentation`, `Business`, `Persistence`, `Database`), triển khai thành một tiến trình ứng dụng kết nối tới tầng cơ sở dữ liệu (PostgreSQL 16 và Redis 7).

| Kiểu kiến trúc | Mức độ áp dụng | Cách thể hiện trong mã nguồn |
| --- | --- | --- |
| Layered Architecture (4 tầng) | Chính | `api/` và `exception/` (Presentation), `business/` và `domain/` (Business), `data/` (Persistence), PostgreSQL 16 và Redis 7 (Database). |
| Ports and Adapters (tách biên lớp) | Chính | `business/port/` định nghĩa các interface (`TripRepository`, `BookingRepository`, `BookingIdempotencyRepository`, `TransactionRunner`, `EmailVerificationSender`). Các adapter trong `data/` và `notification/` triển khai port và được nối bean ở `config/`. |
| Request-based (đồng bộ) | Chính | Client gửi HTTP REST kèm JWT; mọi nghiệp vụ tìm chuyến, đặt vé, hủy vé và quản trị xử lý đồng bộ và trả kết quả ngay. |
| Pipeline (Filter chain) | Một phần | Chuỗi filter không trạng thái trong `security/` xử lý tuần tự từ ngoài vào trong (`AuthRateLimitFilter` -> `JwtAuthenticationFilter` -> Controller). |
| Service-based / Microservices / Event-driven / Microkernel | Không dùng | Hệ thống triển khai gọn trong một file JAR để đảm bảo giao dịch ACID tại PostgreSQL và giảm chi phí vận hành ở quy mô bài tập lớn. |

### Luật tương tác giữa các lớp và kiểm soát tự động

Trong thiết kế kiến trúc phân lớp, quy tắc phụ thuộc phải được kiểm soát để tránh tham chiếu vòng và tránh rò rỉ chi tiết hạ tầng vào nghiệp vụ. Thay vì chỉ quy ước bằng tài liệu, nhóm khóa luật phụ thuộc bằng kiểm thử tự động ArchUnit trong `src/test/java/com/example/busbooking/ArchitectureTest.java`:

1. `businessAndDomainMustNotDependOnFrameworks`: hai package `business..` và `domain..` không được import `org.springframework..`, `jakarta.persistence..`, `jakarta.servlet..` hay `org.hibernate..`. Toàn bộ annotation `@Service` và `@Transactional` đã được gỡ khỏi các lớp nghiệp vụ và chuyển sang đăng ký bean tại `config/` cùng cổng `TransactionRunner`.
2. `businessMustNotDependOnOuterLayers`: `business..` không được gọi ngược ra `api..`, `config..`, `data..`, `exception..`, `notification..` hay `security..`.
3. `domainMustNotDependOnOtherApplicationLayers`: `domain..` đứng độc lập hoàn toàn với mọi tầng ứng dụng khác.

### Tách mối quan tâm chung (Cross-Cutting Concerns)

Các mối quan tâm trải khắp hệ thống được tách khỏi tầng nghiệp vụ:

- Xác thực, phân quyền và chặn spam đặt trong `security/` (`SecurityConfig`, `JwtAuthenticationFilter`, `RedisCurrentUserCache`, `AuthRateLimitFilter`).
- Cache đọc đặt trong `data/cache/` theo mẫu Decorator bọc ngoài adapter repository (`CachingTripRepository`, `CachingLocationRepository`, các lớp `Invalidating*Repository`), nên `TripService` và `LocationService` không cần biết sự tồn tại của Redis.
- Xử lý ngoại lệ và ánh xạ sang HTTP status đặt tập trung trong `exception/GlobalExceptionHandler` và `exception/ApiErrorWriter`.

### Lưu ý tránh anti-pattern Architecture Sinkhole

Kiến trúc nhiều lớp dễ rơi vào tình trạng một lớp chỉ chuyển tiếp yêu cầu mà không tạo thêm giá trị (Architecture Sinkhole). Trong hệ thống hiện tại:

- Tầng `api/` chịu trách nhiệm kiểm tra dữ liệu đầu vào (`@Valid`), đọc header `Idempotency-Key`, ánh xạ DTO và gắn các header phân trang (`X-Page`, `X-Size`, `X-Has-Next`) hoặc `Idempotent-Replayed`.
- Tầng `business/` kiểm soát quy tắc nghiệp vụ, mở biên giao dịch qua `TransactionRunner` và bọc cơ chế idempotency trong `IdempotentBookingService`.
- Tầng `data/` chuyển đổi giữa entity JPA và model miền, đồng thời xử lý truy vấn tối ưu (`size + 1` tránh `COUNT(*)`), câu lệnh `UPDATE` trừ ghế có điều kiện và lớp cache Redis.
- Riêng một số luồng đọc/quản trị danh mục đơn giản (CRUD cơ bản của `Location`, `Operator`, `Vehicle`) vẫn có tỷ lệ chuyển tiếp cao; nhóm chấp nhận để giữ thống nhất cấu trúc biên và tách hoàn toàn JPA entity khỏi controller.

## 2. Quy trình thiết kế hướng thuộc tính (ADD / Microsoft)

Pha 2 không thêm tính năng nghiệp vụ rời rạc mà bám theo quy trình cải tiến hướng thuộc tính chất lượng:

1. Xác định điểm nghẽn (Key Issues) từ mốc Pha 1: trên bộ dữ liệu 10.000 chuyến, `GET /api/trips` tải toàn bộ bản ghi không phân trang và quét toàn bảng (`Seq Scan`), `POST /api/bookings` thiếu cơ chế chống trùng khi client gửi lại, `AuthRequestRateLimiter` lưu `HashMap` trong RAM nên không chia sẻ được hạn mức giữa nhiều backend, và tầng `business/` còn phụ thuộc Spring (`@Service`, `@Transactional`).
2. Xây dựng các hoạt cảnh chính (Key Scenarios) đo được bằng số: `S1` đọc nặng theo phân phối Zipf 80/20 (150 users), `S2` tranh chấp 40 ghế cuối (200 users), `S3` tải hỗn hợp kèm gửi lại sau 100 ms (100 users), và bài kiểm chứng mở rộng 2 backend sau Nginx ở local.
3. Chọn chiến thuật và cài đặt giải pháp (Candidate Solutions): phân trang `size + 1`, 6 index `V17`, Redis cache tách phần tĩnh và đọc trực tiếp số ghế còn trống, `UPDATE` trừ ghế có điều kiện, bảng `V18` cho `Idempotency-Key`, Redis Throttling + JWT user cache, Actuator/Prometheus và CI/CD.
4. Kiểm chứng bằng thực nghiệm (Generate and Test): đo Before trên `phase1-baseline` (`fd6b5f3`), đo After cùng Ablation 4 bước trên `main` (`7cf3afc`) và kiểm tra toàn vẹn số ghế, độ trùng vé cùng 399 test tự động.

## 3. Thuộc tính chất lượng và chiến thuật (Tactics)

| Thuộc tính chất lượng | Chiến thuật áp dụng | Hiện thực cụ thể |
| --- | --- | --- |
| Hiệu năng (Performance) | Giảm overhead truyền nhận, giảm thời gian đọc DB, duy trì bản sao dữ liệu | Phân trang mặc định 20 dòng (`size + 1` bỏ `COUNT(*)`); 6 index `V17` chuyển `Seq Scan` sang `Bitmap Index Scan` và `Index Scan`; Redis cache cho `GET /api/locations`, `GET /api/trips` (TTL `10m`) và `CurrentUserLoader` (TTL `5m`); giới hạn HikariCP tối đa 16 kết nối cho môi trường 4 vCPU. |
| Độ tin cậy và toàn vẹn (Reliability & Integrity) | Kiểm soát đồng thời, giao dịch DB ngắn, idempotency, phát hiện lỗi sớm, fallback | `UPDATE` trừ ghế có điều kiện (`available_seats >= :qty`) trong PostgreSQL; bảng `V18` với `UNIQUE(user_id, idempotency_key)` và `attempt_token` chống tạo vé trùng khi retry hoặc khi JVM gặp sự cố; Redis chết thì `CatalogCache` tự chuyển sang đọc thẳng PostgreSQL; Actuator `/actuator/health` kèm Docker healthcheck. |
| Khả năng mở rộng (Scalability) | Thiết kế ứng dụng không trạng thái (stateless), chia sẻ trạng thái qua kho ngoài | Xác thực stateless bằng JWT; chuyển toàn bộ bộ đếm hạn mức và cache từ bộ nhớ cục bộ sang Redis dùng chung; kiểm chứng thực tế với 2 container backend sau Nginx (`compose.ratelimit.yaml`). |
| Khả năng thay đổi (Modifiability) | Giảm coupling, tăng cohesion, đóng gói qua interface, kiểm soát phụ thuộc | Tách tầng nghiệp vụ thuần Java khỏi Spring/JPA qua `business/port/` và `TransactionRunner`; khóa luật kiến trúc bằng `ArchitectureTest`; bọc cache theo mẫu Decorator không làm bẩn mã nghiệp vụ. |
| Bảo mật (Security) | Xác thực tập trung, phân quyền theo vai trò, băm mật khẩu, chống brute-force, giảm lộ thông tin | JWT HS256 tách biệt khóa với OTP, mật khẩu băm BCrypt, phân quyền 4 vai trò (`Khách`, `USER`, `ADMIN`, `SUPER_ADMIN`), chặn vượt ngưỡng trên `/api/auth/*` trả `429` + `Retry-After`, tắt chi tiết lỗi DB (`logServerErrorDetail=false`), ẩn chi tiết `/actuator/health` và khóa `/actuator/prometheus` cho `ADMIN`/`SUPER_ADMIN`. |
| Khả năng triển khai và kiểm thử (Deployability & Testability) | Tự động hóa CI, container hóa, Feature Flags, kiểm thử với hạ tầng thật | GitHub Actions chạy 399 test (Testcontainers PostgreSQL 16 + Redis 7), đóng gói JAR, quét bảo mật Trivy và đẩy Docker image lên GHCR; cờ `APP_CACHE_ENABLED` bật/tắt cache không sửa code để chạy Ablation trên cùng một file JAR. |

## 4. Đối chiếu với các mẫu thiết kế kiến trúc (Design Patterns)

### Các mẫu đã áp dụng

| Mẫu thiết kế | Vị trí áp dụng trong hệ thống | Giải thích và kết quả |
| --- | --- | --- |
| Index Table | `V17__add_performance_indexes.sql` | Khôi phục 3 index khóa ngoại và bổ sung 3 composite index (`idx_routes_origin_dest_status`, `idx_trips_route_status_departure`, `idx_bookings_user_booked_at`). Trên tập 10.000 chuyến, `EXPLAIN` giảm thời gian tìm chuyến 9,6 lần và lịch sử đặt vé 183 lần; Ablation Bước 2 sang 3 giảm p95 từ `140 ms` xuống `88 ms`. |
| Throttling | `AuthRateLimitFilter`, `AuthRequestRateLimiter` | Phía server tự vệ trước lưu lượng đăng nhập/đăng ký quá ngưỡng bằng Lua script chạy trọn gói trên Redis (`bb:ratelimit:{path}:{ip}`). Khi vượt hạn mức, server từ chối với HTTP `429` và trả header `Retry-After` báo rõ thời gian chờ thử lại. Lưu ý tên lớp trong mã là `RateLimiter`, nhưng xét theo vai trò bên nhận tự vệ thì đây chính là mẫu **Throttling** (khác với Rate Limiting do bên gửi tự điều tốc). |
| Health Endpoint Monitoring | `application.properties`, `SecurityConfig`, `compose.yaml`, `compose.ratelimit.yaml` | Mở `/actuator/health` cho Docker và reverse proxy kiểm tra định kỳ mà không lộ chi tiết nội bộ (`show-details=never`); bảo vệ `/actuator/prometheus` bằng quyền `ADMIN`/`SUPER_ADMIN`. |
| Idempotent Receiver (điều kiện cho Retry) | `IdempotentBookingService`, `V18__add_booking_idempotency.sql` | Mẫu Retry chỉ an toàn với thao tác idempotent. Bảng `V18` lưu trạng thái `IN_PROGRESS`/`COMPLETED`, `attempt_token` và hash SHA-256 của 4 trường nghiệp vụ, cho phép client gửi lại sau lỗi mạng nhận đúng `201` cũ kèm `Idempotent-Replayed: true` (kịch bản S3 giảm vé trùng từ `1.149` xuống `0`). |
| Cache-Aside + Versioned Invalidation + Fallback | `CachingTripRepository`, `CachingLocationRepository`, `CatalogCache` | Lưu phần tĩnh của danh sách chuyến/địa điểm trên Redis (`TTL 10m`), xóa cache sau khi transaction ghi commit bằng `INCR bb:cache:trips:ver` (O(1)) và tự đọc thẳng PostgreSQL nếu Redis không sẵn sàng (`CatalogCacheRedisDownTest`). Số ghế còn trống và trạng thái chuyến luôn đọc trực tiếp từ DB theo khóa chính để tránh hiển thị số ghế cũ. |
| Feature Flags | `app.cache.enabled` (`APP_CACHE_ENABLED`), `@ConditionalOnProperty` | Cho phép bật/tắt toàn bộ lớp cache đọc qua biến môi trường mà không sửa hay build lại mã nguồn, phục vụ trực tiếp cho Ablation 4 bước trên một bản JAR duy nhất. |
| Gateway Routing (mức local) | `compose.ratelimit.yaml`, `docker/nginx-ratelimit.conf` | Nginx làm một điểm vào duy nhất định tuyến và cân bằng tải sang 2 container backend; backend chỉ tin header chuyển tiếp từ IP nội bộ của Nginx. |

### Các mẫu không áp dụng và lý do

| Mẫu thiết kế | Lý do không áp dụng ở phiên bản hiện tại |
| --- | --- |
| CQRS / Event Sourcing | Đặt vé yêu cầu tính nhất quán tức thời (strong consistency) cho số ghế còn lại; CQRS tách DB đọc/ghi theo eventual consistency dễ làm người dùng thấy còn ghế nhưng đặt bị từ chối `409`. Cách tách cache tĩnh kết hợp đọc trực tiếp `available_seats` từ DB theo khóa chính giải quyết gọn hơn mà không cần hai CSDL. |
| Database Sharding | Tập 10.000 chuyến cùng 6 index `V17` và Redis cache đã đạt p95 `65 ms` trên 4 vCPU; Sharding làm mất giao dịch cục bộ đơn giản trên PostgreSQL và tăng độ phức tạp không cần thiết. |
| Backends for Frontends (BFF), Anti-Corruption Layer (ACL), Ambassador, Sidecar | Hệ thống là một REST API dùng chung cho mọi client, không có nhiều loại giao diện khác biệt cấu trúc dữ liệu, không tích hợp hệ thống legacy khác mô hình và chưa tách thành nhiều microservice gọi nhau qua mạng. |
| Valet Key | Hệ thống không có chức năng tải lên tệp dung lượng lớn cần đẩy thẳng lên object storage. |
| Gateway Offloading (đầy đủ) / WAF | Xác thực JWT và Throttling hiện nằm trong chuỗi filter của Spring Security chứ chưa đẩy lên tầng Nginx hay gắn WAF ModSecurity. |
| Circuit Breaker / Bulkhead | Ứng dụng chưa gọi chuỗi downstream microservice phức tạp; phụ thuộc ngoài chính là Redis đã có cơ chế fallback đọc thẳng PostgreSQL và timeout `2s`. |
| Queue-Based Load Leveling / Publisher-Subscriber | Pha 1 chưa có nghiệp vụ gửi email xác nhận đặt vé, còn OTP đăng ký chỉ chạy sau khi commit với Mailpit nhẹ nên nhóm giữ luồng đồng bộ. Nếu mở rộng gửi email/thông báo đặt vé ở quy mô lớn về sau, nhóm sẽ đưa vào mô hình Publisher-Subscriber (RabbitMQ + consumer idempotent). |

## 5. Đánh đổi và giới hạn hiện tại

1. Đánh đổi ở kịch bản tranh chấp cục bộ (`S2`): khi 200 người đồng thời đặt 40 ghế cuối trên cùng một chuyến, cả bản trước và bản sau đều bán đúng 40/40 ghế với 0 sai lệch, nhưng p95 bản sau tăng từ `1.100 ms` lên `1.799 ms`. Bản sau đi qua thêm kiểm tra `Idempotency-Key` và các thay đổi tầng dưới; nhóm chưa chạy phép đo cô lập riêng cho `S2` nên ghi nhận đây là điểm đánh đổi cần tiếp tục phân tích.
2. Phạm vi Throttling: bộ chặn `429` hiện bảo vệ 4 endpoint `/api/auth/*` (nơi chịu chi phí BCrypt và rủi ro brute-force), chưa áp dụng giới hạn tốc độ riêng cho `GET /api/trips` hoặc `POST /api/bookings`.
3. Giám sát và vận hành còn thiếu: hệ thống chưa gắn `Correlation ID` (MDC) xuyên suốt log request, chưa cấu hình cảnh báo (alerting) trên Prometheus/Grafana, và pipeline CI hiện dừng ở bước đẩy Docker image lên GHCR (chưa có bước triển khai tự động CD lên máy chủ thực tế).
4. Tài liệu OpenAPI tĩnh: `docs/openapi.json` là bản xuất từ Pha 1; bản đặc tả mới nhất có `Idempotency-Key` được sinh trực tiếp tại `/v3/api-docs` khi ứng dụng chạy với `API_DOCS_ENABLED=true`.
