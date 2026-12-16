# Kịch bản demo trực tiếp (Swagger UI và Terminal)

Kịch bản trình diễn các luồng chính và các cải tiến Pha 2 trong khoảng 12 đến 15 phút trên máy local có Docker Desktop và JDK 21.

- Swagger UI (Docker Compose): `http://localhost:8086/swagger-ui/index.html`
- Mailpit UI (xem OTP đăng ký): `http://localhost:8026`
- Health check: `http://localhost:8086/actuator/health`
- Prometheus metrics (cần JWT `ADMIN`/`SUPER_ADMIN`): `http://localhost:8086/actuator/prometheus`

## Chuẩn bị trước khi trình diễn

1. Tạo file `.env` từ mẫu nếu chưa có và điền `DB_PASSWORD`, `JWT_SECRET`, `EMAIL_OTP_SECRET` (hai secret Base64 khác nhau, tối thiểu 32 byte):

```powershell
if (-not (Test-Path .env)) { Copy-Item .env.docker.example .env }
```

2. Khởi động toàn bộ stack (`postgres`, `redis`, `backend`, `mailpit`) và kiểm tra trạng thái `healthy`:

```powershell
docker compose up -d --build
docker compose ps
```

3. Nạp bộ dữ liệu 10.000 chuyến (`load-tests/datasets/phase2_seed_10k.sql`) vào PostgreSQL và xóa cache Redis ngay sau khi nạp trực tiếp vào DB:

```powershell
Get-Content load-tests/datasets/phase2_seed_10k.sql -Raw | docker compose exec -T postgres psql -v ON_ERROR_STOP=1 -U busbooking_user -d busbooking_dev_fresh
docker compose exec -T redis redis-cli DEL bb:cache:trips:ver bb:cache:locations:all
```

Bộ seed tạo sẵn tài khoản đã xác minh dùng ngay cho demo (mật khẩu chung `LoadTest@123`):
- Tài khoản `USER`: `loadtest_user_0001@example.com`
- Tài khoản `ADMIN`: `loadtest_admin@example.com`
- Chuyến dành riêng để thử đặt vé: `tripId = 10000` (đủ `40/40` ghế trống).

---

## Phần 1: Health Endpoint Monitoring và bảo vệ Prometheus (2 phút)

1. Kiểm tra `/actuator/health` không cần đăng nhập (trả `{"status":"UP"}`, không lộ chi tiết DB/Redis bên trong):

```powershell
curl.exe -i http://localhost:8086/actuator/health
```

2. Kiểm tra `/actuator/prometheus` khi chưa đăng nhập hoặc dùng token `USER` sẽ bị từ chối (`401`/`403`):

```powershell
curl.exe -i http://localhost:8086/actuator/prometheus
```

3. Đăng nhập tài khoản `ADMIN` (`loadtest_admin@example.com` / `LoadTest@123`) rồi gọi `/actuator/prometheus` để xem các metric JVM, HTTP latency histogram và HikariCP pool:

```powershell
$adminToken = (Invoke-RestMethod -Method Post -Uri http://localhost:8086/api/auth/login -ContentType "application/json" -Body '{"email":"loadtest_admin@example.com","password":"LoadTest@123"}').accessToken
curl.exe -s -H "Authorization: Bearer $adminToken" http://localhost:8086/actuator/prometheus | Select-String -Pattern "hikaricp_connections|http_server_requests_seconds_count" | Select-Object -First 8
```

---

## Phần 2: Phân trang, Index V17 và Redis Cache (3 phút)

1. Mở Swagger UI (`http://localhost:8086/swagger-ui/index.html`) hoặc chạy lệnh dưới đây để gọi `GET /api/trips?page=0&size=20`:

```powershell
curl.exe -i "http://localhost:8086/api/trips?page=0&size=20" | Select-Object -First 20
```

Điểm cần chỉ ra:
- Response body giữ nguyên dạng mảng JSON `List<TripResponse>` (tương thích ngược với Pha 1).
- Response header trả đủ `X-Page: 0`, `X-Size: 20`, `X-Has-Next: true` (dùng chiến lược truy vấn `size + 1` dòng để bỏ `COUNT(*)`).

2. Gọi thêm `GET /api/locations?q=ha` rồi kiểm tra các key cache đã được lưu trong Redis:

```powershell
curl.exe -s "http://localhost:8086/api/locations?q=ha" | Out-Null
docker compose exec -T redis redis-cli KEYS "bb:cache:*"
```

Kỳ vọng thấy key `bb:cache:locations:all` và key trang chuyến `bb:cache:trips:0:...` (có TTL mặc định 10 phút).

---

## Phần 3: Đặt vé đồng thời an toàn và `Idempotency-Key` V18 (4 phút)

1. Đăng nhập tài khoản `USER` (`loadtest_user_0001@example.com` / `LoadTest@123`) trên Swagger UI (hoặc lấy token trong PowerShell), sau đó bấm **Authorize** trên Swagger UI:

```powershell
$userToken = (Invoke-RestMethod -Method Post -Uri http://localhost:8086/api/auth/login -ContentType "application/json" -Body '{"email":"loadtest_user_0001@example.com","password":"LoadTest@123"}').accessToken
```

2. Gửi `POST /api/bookings` lần 1 với `Idempotency-Key: demo-key-001` cho chuyến `10000` (`quantity: 2`):

```powershell
curl.exe -i -X POST http://localhost:8086/api/bookings `
  -H "Authorization: Bearer $userToken" `
  -H "Content-Type: application/json" `
  -H "Idempotency-Key: demo-key-001" `
  -d '{"tripId":10000,"passengerName":"Nguyen Van A","passengerPhone":"0901234567","quantity":2}'
```

Kỳ vọng: `201 Created`, không có header `Idempotent-Replayed`, tạo 1 booking mới, số ghế trống của chuyến `10000` giảm từ `40` xuống `38`.

3. Gửi lại **đúng key và đúng body** (giả lập client retry sau timeout mạng):

```powershell
curl.exe -i -X POST http://localhost:8086/api/bookings `
  -H "Authorization: Bearer $userToken" `
  -H "Content-Type: application/json" `
  -H "Idempotency-Key: demo-key-001" `
  -d '{"tripId":10000,"passengerName":"Nguyen Van A","passengerPhone":"0901234567","quantity":2}'
```

Kỳ vọng: `201 Created` kèm header `Idempotent-Replayed: true`, trả đúng `bookingId` cũ, số ghế trống vẫn là `38` (không trừ lần hai).

4. Giữ nguyên `Idempotency-Key: demo-key-001` nhưng sửa `quantity` thành `3` (lệch nội dung):

```powershell
curl.exe -i -X POST http://localhost:8086/api/bookings `
  -H "Authorization: Bearer $userToken" `
  -H "Content-Type: application/json" `
  -H "Idempotency-Key: demo-key-001" `
  -d '{"tripId":10000,"passengerName":"Nguyen Van A","passengerPhone":"0901234567","quantity":3}'
```

Kỳ vọng: `422 Unprocessable Entity` (`IDEMPOTENCY_KEY_PAYLOAD_MISMATCH`).

5. Gửi key rỗng (`"   "`) để kiểm tra ràng buộc đầu vào:

```powershell
curl.exe -i -X POST http://localhost:8086/api/bookings `
  -H "Authorization: Bearer $userToken" `
  -H "Content-Type: application/json" `
  -H "Idempotency-Key:    " `
  -d '{"tripId":10000,"passengerName":"Nguyen Van A","passengerPhone":"0901234567","quantity":1}'
```

Kỳ vọng: `400 Bad Request` (`VALIDATION_ERROR`).

6. Gọi lại `GET /api/trips/10000` để xác nhận `availableSeats` trả về đúng `38` (đọc trực tiếp từ DB theo khóa chính, không bị lệch ghế dù đang bật Redis cache):

```powershell
curl.exe -s http://localhost:8086/api/trips/10000
```

---

## Phần 4: Mở rộng ngang 2 backend + Nginx + Redis Throttling (3 phút)

Chứng minh 2 container backend sau Nginx dùng chung hạn mức `429` + `Retry-After` qua Redis và bỏ qua header IP giả mạo:

```powershell
python scripts/test-distributed-rate-limit.py --init-env
docker compose --env-file .env.ratelimit -f compose.ratelimit.yaml up -d --build
python scripts/test-distributed-rate-limit.py
```

Sau khi script báo thành công, dọn stack test 2 backend:

```powershell
docker compose --env-file .env.ratelimit -f compose.ratelimit.yaml down -v
```

*(Lưu ý: nếu cổng host `8087` đang bị tiến trình khác chiếm trên máy demo, kiểm tra bằng `netstat -ano | findstr 8087` trước khi chạy.)*

---

## Phần 5: Kiểm chứng luật kiến trúc ArchUnit và bộ test tự động (2 phút)

1. Chạy nhanh `ArchitectureTest` để chứng minh tầng `business/` và `domain/` không import Spring/JPA/Hibernate/Servlet:

```powershell
.\mvnw.cmd -Dtest=ArchitectureTest test
```

2. Chạy toàn bộ bộ kiểm thử mặc định (`399/399` test với Testcontainers PostgreSQL 16 + Redis 7, gồm kiểm thử đồng thời 10 luồng `BookingIdempotencyIntegrationTest` và kiểm thử fallback khi Redis tắt `CatalogCacheRedisDownTest`):

```powershell
.\mvnw.cmd test
```

---

## Dọn môi trường sau demo

```powershell
docker compose down
```
