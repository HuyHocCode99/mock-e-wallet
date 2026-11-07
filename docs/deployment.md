# Đóng gói và triển khai bằng Docker (Task 21)

Đã chạy thật trên máy dev: Docker 29.9.2, Docker Compose v5.7.0.

## 1. Thành phần

| Service | Image | Cổng publish | Mạng |
|---|---|---|---|
| `app` | `mock-ewallet-app:local` (build từ `Dockerfile`) | `8080` (`APP_PORT`) | backend + edge |
| `admin-web` | `mock-ewallet-admin-web:local` (build từ `admin-web/Dockerfile`) | `8081` (`ADMIN_WEB_PORT`) | edge |
| `postgres` | `postgres:16.15-alpine`, volume `pgdata` | **không** | backend |
| `redis` | `redis:7.4.12-alpine`, AOF, volume `redisdata` | **không** | backend |
| `rabbitmq` | `rabbitmq:4.3.7-management-alpine`, volume `rabbitmqdata` | **không** | backend |

- **`backend` là mạng `internal`:** không có đường ra internet, nên PostgreSQL, Redis và RabbitMQ không thể bị publish nhầm hay gọi ra ngoài.
- **`app` nằm trên cả `edge`:** để publish cổng 8080 và gọi webhook HTTPS của merchant.
- **App chỉ khởi động khi** cả 3 dịch vụ trên đã *healthy* (`depends_on: condition: service_healthy`).

**Image:**

| Image | Base | Kích thước | User |
|---|---|---|---|
| App | stage build `maven:3.9.16-eclipse-temurin-17` → runtime `eclipse-temurin:17.0.21_9-jre-noble` | 503 MB (base JRE 377 MB) | `10001` |
| Admin-web | `node:22.23.4-bookworm-slim` → `nginxinc/nginx-unprivileged:1.30.6-alpine` | 91 MB | `101` |

- **Layered jar:** app có 4 layer. Layer `application` chỉ khoảng 2 MB, nên khi chỉ sửa code thì layer dependencies được lấy từ cache.
- **JVM:** `JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError`. Với giới hạn 1 GB thì heap tối đa là 768 MiB (đã kiểm bằng `-XX:+PrintFlagsFinal`).

## 2. Chuẩn bị (một lần)

```bash
cp .env.example .env
```

Điền mọi giá trị `change_me`:

| Biến | Yêu cầu |
|---|---|
| `JWT_SECRET`, `QR_SIGNING_KEY`, `OTP_SECRET`, `WEBHOOK_ENC_KEY` | Mỗi biến một giá trị riêng: `openssl rand -base64 32` |
| `DB_USER`, `DB_PASS`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | Container dùng chúng để **tạo** tài khoản ở lần chạy đầu |
| `ALLOWED_ORIGINS` | Phải có `http://localhost:8081` (admin-web trong compose), nếu không trình duyệt chặn vì CORS |
| `REDIS_PASSWORD` | Bỏ trống thì Redis không có mật khẩu: chỉ chấp nhận được vì Redis nằm trong mạng internal. Môi trường thật thì đặt |
| `ADMIN_BOOTSTRAP_PHONE` + `ADMIN_BOOTSTRAP_PASSWORD_HASH` | Tạo ADMIN đầu tiên, xem [admin-bootstrap.md](admin-bootstrap.md). Hash đặt trong nháy đơn |

- Thiếu biến bắt buộc thì `docker compose` dừng ngay và báo tên biến (`${VAR:?...}`), thay vì chạy app với cấu hình dở dang.
- `.env` nằm trong `.gitignore`. `.dockerignore` dạng allowlist nên `.env` cũng không bao giờ lọt vào build context hay image.

## 3. Chạy

**Build và khởi động** (lần đầu mất khoảng 3 phút để Maven tải dependency):

```bash
docker compose up -d --build --wait
```

`--wait` chờ tới khi mọi service healthy (đo được khoảng 18 giây sau khi build xong).

**Trạng thái:** mọi dòng phải là `(healthy)`.

```bash
docker compose ps
```

**Health của app:** chỉ trả `{"status":"UP"}`, không có chi tiết.

```bash
curl -s http://localhost:8080/actuator/health/readiness
```

```bash
curl -s http://localhost:8080/actuator/health/liveness
```

**Log:**

```bash
docker compose logs -f app
```

```bash
docker compose logs --tail 100 rabbitmq
```

**Mở trang:**
- Admin-web: http://localhost:8081
- API: http://localhost:8080

**Dừng nhưng GIỮ dữ liệu.** Volume còn nguyên; `up` lại sẽ thấy dữ liệu cũ (đã thử: đăng nhập và số dư còn sau `down` → `up`).

```bash
docker compose down
```

> ⚠️ **`docker compose down -v` XÓA VĨNH VIỄN dữ liệu:** volume `pgdata` (toàn bộ ví, sổ cái, giao dịch), `rabbitmqdata` và `redisdata`. Không có thùng rác. Chỉ dùng cho môi trường thử muốn làm lại từ đầu, và sao lưu trước (mục 5).

**Build lại sau khi sửa code:** chỉ layer thay đổi được build lại.

```bash
docker compose up -d --build app
```

## 4. Actuator

| Endpoint | Ý nghĩa | Gồm |
|---|---|---|
| `/actuator/health/liveness` | JVM còn sống không | Chỉ trạng thái nội bộ. Không phụ thuộc DB, để DB sập không làm orchestrator khởi động lại app vô ích |
| `/actuator/health/readiness` | Có phục vụ được không. Healthcheck của image dùng endpoint này | DB + Redis (PIN fail-closed khi mất Redis). **Không gồm RabbitMQ**: broker sập thì outbox giữ sự kiện trong DB và tiền vẫn chuyển được |
| `/actuator/health` | Tổng hợp | Chỉ `status` và tên nhóm |

Mọi endpoint khác (`env`, `heapdump`, `beans`, `mappings`, trang `/actuator`...) **không tồn tại**: `enabled-by-default: false`, `discovery.enabled: false`. Người chưa đăng nhập nhận 401; ADMIN nhận 404. Có test `ActuatorExposureTest`.

## 5. Sao lưu và khôi phục PostgreSQL

**Sao lưu:**

```bash
docker compose exec -T postgres sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > backup.dump
```

**Khôi phục** (vào DB trống):

```bash
docker compose exec -T postgres sh -c 'pg_restore -U "$POSTGRES_USER" -d "$POSTGRES_DB" --clean --if-exists' < backup.dump
```

## 6. Phát triển (app chạy native)

PostgreSQL và Redis cài native trên máy dev. Chỉ RabbitMQ chạy bằng Docker, publish **chỉ trên 127.0.0.1**:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d rabbitmq
```

UI quản trị RabbitMQ: http://localhost:15672.

Container cũ `ewallet-rabbitmq` và volume `doan2_rabbitmqdata` (từ compose trước Task 21) không còn được dùng. Muốn xóa thì tự chạy:

```bash
docker rm ewallet-rabbitmq
```

```bash
docker volume rm doan2_rabbitmqdata
```

## 7. Trước khi lên môi trường thật

- **HTTPS:** đặt reverse proxy (nginx, Caddy, load balancer) phía trước, rồi đặt `FORWARD_HEADERS_STRATEGY=native`. Khi đó **chỉ** proxy được publish cổng: nếu client vẫn gọi thẳng app thì giả được `X-Forwarded-For` để né rate limit.
- **Secret:** đặt `REDIS_PASSWORD`. Chuyển secret sang công cụ quản lý secret (Docker secrets, Vault) thay vì `.env`.
- **Admin-web:** `PUBLIC_API_URL` đổi thành URL HTTPS thật của API. Giá trị này được nhúng vào bundle lúc build và đưa vào CSP `connect-src`.
- **Không chạy `SPRING_PROFILES_ACTIVE=dev`:** profile này in mã OTP ra log.

## 8. Sự cố thường gặp

| Triệu chứng | Nguyên nhân |
|---|---|
| Admin-web báo lỗi mạng khi đăng nhập | `ALLOWED_ORIGINS` thiếu `http://localhost:8081` (CORS). Sửa `.env` rồi `docker compose up -d app` |
| `Bind for 0.0.0.0:8080 failed` | App native đang chạy ở 8080. Dừng nó, hoặc đặt `APP_PORT=8090` (nhớ đổi cả `PUBLIC_API_URL`) |
| `docker compose` báo `required variable ... is missing` | `.env` thiếu biến bắt buộc |
| `app` mãi không healthy | `docker compose logs app`: thường do sai secret (thiếu 256 bit) hoặc sai mật khẩu DB. Volume `pgdata` chỉ nhận user/mật khẩu ở lần **khởi tạo đầu tiên**: đổi `DB_PASS` sau đó không đổi mật khẩu đã lưu trong volume |
| `permission denied ... docker.sock` | User chưa thuộc group `docker` trong shell hiện tại: chạy qua `sg docker -c "..."` |
