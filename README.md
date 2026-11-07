# Mock E-Wallet

Ví điện tử mô phỏng: đồ án tốt nghiệp, **không xử lý tiền thật**.

## Mục tiêu

Chứng minh một hệ thống chuyển tiền giữ được **tính đúng đắn của tiền** khi có hàng trăm request đồng thời, request gửi lại do lỗi mạng, và lỗi giữa chừng:

- **Không âm tiền, không mất tiền:** kế toán kép, khóa bi quan theo thứ tự UUID, ràng buộc và trigger trong PostgreSQL.
- **Không trừ tiền hai lần:** mọi API ghi tiền bắt buộc `X-Idempotency-Key`.
- **Không mất sự kiện:** gửi RabbitMQ và webhook qua bảng outbox, được ghi trong cùng transaction với tiền.
- **Kiểm chứng được:** test đồng thời, test E2E với Testcontainers, load test JMeter, và job đối soát chạy hằng đêm.

| Phần | Công nghệ | Thư mục |
|---|---|---|
| Backend | Java 17, Spring Boot 3.3.5, PostgreSQL 16, Redis 7, RabbitMQ 4, Flyway | `src/` |
| Trang quản trị | Vite 8, React 19, TypeScript 7, TanStack Query 5, Tailwind 4 | [`admin-web/`](admin-web/README.md) |
| App người dùng | Flutter 3.47 (Dart 3.13), Riverpod 3, go_router, Dio | [`mobile/`](mobile/README.md) |
| Kiểm thử | JUnit 5, Mockito, Testcontainers, ArchUnit, JMeter 5.6.3 | `src/test/`, `loadtest/` |

## Kiến trúc: Modular Monolith

Một ứng dụng Spring Boot, một database, chia module theo nghiệp vụ. Module chỉ gọi nhau qua service interface ở ranh giới, và quy tắc này được ArchUnit kiểm trong test.

```mermaid
flowchart LR
    subgraph Clients
        M[Mobile app<br/>Flutter]
        A[Admin web<br/>React]
        MS[Merchant server]
    end

    subgraph App["Spring Boot app (modular monolith)"]
        direction TB
        AUTH[auth<br/>login, JWT, refresh, PIN, OTP]
        TX[transaction<br/>transfer, cash, reversal,<br/>fees, limits, schedules, QR]
        W[wallet<br/>lockInOrder, debit/credit]
        L[ledger<br/>double entry, reconciliation]
        WH[webhook<br/>merchant endpoints]
        N[notification<br/>RabbitMQ consumer]
        INF[infrastructure<br/>security, idempotency, outbox,<br/>rate limit, audit, errors]
    end

    PG[(PostgreSQL 16)]
    R[(Redis 7<br/>rate-limit counters)]
    MQ[[RabbitMQ 4]]

    M -->|HTTPS + JWT| App
    A -->|HTTPS + JWT| App
    TX --> W
    TX --> L
    TX --> AUTH
    TX --> INF
    WH --> INF
    App --> PG
    INF -->|PIN / OTP / login counters| R
    INF -->|outbox relay| MQ
    MQ --> N
    WH -->|signed POST, outside transactions| MS
```

Chi tiết (sơ đồ module, ERD, sơ đồ tuần tự, sơ đồ trạng thái): [docs/architecture.md](docs/architecture.md).

**Bất biến về tiền:**
1. **Kiểu dữ liệu:** tiền là `BigDecimal` / `NUMERIC(19,4)`, trong JSON là chuỗi. Không bao giờ dùng float.
2. **Kế toán kép:** mọi thay đổi số dư đi kèm các dòng `ledger_entries`. Bảng này append-only (trigger chặn UPDATE/DELETE) và cân bằng DEBIT = CREDIT (trigger kiểm lúc COMMIT).
   - Mỗi ví có `balance = SUM(CREDIT) − SUM(DEBIT)`.
   - Tổng mọi ví, kể cả ví SYSTEM, luôn bằng 0.
3. **Khóa ví:** ghi số dư thì khóa ví `PESSIMISTIC_WRITE`, theo thứ tự UUID tăng dần.
4. **Idempotency:** mọi API ghi tiền và API ghi của admin bắt buộc `X-Idempotency-Key`.
5. **Không gọi I/O ngoài trong `@Transactional`:** RabbitMQ và webhook đi qua outbox.

Lý do của từng lựa chọn: [docs/design-decisions.md](docs/design-decisions.md). Hạn chế: [docs/known-limitations.md](docs/known-limitations.md).

## Chạy bằng Docker Compose

Cần Docker 24+ và Docker Compose v2.

**1. Tạo file cấu hình:**

```bash
cp .env.example .env
```

Điền mọi giá trị `change_me`. Mỗi secret tạo riêng bằng lệnh dưới đây:

```bash
openssl rand -base64 32
```

**2. Tạo hash mật khẩu cho ADMIN đầu tiên.** Hash đặt trong nháy đơn trong `.env`; xem [docs/admin-bootstrap.md](docs/admin-bootstrap.md).

```bash
scripts/bcrypt-hash.sh
```

**3. Build và chạy.** Lệnh chờ tới khi mọi service healthy:

```bash
docker compose up -d --build --wait
```

- API: http://localhost:8080
- Admin web: http://localhost:8081
- **Dừng nhưng giữ dữ liệu:** `docker compose down`.
- **`docker compose down -v` xóa vĩnh viễn toàn bộ dữ liệu.**

Chi tiết, sao lưu và sự cố thường gặp: [docs/deployment.md](docs/deployment.md).

### Chạy native khi phát triển

PostgreSQL và Redis cài trên máy. RabbitMQ chạy bằng Docker, chỉ publish trên 127.0.0.1:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d rabbitmq
```

```bash
set -a && . ./.env && set +a && mvn spring-boot:run
```

**Admin web** (Vite dev server, cổng 5173):

```bash
npm --prefix admin-web run dev
```

**Profile `dev`** (`SPRING_PROFILES_ACTIVE=dev`) chỉ dùng trên máy dev, không bao giờ dùng với người dùng thật:
- In mã OTP ra log.
- Cho webhook dùng `http`.
- Bật Swagger UI ở http://localhost:8080/swagger-ui.html.

## Biến môi trường

Mẫu đầy đủ kèm chú thích nằm ở [`.env.example`](.env.example). `.env` nằm trong `.gitignore`.

| Biến | Bắt buộc | Ý nghĩa |
|---|---|---|
| `DB_URL`, `DB_USER`, `DB_PASS` | có | PostgreSQL. Compose dùng `POSTGRES_DB` để tạo database |
| `DB_POOL_SIZE`, `DB_CONNECTION_TIMEOUT` | không | Hikari (mặc định 20 connection, chờ 30000 ms); xem performance.md mục 6 |
| `JWT_SECRET` | có | Base64, ≥ 256 bit: thiếu thì app không khởi động |
| `JWT_EXPIRATION` | không | Thời gian sống của access token, ms (mặc định 900000 = 15 phút) |
| `REFRESH_TOKEN_TTL` | không | Thời gian sống của refresh token, ISO-8601 (mặc định `P7D`) |
| `BCRYPT_STRENGTH` | không | Cost BCrypt cho mật khẩu và PIN (mặc định 10) |
| `QR_SIGNING_KEY`, `OTP_SECRET` | có | Khóa HMAC của QR thanh toán và OTP |
| `WEBHOOK_ENC_KEY` | có | Đúng 256 bit, khóa AES-256-GCM mã hóa secret webhook |
| `ADMIN_BOOTSTRAP_PHONE`, `ADMIN_BOOTSTRAP_PASSWORD_HASH` | lần đầu | Tạo ADMIN đầu tiên khi chưa có ADMIN nào |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | có (password tùy) | Bộ đếm rate limit (PIN, OTP, login) |
| `RABBITMQ_HOST`, `RABBITMQ_PORT`, `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | có | Broker nhận sự kiện từ outbox |
| `ALLOWED_ORIGINS` | có | CORS, danh sách phân cách bằng dấu phẩy, không cho `*` |
| `FORWARD_HEADERS_STRATEGY` | không | `none`; chỉ đặt `native` khi chạy sau reverse proxy |
| `APP_PORT`, `ADMIN_WEB_PORT`, `PUBLIC_API_URL` | chỉ compose | Cổng publish và URL API mà admin web nhìn thấy |
| `SPRING_PROFILES_ACTIVE` | không | Để trống là chạy như production; `dev` chỉ để demo |

## Cấu trúc thư mục

```text
.
├── src/main/java/com/mockwallet/
│   ├── auth/            đăng ký, đăng nhập, refresh token, PIN, OTP, quản trị user
│   ├── wallet/          ví, khóa theo thứ tự, debit/credit
│   ├── transaction/     chuyển tiền, nạp/rút, hoàn tiền, phí, hạn mức, lịch, QR, lịch sử
│   ├── ledger/          sổ cái, đối soát
│   ├── notification/    consumer RabbitMQ
│   ├── webhook/         webhook merchant
│   ├── infrastructure/  security, idempotency, outbox, rate limit, audit, lỗi, OpenAPI
│   └── loadtest/        seeder (chỉ profile loadtest)
├── src/main/resources/
│   ├── db/migration/    Flyway V1..V6 (schema là nguồn sự thật)
│   └── application*.yml cấu hình theo profile: dev, test, loadtest, sqlstats
├── src/test/            unit, integration (DB test), E2E (Testcontainers), ArchUnit, contract OpenAPI
├── admin-web/           trang quản trị (React)
├── mobile/              app người dùng (Flutter)
├── loadtest/            JMeter plan và script kiểm tra sau tải
├── docs/                tài liệu (xem bảng bên dưới); openapi.json là contract API
├── scripts/             tiện ích (băm BCrypt cho ADMIN đầu tiên)
├── Dockerfile, docker-compose*.yml
└── .env.example
```

## Kiểm thử

**Backend.** Test dùng DB riêng `mock_ewallet_test` (profile `test`), không bao giờ ghi vào DB dev:

```bash
set -a && . ./.env && set +a && mvn test
```

- **Test E2E** (`WalletEndToEndTest`) và `OutboxRabbitMqTest` dùng Testcontainers. Không có Docker thì hai test này tự bỏ qua.
- Nếu shell chưa nhận group `docker`:

```bash
sg docker -c "mvn test"
```

**Admin web:**

```bash
npm --prefix admin-web run lint && npm --prefix admin-web run build
```

**Mobile** (chạy trong thư mục `mobile/`):

```bash
flutter analyze && flutter test
```

**Load test:** xem [docs/loadtest-guide.md](docs/loadtest-guide.md); kết quả đo thật ở [docs/performance.md](docs/performance.md).

| Loại test | Ví dụ | Kiểm điều gì |
|---|---|---|
| Đồng thời | `TransferConcurrencyTest`, `CashConcurrencyTest` | 100 lệnh A→B cùng 100 lệnh B→A không deadlock; 50 lệnh rút từ ví chỉ đủ 10 lệnh: đúng 10 thành công, không âm |
| Idempotency | `TransferConcurrencyTest`, `CashApiTest`, `IdempotencyServiceImplTest` | Gửi trùng key song song chỉ chuyển tiền một lần; replay có `X-Idempotency-Replayed`; khác body thì 409 |
| Kiến trúc | `ArchitectureTest` | Ranh giới module, ai được ghi ledger |
| Contract | `OpenApiContractTest` | API khớp `docs/openapi.json`; mọi API ghi có header idempotency |
| E2E | `WalletEndToEndTest` | HTTP thật, PostgreSQL, Redis, RabbitMQ thật, job nền chạy thật |

## API

- **Contract OpenAPI 3:** [docs/openapi.json](docs/openapi.json).
- **Header, mã lỗi và cách client xử lý:** [docs/api.md](docs/api.md).
- **Swagger UI và `/v3/api-docs`** chỉ bật ở profile `dev`. Môi trường thật không có hai đường dẫn này.

## Tài liệu

| Tài liệu | Nội dung |
|---|---|
| [architecture.md](docs/architecture.md) | Module, ERD, sơ đồ tuần tự chuyển tiền, sơ đồ trạng thái |
| [design-decisions.md](docs/design-decisions.md) | Các quyết định thiết kế: vấn đề, phương án, lý do, đánh đổi |
| [architecture-review.md](docs/architecture-review.md) | Rà soát SOLID, design pattern, Clean Architecture: số đo, các vi phạm đã sửa |
| [known-limitations.md](docs/known-limitations.md) | Hạn chế đã biết và hướng cải tiến |
| [api.md](docs/api.md) | Header, mã lỗi, xác thực |
| [demo-script.md](docs/demo-script.md) | Kịch bản demo 10 phút |
| [defense-qa.md](docs/defense-qa.md) | Câu hỏi hội đồng và gợi ý trả lời |
| [performance.md](docs/performance.md) | Kết quả JMeter thật |
| [wallet_context_document.md](docs/wallet_context_document.md) | Nghiệp vụ và schema gốc |
| [transaction-audit.md](docs/transaction-audit.md) | Kiểm toán transaction/locking, bản sửa F1–F7 |
| [fees-and-limits.md](docs/fees-and-limits.md), [scheduled-transfers.md](docs/scheduled-transfers.md) | Phí, hạn mức, chuyển tiền định kỳ |
| [messaging-guide.md](docs/messaging-guide.md), [merchant-webhooks.md](docs/merchant-webhooks.md) | Outbox, RabbitMQ, webhook |
| [deployment.md](docs/deployment.md), [admin-bootstrap.md](docs/admin-bootstrap.md), [admin-web-guide.md](docs/admin-web-guide.md) | Triển khai, ADMIN đầu tiên, dùng trang quản trị |
| [loadtest-guide.md](docs/loadtest-guide.md) | Cách chạy load test |
