# Nhật ký quyết định kiến trúc (ADR)

Tài liệu này tổng hợp các quyết định kiến trúc chính đã được nhóm thống nhất và triển khai trong Pha 2 của `Bus Booking System`, bao gồm bối cảnh, các phương án đã cân nhắc, lựa chọn cuối cùng và hệ quả kỹ thuật.

## Tổng hợp nhanh

| Mã | Quyết định | Lựa chọn chốt | Trạng thái |
| --- | --- | --- | --- |
| ADR-01 | Kho dùng chung cho rate limit, JWT cache và catalog cache | Dùng chung một Redis 7 thay cho Caffeine cục bộ | Đã triển khai |
| ADR-02 | Chiến lược cache `GET /api/trips` và độ chính xác số ghế | Cache phần tĩnh trên Redis (`TTL 10m`), luôn đọc trực tiếp `available_seats` và `status` từ DB theo PK | Đã triển khai |
| ADR-03 | Cơ chế `Idempotency-Key` chống trùng vé và chống kẹt khi JVM crash | Bảng `V18` với 2 transaction (`REQUIRES_NEW` + `REQUIRED`), `attempt_token` và `stale_at` 60 giây | Đã triển khai |
| ADR-04 | Hợp đồng phân trang cho `GET /api/trips` và `GET /api/users/me/bookings` | Giữ nguyên body `List<...>`, trả `X-Page`, `X-Size`, `X-Has-Next` bằng chiến lược `size + 1` | Đã triển khai |
| ADR-05 | Giữ tầng nghiệp vụ thuần Java | Gỡ `@Service`/`@Transactional`, dùng `TransactionRunner` và khóa bằng ArchUnit | Đã triển khai |
| ADR-06 | Phạm vi gửi email đặt vé và OTP bất đồng bộ | Không thêm email đặt vé và giữ OTP đồng bộ sau commit | Đã chốt bỏ |
| ADR-07 | Phương pháp chạy Ablation 4 bước với `ddl-auto=validate` | Dùng một JAR duy nhất từ `main`, bật/tắt `APP_CACHE_ENABLED` và `DROP/CREATE` index `V17` | Đã thực nghiệm |

---

## ADR-01: Chọn Redis 7 dùng chung thay vì Caffeine cục bộ

- Bối cảnh: Pha 1 dùng `HashMap` đồng bộ trong RAM (`synchronized`) cho `AuthRequestRateLimiter`. Khi chạy từ 2 backend trở lên sau Nginx, mỗi container giữ một bộ đếm riêng nên hạn mức bị nhân đôi; tương tự, nếu cache danh mục dùng Caffeine cục bộ thì khi `ADMIN` sửa chuyến trên node A, node B vẫn trả dữ liệu cũ cho đến khi hết TTL.
- Phương án cân nhắc:
  1. Dùng Caffeine cục bộ cho cache đọc và Redis riêng cho rate limit.
  2. Dùng chung một Redis 7 cho cả 3 nhóm: Throttling (`bb:ratelimit:*`), JWT user cache (`bb:auth:user:*`) và Catalog cache (`bb:cache:*`), phân tách bằng tiền tố key.
- Quyết định: Chọn phương án 2. Tất cả các module tiêm chung `RedisConnectionFactory` / `StringRedisTemplate` từ Spring Boot và tự quản lý định dạng tuần tự hóa theo tiền tố key riêng.
- Hệ quả: Giảm một thư viện phụ thuộc, đồng bộ tức thời giữa nhiều backend sau Nginx (đã kiểm chứng trên `compose.ratelimit.yaml`). Đổi lại, mọi lượt đọc cache tốn một vòng mạng nội bộ sang Redis thay vì đọc RAM trong tiến trình, nhưng vẫn nhanh hơn nhiều so với truy vấn join nhiều bảng trên PostgreSQL.

## ADR-02: Tách cache tĩnh và đọc trực tiếp số ghế còn trống theo khóa chính

- Bối cảnh: Kết quả `GET /api/trips` chứa cả thông tin ít thay đổi (tuyến, bến đi/đến, nhà xe, loại xe, giá, giờ xuất phát) lẫn dữ liệu biến động sau từng lượt đặt vé (`available_seats`, `status`).
- Phương án cân nhắc:
  1. Cache nguyên toàn bộ phản hồi `GET /api/trips` với TTL ngắn (ví dụ 1 đến 5 giây), chấp nhận số ghế hiển thị cũ trong khoảng TTL đó.
  2. Xóa cache `trips` sau mỗi lượt đặt hoặc hủy vé.
  3. Cache phần tĩnh của trang kết quả trên Redis (`TTL 10m`, khóa theo phiên bản `bb:cache:trips:{ver}:...`), sau đó truy vấn trực tiếp `SELECT id, available_seats, status FROM trips WHERE id IN (:ids)` cho tối đa 20 chuyến trên trang. Chỉ tăng `bb:cache:trips:ver` (`INCR`, O(1)) sau khi transaction ghi commit khi có thao tác lưu `Location`, `Trip`, `Route`, `Vehicle` hoặc `Operator`.
- Quyết định: Chọn phương án 3.
- Hệ quả: Tránh hoàn toàn tình trạng người dùng nhìn thấy chuyến "còn ghế" trong cache rồi bấm đặt nhận `409 INSUFFICIENT_SEATS` (điểm yếu điển hình của phương án 1), đồng thời giữ tỷ lệ hit cache cao dưới tải hỗn hợp có nhiều lượt đặt vé (tránh cache thrashing của phương án 2). Riêng `GET /api/locations?q=` lưu danh sách địa điểm vào `bb:cache:locations:all` và lọc trên RAM bằng cách hạ chữ thường từng code point theo đúng thứ tự DB trả về (có `LocationSearchFilterDatabaseTest` đối chiếu trực tiếp với PostgreSQL). Nếu Redis sập, `CatalogCache` tự fallback đọc thẳng PostgreSQL.

## ADR-03: Thiết kế `Idempotency-Key` 2 transaction với `attempt_token` và `stale_at`

- Bối cảnh: Khi mạng chập chờn hoặc client gửi lại `POST /api/bookings`, hệ thống Pha 1 không nhận diện được yêu cầu trùng và tạo thêm booking mới (đo trên kịch bản S3 phát sinh `1.149` booking trùng). Ngoài ra, nếu một tiến trình chết giữa chừng sau khi ghi trạng thái `IN_PROGRESS`, khóa có thể bị kẹt vĩnh viễn.
- Phương án cân nhắc:
  1. Kiểm tra và ghi khóa idempotency cùng trong một transaction với `BookingService.create`. Khi đó hai request trùng đến đồng thời không thấy trạng thái `IN_PROGRESS` cho đến khi request đầu commit.
  2. Tách 2 bước: bước 1 dùng `TransactionRunner.inNewTransaction` (`REQUIRES_NEW`) chèn bản ghi `IN_PROGRESS` kèm `attempt_token` (UUID ngẫu nhiên), `request_hash` (SHA-256 trên 4 trường nghiệp vụ chuẩn hóa: `tripId`, `quantity`, `passengerName`, `passengerPhone`), `stale_at` (`+60s`) và `expires_at` (`+24h`); bước 2 dùng `inTransaction` (`REQUIRED`) gọi `BookingService.create` rồi cập nhật `COMPLETED` + `response_json` với điều kiện khớp đúng `attempt_token`.
- Quyết định: Chọn phương án 2, phạm vi duy nhất theo từng người dùng `UNIQUE(user_id, idempotency_key)` trong `V18__add_booking_idempotency.sql`.
- Quy tắc phản hồi và xử lý sự cố:
  - Khóa rỗng hoặc dài quá 255 ký tự trả `400 VALIDATION_ERROR`.
  - Gửi lại khóa đã `COMPLETED` với cùng nội dung trả `201 Created`, nguyên bản JSON snapshot đã lưu và header `Idempotent-Replayed: true` (không trừ ghế lần hai và không đọc lại trạng thái sau khi hủy).
  - Trùng khóa nhưng khác nội dung trả `422 IDEMPOTENCY_KEY_PAYLOAD_MISMATCH`.
  - Yêu cầu đến khi lượt đầu còn `IN_PROGRESS` (chưa quá `stale_at`) trả `409 IDEMPOTENCY_IN_PROGRESS`.
  - Khi gặp lỗi (cả lỗi nghiệp vụ như hết ghế lẫn lỗi DB), xóa dòng `IN_PROGRESS` của đúng `attempt_token` để người dùng có thể thử lại với cùng key.
  - Nếu JVM gặp sự cố khiến khóa kẹt quá `stale_at` (60 giây), lượt gửi lại chiếm lại khóa bằng `attempt_token` mới; nếu lượt cũ vẫn sống và chạy chậm đến bước cập nhật `COMPLETED`, điều kiện kiểm tra `attempt_token` không khớp nên transaction cũ rollback hoàn toàn, không tạo 2 vé.
  - Job định kỳ mỗi 30 phút dọn các bản ghi quá `expires_at` (24 giờ); khi chạy 2 backend, thao tác `DELETE` theo `expires_at` có tính idempotent nên không cần thêm khóa phân tán như ShedLock.

## ADR-04: Phân trang tương thích ngược bằng header và chiến lược `size + 1`

- Bối cảnh: `GET /api/trips` ở Pha 1 trả toàn bộ bảng chuyến xe trong một mảng JSON; trên 10.000 chuyến, kích thước payload lớn làm p95 vọt lên `3.300 ms` và CPU Java lên `283,68%`.
- Phương án cân nhắc:
  1. Đổi response body từ mảng JSON `List<...>` sang đối tượng bọc `PageResponse { items, totalElements, totalPages }`.
  2. Giữ nguyên response body `List<...>`, thêm tham số `?page=0&size=20` (tối đa `100`), trả metadata qua header `X-Page`, `X-Size`, `X-Has-Next` (và mở trong CORS `exposedHeaders`). Tầng truy vấn lấy `size + 1` bản ghi để xác định `hasNext` thay vì chạy thêm `SELECT COUNT(*)`.
- Quyết định: Chọn phương án 2 cho cả `GET /api/trips` và `GET /api/users/me/bookings`, thống nhất chữ ký trả về `PageSlice<T>` tại tầng port.
- Hệ quả: Toàn bộ client và kịch bản benchmark Pha 1 không truyền tham số vẫn chạy nguyên vẹn không bị vỡ hợp đồng JSON, đồng thời loại bỏ chi phí đếm toàn bảng ở mỗi lần lật trang.

## ADR-05: Tách khung Spring/JPA khỏi tầng nghiệp vụ bằng `TransactionRunner` và ArchUnit

- Bối cảnh: Pha 1 gắn `@Service` và `@Transactional` trực tiếp trên 6 lớp service trong `business/service/`, khiến tầng nghiệp vụ phụ thuộc trực tiếp vào Spring Framework.
- Quyết định: Gỡ toàn bộ annotation Spring khỏi `business/` và `domain/`, tạo port `TransactionRunner` với 3 phương thức rõ nghĩa (`inTransaction` tương ứng `REQUIRED`, `inReadOnlyTransaction` tương ứng `REQUIRED + readOnly`, `inNewTransaction` tương ứng `REQUIRES_NEW`), đăng ký bean tập trung ở `config/`, và khóa ràng buộc bằng `ArchitectureTest` (ArchUnit).
- Hệ quả: Tầng nghiệp vụ có thể kiểm thử đơn vị bằng Java thuần với `DirectTransactionRunner` mà không cần khởi động Spring context, đồng thời ngăn ngừa vi phạm kiến trúc ngay ở bước `mvnw test` và CI.

## ADR-06: Không bổ sung email xác nhận đặt vé và giữ OTP đồng bộ sau commit

- Bối cảnh: Kế hoạch ban đầu dự kiến chuyển gửi email sang bất đồng bộ để giảm độ trễ `POST /api/bookings` và đăng ký tài khoản.
- Phân tích thực tế từ mã nguồn Pha 1:
  - `BookingService.create` và `cancel` ở Pha 1 vốn không gửi email; thêm email đặt vé là thêm tính năng mới chứ không phải cải tiến chất lượng có mốc Before để so sánh.
  - Luồng duy nhất dùng SMTP là gửi mã OTP trong `EmailVerificationService.register`, và mã Pha 1 đã gọi SMTP sau khi transaction DB commit. Trên môi trường benchmark dùng Mailpit local, SMTP chỉ tốn vài ms, trong khi độ trễ đăng ký chủ yếu nằm ở băm mật khẩu BCrypt và bị chặn bởi bộ Throttling. Ngoài ra, nếu chuyển sang async thì client không biết ngay khi gửi OTP thất bại (`EmailDeliveryException`).
- Quyết định: Bỏ hạng mục email/OTP bất đồng bộ, dồn toàn bộ nguồn lực vào các điểm nghẽn có số đo rõ ràng (phân trang, index `V17`, Redis cache, `Idempotency-Key` `V18`, Throttling phân tán).

## ADR-07: Chạy Ablation 4 bước trên một file JAR duy nhất

- Bối cảnh: Ứng dụng đặt `spring.jpa.hibernate.ddl-auto=validate`. Nếu chạy mức "chưa có index `V17`" bằng cách hạ `flyway.target=16`, bảng `booking_idempotency_keys` của `V18` cũng không tồn tại và ứng dụng từ chối khởi động.
- Quyết định: Dùng đúng một bản build JAR từ `main` (giữ đủ bảng `V1-V18` để thỏa mãn `ddl-auto=validate`) cho cả 3 nấc After:
  - Bước 2: đặt `APP_CACHE_ENABLED=false`, dùng `psql` chạy `DROP INDEX` 6 index của `V17` rồi `ANALYZE`.
  - Bước 3: vẫn giữ `APP_CACHE_ENABLED=false`, chạy lại file `V17__add_performance_indexes.sql` rồi `ANALYZE`.
  - Bước 4: đặt `APP_CACHE_ENABLED=true`, kiểm tra `redis-cli ping` và làm sạch cache trước khi làm nóng JVM.
- Hệ quả: Loại trừ hoàn toàn biến nhiễu do khác bản build hay phải duy trì nhánh phụ; ghi chú rõ Bước 2 phản ánh phân trang cùng các thay đổi khác của bản sau (như JWT user cache, HikariCP) chứ chưa cô lập tuyệt đối riêng phân trang so với Bước 1 (`phase1-baseline`).
