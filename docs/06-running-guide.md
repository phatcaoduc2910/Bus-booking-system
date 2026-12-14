# 6. Hướng dẫn chạy


## 6.1. Các thành phần cần chạy

- **Spring Boot backend:** REST API, mặc định ở `http://localhost:8085` khi chạy local với cấu hình hiện dùng.
- **PostgreSQL:** lưu tài khoản, danh mục, chuyến xe và booking; **Flyway** thực thi/kiểm tra migration khi ứng dụng khởi động.
- **Redis 7:** hạ tầng dùng chung cho các adapter cache/idempotency; Compose dùng `redis:6379`, backend local dùng `localhost:6379` mặc định.
- **SMTP:** dùng để gửi mã xác thực email (OTP). Có thể dùng **Mailpit** để kiểm tra email trong môi trường phát triển.
- **Swagger/OpenAPI:** thử các endpoint; trong Pha 1 hệ thống có **32 REST API** theo phạm vi đã chốt.

## 6.2. Yêu cầu môi trường

| Công cụ | Yêu cầu / ghi chú |
|---|---|
| Git | Clone source từ GitHub |
| Docker Desktop + Docker Compose | Cách chạy ưu tiên; bật Linux containers |
| JDK 21 | Cần khi build/chạy backend trực tiếp trên Windows |
| Maven | **Không cần cài riêng** nếu dùng Maven Wrapper (`mvnw.cmd`) |
| PostgreSQL | Có thể chạy bằng Docker; không cần cài trên Windows nếu Compose đã cung cấp database |

Kiểm tra nhanh:

```powershell
java -version
.\mvnw.cmd -v
docker version
docker compose version
```

## 6.3. Chuẩn bị cấu hình

1. Clone repository, mở PowerShell ở thư mục `busbooking/`.
2. Kiểm tra `compose.yaml`, `.env.example` và `src/main/resources/application*.properties` trước khi chạy.
3. Khi chạy bằng Docker Compose, sao chép `.env.docker.example` sang `.env` (hoặc dùng `.env.example` cho môi trường local) rồi điền đầy đủ các biến bắt buộc (`DB_PASSWORD`, `JWT_SECRET`, `EMAIL_OTP_SECRET`), không đưa mật khẩu hay secret thật lên GitHub:

   ```powershell
   if (-not (Test-Path .env)) { Copy-Item .env.docker.example .env }
   ```

   `.env` là cấu hình cá nhân và đã được `.gitignore` loại trừ.
4. Đảm bảo secret JWT và OTP **khác nhau**, là chuỗi Base64 giải mã ra **ít nhất 32 byte**. Các biến môi trường quan trọng gồm:

   | Nhóm | Biến tiêu biểu |
   |---|---|
   | Database | `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` |
   | Redis & Cache | `REDIS_HOST`, `REDIS_PORT`, `APP_CACHE_ENABLED`, `APP_CACHE_TTL` |
   | JWT | `JWT_SECRET`, `JWT_EXPIRATION_MS`, `JWT_ISSUER` |
   | OTP | `EMAIL_OTP_SECRET` |
   | SMTP | `SMTP_HOST`, `SMTP_PORT`, `SMTP_FROM`, `SMTP_AUTH`, `SMTP_STARTTLS` (profile `dev` đọc `${SMTP_HOST:localhost}`) |
   | Docs / môi trường | `SPRING_PROFILES_ACTIVE`, `API_DOCS_ENABLED` |

   **Chú ý:** `.env.example` ghi DB ở `5433/busbooking`, còn `compose.yaml` dùng `5435/busbooking_dev_fresh` (mẫu tương ứng là `.env.docker.example`). Spring Boot chạy **trực tiếp bằng Maven không tự đọc `.env`**; Compose chỉ chuyển các biến khai báo trong `environment` vào container backend.

## 6.4. Cách 1: Chạy bằng Docker Compose (khuyến nghị)

**Bước 1.** Kiểm tra Compose hợp lệ và xem tên service thực tế: `compose.yaml` có `postgres`, `redis`, `backend`, `mailpit`; PostgreSQL publish `5435:5432`, Redis `127.0.0.1:6379:6379` (cổng host đổi bằng `REDIS_PORT`), backend `8086:8085`, Mailpit UI `8026:8025`; SMTP 1025 chỉ dùng trong Docker network.

```powershell
docker compose config --quiet
docker compose config --services
```

Nếu repository chưa có `compose.yaml` hoặc lệnh kiểm tra báo lỗi, **không tiếp tục với lệnh khởi chạy**; kiểm tra lại bản bàn giao và cấu hình cần thiết.

**Bước 2.** Build và khởi động các service trong Compose. Profile `dev` đọc `${SMTP_HOST:localhost}` và `compose.yaml` truyền `SMTP_HOST=mailpit`, `REDIS_HOST=redis`:

```powershell
docker compose up -d --build
docker compose ps
```

**Bước 3.** Xem log khởi động để kiểm tra kết nối database và Flyway:

```powershell
docker compose logs --tail=100
docker compose logs -f
```

Thoát chế độ xem log bằng `Ctrl+C` (không dừng container).

**Bước 4.** Sau khi các container đạt trạng thái `healthy`, kiểm tra Health check tại `http://localhost:8086/actuator/health`, Swagger UI tại `http://localhost:8086/swagger-ui/index.html` và Mailpit UI tại `http://localhost:8026`; đối chiếu **cổng host trong `docker compose ps`** nếu đã đổi cổng.

**Dừng hệ thống** (không xóa database volume):

```powershell
docker compose down
```

> **Không dùng `docker compose down -v`** khi muốn giữ dữ liệu. Compose hiện có backend service; khi dùng cách 2 để chạy Java local, dừng backend Compose nếu đang chạy (`docker compose stop backend`), chỉ khởi động `postgres` và dùng SMTP truy cập được từ host theo mục 6.5.

## 6.5. Cách 2: Chạy Spring Boot trực tiếp trên Windows

Dùng cách này khi cần debug backend bằng VS Code/IntelliJ hoặc khi Compose chỉ chạy các dịch vụ phụ trợ.

**Bước 1.** Khởi động PostgreSQL (có thể dùng `docker compose up -d postgres`) và SMTP thử nghiệm trước; kiểm tra host/port đang publish:

```powershell
docker ps
```

Mailpit trong Compose không publish SMTP 1025 ra host, nên backend local không dùng được cổng đó của service này. Có thể chạy **một container Mailpit riêng** cho backend local, miễn là cổng 1025/8025 chưa bị chiếm:

```powershell
docker run -d --name busbooking-auth-mailpit `
  -p 127.0.0.1:1025:1025 `
  -p 127.0.0.1:8025:8025 `
  axllent/mailpit:v1.27.8
```

Mailpit UI: `http://localhost:8025`. Nếu container đã tồn tại, dùng `docker start busbooking-auth-mailpit` thay vì `docker run` lần nữa.

**Bước 2.** Khai báo biến môi trường cho tiến trình PowerShell. Ví dụ dưới dùng PostgreSQL của `compose.yaml` tại `5435/busbooking_dev_fresh`; nếu tự tạo database khác, thay cả cổng và tên DB theo môi trường thực tế. Cung cấp mật khẩu/secret **của môi trường phát triển**, không đưa chúng vào source code:

```powershell
$env:SPRING_PROFILES_ACTIVE = "dev"
$env:DB_URL = "jdbc:postgresql://localhost:5435/busbooking_dev_fresh"
$env:DB_USERNAME = "busbooking_user"
$env:DB_PASSWORD = Read-Host "Mật khẩu PostgreSQL dev"

# Tạo hai secret độc lập dùng trong phiên demo.
# Giữ giá trị ổn định nếu muốn JWT/OTP còn hiệu lực sau restart.
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$jwtBytes = New-Object byte[] 32
$otpBytes = New-Object byte[] 32
$rng.GetBytes($jwtBytes)
$rng.GetBytes($otpBytes)
$env:JWT_SECRET = [Convert]::ToBase64String($jwtBytes)
$env:EMAIL_OTP_SECRET = [Convert]::ToBase64String($otpBytes)
$rng.Dispose()
$env:JWT_ISSUER = "busbooking"
$env:JWT_EXPIRATION_MS = "86400000"

$env:SPRING_MAIL_HOST = "127.0.0.1" # Override host cố định của profile dev
$env:SMTP_PORT = "1025"
$env:SMTP_AUTH = "false"
$env:SMTP_STARTTLS = "false"
$env:SMTP_FROM = "noreply@example.com"
$env:API_DOCS_ENABLED = "true"
$env:BOOTSTRAP_SUPER_ADMIN_ENABLED = "false"
```

**Bước 3.** Build và chạy. Với DB mới chưa có quản trị viên, trước khi chạy hãy đặt `$env:BOOTSTRAP_SUPER_ADMIN_ENABLED = "true"` thay giá trị `false` ở trên và khai báo `BOOTSTRAP_SUPER_ADMIN_EMAIL`, `BOOTSTRAP_SUPER_ADMIN_PASSWORD`, `BOOTSTRAP_SUPER_ADMIN_FULL_NAME`, `BOOTSTRAP_SUPER_ADMIN_PHONE` trong cùng phiên PowerShell. Bootstrap chỉ cho profile `dev`/`test`, tạo tài khoản mới chưa xác minh, không nâng quyền/reset tài khoản cũ hoặc thay SUPER_ADMIN khác. Xác minh OTP qua Mailpit trước khi login; sau khởi tạo đặt lại flag `false`. Compose hiện cố định flag `false` và chưa chuyển bốn biến tài khoản, nên quy trình này áp dụng cho backend local:

```powershell
.\mvnw.cmd -DskipTests clean package
.\mvnw.cmd spring-boot:run
```

Ứng dụng sử dụng cấu hình `dev` trong phiên PowerShell trên. Khi chạy bằng IDE, cần khai báo **cùng các biến môi trường** trong Run Configuration. Nếu PostgreSQL/SMTP chạy **trong container** và backend cũng chạy **trong container**, không dùng `localhost` để kết nối container khác; thay bằng hostname/service tương ứng của Docker network.

## 6.6. Kiểm tra sau khi khởi chạy

Với backend local cổng 8085 hoặc Compose publish 8086, khi tài liệu API được bật:

| Thành phần | URL |
|---|---|
| Health check | http://localhost:8085/actuator/health (local); http://localhost:8086/actuator/health (Compose) |
| Prometheus metrics | http://localhost:8085/actuator/prometheus (local); http://localhost:8086/actuator/prometheus (Compose, yêu cầu JWT `ADMIN`/`SUPER_ADMIN`) |
| Swagger UI | http://localhost:8085/swagger-ui/index.html (local); http://localhost:8086/swagger-ui/index.html (Compose) |
| OpenAPI JSON | http://localhost:8085/v3/api-docs (local); http://localhost:8086/v3/api-docs (Compose) |
| Base API | http://localhost:8085/api (local); http://localhost:8086/api (Compose) |
| Mailpit (nếu có) | http://localhost:8025 (container riêng cho local); http://localhost:8026 (Compose) |

Kiểm tra HTTP và xuất đặc tả API từ **ứng dụng đang chạy**:

```powershell
Invoke-WebRequest http://localhost:8085/v3/api-docs `
  -OutFile docs/openapi.json
```

Swagger có thể bị tắt ngoài profile `dev`/`test` nếu chưa bật `API_DOCS_ENABLED`; **404 từ Swagger không đồng nghĩa backend bị lỗi**.

**Luồng kiểm tra chức năng tối thiểu:**

1. `POST /api/auth/register` — đăng ký một email thử nghiệm; chưa nhận JWT.
2. Mở Mailpit hoặc hộp thư đã cấu hình để lấy OTP; gọi `POST /api/auth/verify-email`.
3. `POST /api/auth/login` — nhận JWT, dùng Swagger **Authorize** với Bearer token.
4. `GET /api/auth/me`, `GET /api/locations`, `GET /api/trips` — kiểm tra xác thực và dữ liệu công khai.
5. `POST /api/bookings` — tạo booking cho chuyến còn ghế; kiểm tra xem/hủy booking theo quyền.
6. Dùng tài khoản có quyền phù hợp để thử API quản trị; `USER` không được truy cập endpoint chỉ dành cho `ADMIN`/`SUPER_ADMIN`.

Chi tiết request/response, quyền và 32 endpoint: [`04-api-design.md`](04-api-design.md). `docs/openapi.json` hiện còn lỗi response/validation và chứa `/error` nội bộ; chỉ xuất lại JSON không bảo đảm các lỗi đặc tả đã được sửa.

## 6.7. Kiểm thử và benchmark

```powershell
# Khi Docker Desktop đang chạy, Testcontainers tự khởi tạo PostgreSQL 16 và Redis 7
.\mvnw.cmd test

# Build JAR để đóng gói/bàn giao
.\mvnw.cmd -DskipTests clean package
```

Mặc định không cần dựng sẵn database test thủ công khi Docker đang mở; nếu muốn trỏ sang PostgreSQL bên ngoài thì đặt `TEST_DB_URL` (**không trỏ integration test vào database development có dữ liệu cần giữ**). Báo cáo Surefire của bộ test mặc định ghi nhận 399/399 test đạt (unit test, integration test và `ArchitectureTest`). Ba lớp `*SmokeIT` chạy riêng bằng `.\mvnw.cmd "-Dtest=AuthLiveHttpSmokeIT,SuperAdminLiveHttpSmokeIT,SmtpMailpitSmokeIT" test` khi database test và Mailpit sẵn sàng.

Để kiểm thử 2 backend dùng chung hạn mức đăng nhập trên Redis ở máy local qua Nginx (`127.0.0.1:8087`):

```powershell
python scripts/test-distributed-rate-limit.py --init-env
docker compose --env-file .env.ratelimit -f compose.ratelimit.yaml up -d --build --wait
python scripts/test-distributed-rate-limit.py
docker compose --env-file .env.ratelimit -f compose.ratelimit.yaml down -v
```

Dữ liệu benchmark Kaggle CPU Pha 1 và Pha 2 (10.000 chuyến, Before vs After + Ablation 4 bước), script Locust và notebook nằm ở [`../load-tests/`](../load-tests/). Bài benchmark Kaggle chạy Java + PostgreSQL + Redis + Locust trong notebook, **không yêu cầu Docker bên trong Kaggle**.

## 6.8. Xử lý lỗi thường gặp

| Hiện tượng | Kiểm tra / xử lý |
|---|---|
| `Connection refused` PostgreSQL | `docker compose ps` hoặc `docker ps`; kiểm tra đúng **cổng host**, database, user, password và network |
| Flyway checksum mismatch / missing table | Đối chiếu migration **V1-V18** với lịch sử DB; **không tự ý sửa migration cũ, tắt validation hoặc chạy `flyway repair`** để che lỗi |
| Backend không lên vì JWT/OTP secret | Kiểm tra hai secret Base64 khác nhau, tối thiểu 32 byte sau giải mã |
| Không nhận OTP | Kiểm tra `SMTP_HOST`, `SMTP_PORT` và Mailpit; trong `compose.yaml` backend dùng `SMTP_HOST=mailpit:1025`, còn backend chạy trên host cần SMTP truy cập được từ host vì Compose không publish cổng `1025` |
| Swagger trả 404 | Kiểm tra profile `dev`, `API_DOCS_ENABLED` và cổng publish backend |
| HTTP `401` / `403` | Kiểm tra JWT, trạng thái xác minh email, role và ownership; đây có thể là phản hồi phân quyền đúng |
| HTTP `429` khi thử auth | Rate limit đăng ký/đăng nhập/OTP; chờ hết cửa sổ giới hạn thay vì gọi liên tục |
| Port 8085/8086/5435/1025/8025/8026 bị chiếm | Dùng `docker ps`, `Get-NetTCPConnection -State Listen`; điều chỉnh cổng phù hợp trong cấu hình |
| Chạy Java trong container không kết nối được DB | JDBC URL không được dùng `localhost` để chỉ container PostgreSQL khác; dùng tên service/network thực tế |

## 6.9. Nền tảng Chặng 0 và bàn giao cho nhóm

### Redis dùng chung với Khánh

`pom.xml` bổ sung Spring Data Redis, Actuator và Micrometer Prometheus; phiên bản do Spring Boot quản lý. `application.properties` đọc `REDIS_HOST`/`REDIS_PORT`, mặc định `localhost:6379`. Compose truyền `REDIS_HOST=redis`, `REDIS_PORT=6379` và đợi Redis healthy trước khi khởi động backend.

Spring Boot tự tạo `RedisConnectionFactory` và `StringRedisTemplate` ([tài liệu Spring Boot 4.0](https://docs.spring.io/spring-boot/4.0/reference/data/nosql.html#data.nosql.redis.connecting)). Các adapter của Khánh và những thành viên khác inject cùng các bean này qua constructor; không tự tạo thêm connection factory/template. Các kiểu Spring Redis nằm ở tầng ngoài; port trong `business` tiếp tục dùng Java thuần. Chặng 0 chỉ cung cấp kết nối; cache và idempotency được thêm sau, xem mục [Cache đọc và Idempotency-Key](#cache-đọc-và-idempotency-key).

```powershell
# Cần .env đã điền các biến bắt buộc của Compose.
docker compose up -d redis
docker compose exec redis redis-cli ping
# Kết quả mong đợi: PONG

# Khi backend đã chạy: health kiểm tra cả PostgreSQL và Redis.
Invoke-RestMethod http://localhost:8086/actuator/health
# Kết quả mong đợi: status = UP
```

Nếu backend chạy bằng Maven/IDE, dùng cổng `8085` và đặt `REDIS_HOST=localhost`; `REDIS_PORT` phải khớp cổng host của Redis. `/actuator/prometheus` yêu cầu JWT của `ADMIN` hoặc `SUPER_ADMIN`. Health công khai chỉ trả trạng thái tổng quát. Health cũng kiểm tra SMTP: nếu Redis đã `PONG` nhưng HTTP trả `503`, kiểm tra SMTP và lưu ý override host trong phần 6.4. Riêng fixture Redis của integration test tắt mail health vì không khởi động SMTP.

### Cache đọc và Idempotency-Key

Backend dùng Redis cho hai việc: cache `GET /api/locations` và `GET /api/trips`, và cache user khi xác thực JWT. Bảng `booking_idempotency_keys` (migration V18) lưu `Idempotency-Key` của `POST /api/bookings` trong PostgreSQL, không phải trong Redis. Hợp đồng HTTP xem [4.3.4](04-api-design.md#434-booking).

| Biến môi trường | Mặc định | Ý nghĩa |
|---|---|---|
| `APP_CACHE_ENABLED` | `true` | `false` tắt cache locations/trips, mọi request đọc thẳng database. Dùng để đo có/không cache trên cùng một bản build |
| `APP_CACHE_TTL` | `10m` | Thời gian sống của mọi key cache; cũng là thời gian tối đa dữ liệu ghi thẳng vào database (không qua API) chưa hiện ra |

Key Redis của phần này: `bb:cache:trips:ver` (số phiên bản, tăng sau mỗi lần ghi catalog đã commit), `bb:cache:locations:all` và `bb:cache:trips:{ver}:{origin}:{dest}:{date}:{page}:{size}`. Sau khi seed dữ liệu thẳng vào database, xóa cache để không phải đợi hết TTL:

```powershell
docker compose exec redis redis-cli DEL bb:cache:trips:ver bb:cache:locations:all
```

Job dọn `Idempotency-Key` hết hạn (quá 24 giờ) chạy mỗi 30 phút, đổi bằng `booking.idempotency.cleanup-interval` (ví dụ `PT10M`). Chạy nhiều backend thì mỗi node đều dọn; việc này an toàn vì chỉ xóa dòng đã hết hạn.

### Hợp đồng phân trang để Dũng và Khánh đối chiếu

Port và service nhận `(Long originId, Long destinationId, LocalDate departureDate, int page, int size)` và trả `List<Trip>`. `page` bắt đầu từ 0, HTTP mặc định `page=0&size=20`, `size` từ 1 đến 100. Thứ tự cố định `departureTime ASC, id ASC`; ngày khởi hành dùng khoảng `[00:00 ngày chọn, 00:00 ngày kế tiếp)`. Trang vượt dữ liệu trả danh sách rỗng. `PageRequest`/`Pageable` chỉ nằm ở tầng `data`.

HTTP vẫn trả mảng JSON, có `X-Page` và `X-Size`. CORS cho phép `Authorization`, `Content-Type`, `Idempotency-Key`; expose `Retry-After`, `X-Page`, `X-Size`, `X-Has-Next`, `Idempotent-Replayed`. Ở Chặng 0 hai header cuối mới được expose; nay `X-Has-Next` và replay booking đều đã có. Không suy ra `hasNext` chỉ bằng việc trang có đủ `size` phần tử. Khi làm cache, cần đưa cả `page` và `size` vào cache key.

Đây là hợp đồng hiện thực trong source để nhóm review; cần Dũng và Khánh xác nhận trước khi coi là đã thống nhất giữa các thành viên.

### Kiểm tra và bàn giao

```powershell
# Docker Desktop đang chạy; PostgreSQL test tự tạo nếu không đặt TEST_DB_URL.
# RedisInfrastructureIntegrationTest tự tạo Redis riêng, không dùng Redis development.
.\mvnw.cmd clean verify
git diff --check
git status --short
git diff
```

Kiểm tra thay đổi rồi tạo commit/PR nền tảng bao gồm cả phần Clean Architecture đang làm và Chặng 0. Các lệnh sau dành cho repository đã có remote `origin`; kiểm tra toàn bộ file stage trước khi commit:

```powershell
git switch -c feat/stage0-foundation
git add pom.xml compose.yaml .env.example .env.docker.example README.md docs/04-api-design.md docs/06-running-guide.md src
git diff --cached --stat
git diff --cached
git commit -m "feat: add stage 0 Redis and pagination foundation"
git push -u origin feat/stage0-foundation
```

Mở PR từ `feat/stage0-foundation` vào nhánh chung, gửi hợp đồng ở trên để Dũng và Khánh xác nhận. Không stage `.env` hay secret. Sau khi merge commit nền tảng vào nhánh chung, mỗi thành viên lưu/commit công việc riêng trước rồi `git fetch origin` và `git rebase origin/<nhanh-chung>` trên nhánh của mình; xử lý conflict và chạy lại test.

Theo dõi tiến độ: **Clean Architecture + ArchUnit = TRUE** sau khi test kiến trúc xanh. **Chặng 0 = FALSE** cho đến khi compile/test xanh, Redis được xác minh, hợp đồng được nhóm xác nhận và commit/PR sẵn sàng để rebase.

