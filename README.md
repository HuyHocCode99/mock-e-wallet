# Mock E-Wallet

Ví điện tử mô phỏng: đồ án tốt nghiệp, **không xử lý tiền thật**. Trọng tâm là tính đúng đắn của tiền khi có nhiều request đồng thời (kế toán kép, khóa bi quan, idempotency) và tích hợp hệ thống (Redis, RabbitMQ, webhook).

| Phần | Công nghệ | Thư mục |
|---|---|---|
| Backend | Java 17, Spring Boot 3.3.5, PostgreSQL 16, Redis 7, RabbitMQ 4 | `src/` |
| Trang quản trị | Vite 8, React 19, TypeScript 7, TanStack Query, Tailwind 4 | [`admin-web/`](admin-web/README.md) |
| App người dùng | Flutter 3.47 (Dart 3.13), Riverpod 3, go_router | [`mobile/`](mobile/README.md) |

## Kiến trúc

**Modular Monolith:** một ứng dụng Spring Boot, chia module theo nghiệp vụ.

| Module | Vai trò |
|---|---|
| `auth` | Đăng ký, đăng nhập (JWT 15 phút + refresh token xoay vòng), PIN, OTP, quản trị user |
| `wallet` | Ví, khóa ví theo thứ tự UUID, debit/credit |
| `transaction` | Chuyển tiền, nạp/rút, hoàn tiền, QR, phí và hạn mức, chuyển định kỳ, lịch sử |
| `ledger` | Sổ cái append-only (bút toán kép) |
| `notification` | Consumer RabbitMQ (gửi thông báo, chống xử lý trùng) |
| `webhook` | Webhook cho merchant (ký HMAC, chống SSRF, retry) |
| `infrastructure` | Bảo mật, idempotency, outbox, rate limit, audit, xử lý lỗi, OpenAPI |

- **Ranh giới module:** module khác chỉ gọi nhau qua service interface. Ranh giới này được cưỡng chế bằng ArchUnit (`ArchitectureTest`).
- **Nguồn sự thật:**
  - Nghiệp vụ và schema: [docs/wallet_context_document.md](docs/wallet_context_document.md).
  - Quy ước kỹ thuật: [CLAUDE.md](CLAUDE.md).

### Bất biến về tiền

1. **Kiểu dữ liệu:** tiền là `BigDecimal` / `NUMERIC(19,4)`, trong JSON là chuỗi. Không bao giờ dùng float.
2. **Kế toán kép:** mọi thay đổi số dư đi kèm các dòng `ledger_entries`.
   - Kiểm được bằng đối soát: mỗi ví có `balance = SUM(CREDIT) − SUM(DEBIT)`.
   - Tổng mọi ví (kể cả ví SYSTEM) luôn bằng 0.
3. **Khóa ví:** ghi số dư thì khóa ví `PESSIMISTIC_WRITE` theo thứ tự UUID tăng dần, nên không deadlock và không âm tiền.
4. **Idempotency:** mọi API ghi tiền và API ghi của admin bắt buộc header `X-Idempotency-Key`.
   - Gửi lại cùng key thì nhận lại đúng response cũ, kèm header `X-Idempotency-Replayed: true`.
5. **Không gọi I/O ngoài trong transaction:** RabbitMQ và webhook đi qua bảng outbox, được ghi trong cùng transaction với tiền.

## Chạy

**Cấu hình** (một lần):

```bash
cp .env.example .env
```

Điền mọi giá trị `change_me`; mỗi secret tạo bằng `openssl rand -base64 32`. `.env` nằm trong `.gitignore`.

### Cách 1: Docker Compose (đủ mọi thứ)

```bash
docker compose up -d --build --wait
```

- API: http://localhost:8080
- Admin-web: http://localhost:8081
- Chi tiết, sao lưu và cảnh báo về `down -v`: [docs/deployment.md](docs/deployment.md).

### Cách 2: chạy native khi phát triển

PostgreSQL và Redis cài trên máy. RabbitMQ chạy bằng Docker, chỉ publish trên 127.0.0.1:

```bash
docker compose -f docker-compose.yml -f docker-compose.dev.yml up -d rabbitmq
```

```bash
set -a && . ./.env && set +a && mvn spring-boot:run
```

- **ADMIN đầu tiên:** xem [docs/admin-bootstrap.md](docs/admin-bootstrap.md).
- **Profile `dev`** (`SPRING_PROFILES_ACTIVE=dev`) chỉ dùng trên máy dev, không bao giờ trên môi trường thật:
  - In mã OTP ra log.
  - Bật Swagger UI ở http://localhost:8080/swagger-ui.html.
- **Admin-web:**

```bash
npm --prefix admin-web run dev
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

**Admin-web:**

```bash
npm --prefix admin-web run lint && npm --prefix admin-web run build
```

**Mobile** (chạy trong thư mục `mobile/`):

```bash
flutter analyze && flutter test
```

**Load test (JMeter):**
- Hướng dẫn: [docs/loadtest-guide.md](docs/loadtest-guide.md).
- Kết quả đo thật: [docs/performance.md](docs/performance.md).

## API

- **Contract OpenAPI 3:** [docs/openapi.json](docs/openapi.json), sinh từ controller bởi springdoc.
- `OpenApiContractTest` fail khi API lệch khỏi file này. Sau khi đổi API có chủ đích, sinh lại file:

```bash
mvn test -Dtest=OpenApiContractTest -Dopenapi.write=true
```

- **Swagger UI và `/v3/api-docs`** chỉ bật ở profile `dev`. Môi trường thật không có hai đường dẫn này.
- **Response:**
  - Thành công: `ApiResponse{code, message, data}`.
  - Lỗi: `application/problem+json` có `code` ổn định và `errors` (lỗi theo từng trường).

## Tài liệu

| Tài liệu | Nội dung |
|---|---|
| [wallet_context_document.md](docs/wallet_context_document.md) | Nghiệp vụ, schema gốc |
| [transaction-audit.md](docs/transaction-audit.md) | Kiểm toán transaction/locking, các bản sửa F1–F7 |
| [fees-and-limits.md](docs/fees-and-limits.md) | Phí (bút toán 3 dòng) và hạn mức |
| [scheduled-transfers.md](docs/scheduled-transfers.md) | Chuyển tiền định kỳ |
| [messaging-guide.md](docs/messaging-guide.md) | Outbox, RabbitMQ, DLQ |
| [merchant-webhooks.md](docs/merchant-webhooks.md) | Webhook merchant, cách verify chữ ký |
| [admin-bootstrap.md](docs/admin-bootstrap.md) / [admin-web-guide.md](docs/admin-web-guide.md) | Tạo ADMIN đầu tiên / dùng trang quản trị |
| [deployment.md](docs/deployment.md) | Docker, actuator, sao lưu |
| [loadtest-guide.md](docs/loadtest-guide.md) / [performance.md](docs/performance.md) | Cách chạy load test / kết quả |

## Giới hạn đã biết

- **Không có cổng thanh toán hay ngân hàng thật:** nạp/rút tiền là mô phỏng; SMS OTP chỉ in ra log ở profile `dev`.
- **Ví nóng là hot row:** mọi giao dịch vào cùng một ví, và mọi nạp/rút (ví `SYSTEM_CASH`), chạy tuần tự trên một khóa hàng. Số liệu đo nằm trong performance.md.
- **App mobile:**
  - Đã build APK debug nhưng chưa chạy trên điện thoại hay emulator thật.
  - Quét QR bằng camera chưa được thử.
  - Chưa build iOS: cần macOS.
