# Mock E-Wallet — hướng dẫn cho AI assistant

Dự án học tập (đồ án), không xử lý tiền thật. Modular Monolith, Java 17, Spring Boot 3.3.x, PostgreSQL 16.
Nguồn sự thật về nghiệp vụ và schema: [docs/wallet_context_document.md](docs/wallet_context_document.md).

## Vai trò
Senior Java Backend Architect kiêm Technical Mentor. Giải thích bằng tiếng Việt, giữ nguyên thuật ngữ tiếng Anh.

## Quy tắc cho mọi task
1. Trước khi làm: đọc file này và docs/wallet_context_document.md, chạy `git status`, xem cấu trúc package, kiểm tra `java -version` và `mvn -v`. Không giả định phiên bản.
2. Giải thích trước khi code: vấn đề, cách giải, luồng xử lý, vì sao chọn cách này thay vì cách khác. Sau đó viết code và giải thích đoạn quan trọng.
3. Schema là nguồn sự thật. Đổi schema = migration Flyway MỚI (V2, V3...). Không bao giờ sửa migration đã áp dụng.
4. Bất biến nghiệp vụ:
   - Tiền: chỉ `BigDecimal` / `NUMERIC(19,4)`. Cấm float/double.
   - Mọi thay đổi số dư phải kèm bút toán kép trong `ledger_entries`.
   - Mọi thao tác ghi số dư phải khóa ví `PESSIMISTIC_WRITE`, theo thứ tự UUID tăng dần.
   - Mọi API ghi bắt buộc header `X-Idempotency-Key`.
5. Không có I/O ngoài (HTTP, email, RabbitMQ, webhook) trong `@Transactional`. Dùng Outbox. Cảnh báo nếu thấy vi phạm, kể cả code cũ.
6. Không hardcode secret, dùng `${ENV_VAR}`. Không log password, PIN, token, secret.
7. Không thêm dependency khi chưa nêu tên, lý do và được người dùng đồng ý. Chỉ dùng thư viện chính thức, ổn định.
8. Tránh overengineering: không tạo interface/abstraction khi chưa cần, trừ ranh giới giữa các module.
9. Không chạy lệnh phá hủy dữ liệu (rm, git reset --hard, drop database...) khi chưa hỏi.
10. Chỉ nói "đã chạy test" khi thực sự đã chạy, kèm kết quả thật. Không chạy được thì nói rõ.
11. Kết thúc task: liệt kê file tạo/sửa, phần chưa làm, 3 điểm dễ sai nhất, 3 câu hỏi tự kiểm tra.

## Quy ước đã chốt
- Package gốc `com.mockwallet`. Mỗi module (`auth`, `wallet`, `transaction`, `ledger`) có `entity/`, `repository/`, `service/`, `dto/`, `exception/` khi cần. Dùng chung: `infrastructure/` (exception, idempotency, common/response).
- Module khác chỉ gọi qua service interface ở ranh giới (`UserQueryService`, `WalletService`, `LedgerService`, `IdempotencyService`), không gọi Repository của module khác. Tham chiếu chéo module bằng UUID, không dùng `@ManyToOne`.
- Service ở ranh giới module dùng `@Transactional(propagation = MANDATORY)`.
- Mọi di chuyển tiền giữa 2 ví (debit + credit + dòng `transactions` + 2 dòng ledger) đi qua `DoubleEntryBooker.book(...)` trong module transaction, gọi SAU `lockInOrder`. Quy ước: source = ví bị DEBIT, destination = ví được CREDIT. CASH_IN: DEBIT SYSTEM_CASH / CREDIT user; CASH_OUT ngược lại. ID ví SYSTEM được cache lúc khởi động (`getSystemWalletId`), không cache số dư.
- Bất biến kiểm tra được: mọi ví `balance = SUM(CREDIT) − SUM(DEBIT)` và tổng số dư mọi ví = 0. SYSTEM_CASH là hot row (đo được khoảng 7 ms/giao dịch tuần tự).
- Khóa ví: lấy id bằng `findIdByUserIdAndCurrency` → `WalletService.lockInOrder` (sắp theo `UUID.toString()`, khớp thứ tự uuid của PostgreSQL) → `debit/credit` (từ chối nếu ví chưa khóa). Không nạp `Wallet` không khóa trong transaction ghi số dư.
- Entity: Lombok chỉ `@Getter @Setter @Builder @NoArgsConstructor @AllArgsConstructor`, không `@Data/@ToString/@EqualsAndHashCode`. `Wallet.balance` không có setter.
- Bảo mật: JWT HS256 (JJWT 0.12), `app.jwt.secret` ≥ 256 bit (fail-fast), token 15 phút, không refresh token. Principal là `AuthenticatedUser(userId, role)`, lấy bằng `@AuthenticationPrincipal`. userId luôn lấy từ JWT, không lấy từ body. `JwtAuthenticationFilter` không phải `@Component` (tránh bị đăng ký 2 lần). User bị khóa: token cũ còn hiệu lực ≤ 15 phút, nhưng các thao tác ghi tự kiểm tra lại status trong DB.
- Không log dữ liệu nhạy cảm: pgjdbc `logServerErrorDetail: false`; lỗi constraint chỉ log tên constraint. Sau mỗi task, grep log test để kiểm tra.
- `/register` và `/pin` không dùng `X-Idempotency-Key` (chưa có user_id; request_hash của PIN sẽ brute-force được) — lệch có chủ đích khỏi quy tắc 4.
- API: thành công trả `ApiResponse{code,message,data}`; lỗi trả ProblemDetail (`application/problem+json`, có thêm `code` và `errors`) qua `Problems.of(...)`. `detail` không bao giờ chứa SQL, tên bảng/constraint, stack trace hay số dư.
- Tiền trong JSON là chuỗi (`@JsonFormat(shape = STRING)`), `write-bigdecimal-as-plain: true`.
- Thao tác ghi cần PIN: `XxxFacade` (không `@Transactional`, có assert không có transaction) kiểm tra PIN qua `PinVerifier` rồi mới gọi service có transaction. Sai PIN là 403, không phải 401.
- Replay idempotent trả đúng status + body đã lưu và header `X-Idempotency-Replayed: true`. JSONB đổi thứ tự key, nên so sánh body theo cây JSON.
- Rate limit (Redis, chỉ chứa bộ đếm `rl:*`, key đã hash, KHÔNG BAO GIỜ chứa dữ liệu tiền): `FailureCounter` dùng Lua (INCR+PEXPIRE nguyên tử). Login: phone+IP 5/15p và phone 20/15p, fail-open. PIN: 5 lần sai khóa 30p, dùng chung cho chuyển tiền và đổi PIN, fail-closed (503). Vượt ngưỡng: 429 + `Retry-After`. Không gọi Redis bên trong `@Transactional`.
- Phía đọc: `TransactionQueryService` (`@Transactional(readOnly = true)`) dùng 1 câu SQL native JOIN cho mỗi request (không N+1; test kiểm bằng Hibernate statistics). Đây là read model được phép JOIN bảng của nhiều module; phía ghi vẫn giữ ranh giới. Lịch sử phân trang keyset theo `(created_at, id)` với cursor Base64 opaque, `limit` 1..100. Giao dịch của người khác → 404. Đối tác chỉ hiện số điện thoại đã che (`PhoneNumbers.mask`) hoặc `LINKED_BANK`. Endpoint số dư: `Cache-Control: no-store`.
- Hoàn tiền (`ReversalService`, chỉ ADMIN, kiểm tra lại role trong DB): khóa dòng transaction gốc (`findByIdForUpdate`) TRƯỚC, rồi mới khóa các ví qua `lockInOrder`. Mỗi dòng ledger gốc được nhân bản với chiều ngược lại (không sửa hay xóa dòng cũ). Gốc chuyển `COMPLETED → REVERSED`. Ví USER không đủ tiền thì trả 422 `REVERSAL_INSUFFICIENT_FUNDS`, không bao giờ để âm. Audit nằm trong chính dòng REVERSAL (`initiated_by`, `description`, `reversal_of_id`).
- Đối soát (`ReconciliationService`): `@Transactional(readOnly = true, isolation = REPEATABLE_READ)`, 5 kiểm tra (a–e), `GET /api/v1/admin/reconciliation`.
- Idempotency key: INSERT trong CÙNG transaction với tiền, nên không bao giờ có dòng `IN_PROGRESS` đã commit (đừng tách `claim()` sang `REQUIRES_NEW`). Key hết hạn sau 24h (`expires_at`), được `IdempotencyKeyCleaner` xóa theo lô 1000, mỗi lô một transaction, `FOR UPDATE SKIP LOCKED` (an toàn khi nhiều instance). Job `@Scheduled` cấu hình ở `app.idempotency.cleanup.*`, tắt trong test. Context test có bật scheduler phải `@DirtiesContext`.
- Admin API (`/api/v1/admin/**`): 3 lớp bảo vệ: (1) URL rule trong `SecurityConfig`; (2)+(3) `@PreAuthorize(AdminOnly.EXPRESSION)` = `hasRole('ADMIN')` + bean `@adminAccess` kiểm tra lại ADMIN và ACTIVE trong DB. Mọi controller admin mới phải dùng `AdminOnly.EXPRESSION`. Module khác KHÔNG import từ auth (bean được gọi theo tên). KHÔNG có endpoint sửa balance. Hành động ghi của admin đi qua `IdempotencyService.execute(...)`. Đóng băng ví khóa dòng ví (`findByIdForUpdate`), cấm đóng băng ví SYSTEM. Hoàn tiền cho phép ví FROZEN, chặn ví CLOSED. Tìm kiếm dùng `Specification` (tham số bind, escape LIKE bằng `Paging.likePrefix`), trả `PageResponse`, size ≤ 100. Thống kê là truy vấn tổng hợp trong snapshot REPEATABLE READ, theo ngày ở múi giờ `app.admin.stats-zone`.
- CORS: `ALLOWED_ORIGINS` (danh sách phân cách bằng dấu phẩy), không cho `*`, `allowCredentials(false)`. ADMIN đầu tiên: `ADMIN_BOOTSTRAP_PHONE` + `ADMIN_BOOTSTRAP_PASSWORD_HASH` (BCrypt, phải đặt trong nháy đơn ở .env), xem docs/admin-bootstrap.md.
- admin-web (Task 14, AI đã dựng toàn bộ theo yêu cầu): Vite 8 + React 19 + TS 7 ở `admin-web/`; lint bằng oxlint (`npm run lint`), build bằng `npm run build`. Thư viện đã duyệt: react-router 8, @tanstack/react-query 5, tailwindcss 4 + @tailwindcss/vite. HTTP chỉ qua `src/lib/apiClient.ts` (fetch); tiền chỉ qua `src/lib/money.ts` (BigInt); UUID dùng crypto.randomUUID(); key idempotency sinh một lần khi mở hộp thoại. Token lưu sessionStorage (giới hạn: bị XSS thì mất token ≤ 15 phút). tsconfig bật `erasableSyntaxOnly` + `verbatimModuleSyntax`: không dùng enum hay parameter property, luôn `import type`. `.claude/launch.json` có cấu hình `admin-web`, `backend-dev`, `backend-testdb`.
- mobile (Task 15B, AI dựng toàn bộ): Flutter 3.47.8 / Dart 3.13.7 ở `mobile/`. Thư viện đã duyệt: dio, flutter_riverpod 3, go_router, flutter_secure_storage, qr_flutter, mobile_scanner. UUID, `Money` và định dạng ngày là code tự viết; font Be Vietnam Pro đóng gói trong `assets/fonts`.
  - Cấu trúc: `lib/data` (ApiClient Dio, ApiError, repositories, TokenStorage), `lib/domain/models`, `lib/presentation` (screens, widgets, state).
  - Tiền chỉ dùng `core/money.dart` (BigInt 1/10.000), không dùng double. Key idempotency dùng `IntentKey`: giữ nguyên key khi retry hoặc gửi kèm OTP, đổi key khi thành công hoặc khi đổi dữ liệu.
  - Riverpod 3 tự retry provider lỗi, đã tắt bằng `ProviderScope(retry: (_, _) => null)`. Redirect của router chỉ ép vào `/pin` chứ không tự đưa ra, nên phải `context.go('/home')` sau khi tạo PIN lần đầu.
  - Backend kiểm tra PIN trước OTP, nên app giữ OTP khi PIN sai.
  - Lệnh: `flutter analyze`, `flutter test`, `dart format lib test` (page_width 120).
  - Chạy bản web để xem thử: `flutter build web` rồi dùng launch config `mobile-web` (cổng 5174) và `backend-mobile` (DB test, profile dev in OTP ra log, CORS gồm 5173 và 5174).
  - Linux desktop cần `libsecret-1-dev libjsoncpp-dev` (máy dev chưa cài). Chưa có Android SDK hay emulator.
- QR thanh toán (`PaymentQrService`, module transaction): `mockwallet:pay?v=1&to=..[&amount][&note]&sig=HMAC(QR_SIGNING_KEY)`. Chữ ký chỉ chứng minh nguồn gốc/không bị sửa, KHÔNG làm nội dung QR đáng tin: `/transfers` không nhận QR, amount/note chỉ để điền sẵn. `POST /api/v1/wallet/qr/verify` chỉ đọc.
- OTP (`auth/otp`): chuyển tiền > `app.otp.transfer-threshold` cần OTP. Mã 6 số từ `SecureRandom`; Redis chỉ lưu `HMAC(OTP_SECRET, user|purpose|receiver|amount|code)`, TTL 5 phút; so sánh constant-time; tiêu thụ nguyên tử bằng Lua (thay bằng `used:<hash(idempotency key)>` để retry cùng key vẫn replay được); 5 lần sai khóa 15 phút (FailureCounter). Kiểm tra trong `TransferFacade`: có OTP chưa → PIN → OTP → transferMoney, tất cả ngoài transaction. Gửi mã qua `OtpSender`; chỉ profile `dev` in mã ra log. `/otp/request` không dùng `X-Idempotency-Key` (lệch có chủ đích, giống /register và /pin).
- Outbox + RabbitMQ (Task 16, chi tiết ở docs/messaging-guide.md): mọi giao dịch tiền (transfer, cash-in/out, reversal) ghi một dòng `outbox_events` qua `TransactionEvents` → `OutboxService.append` (MANDATORY) trong CÙNG transaction, sau booking và không có trên đường replay. Payload chỉ có id, loại, amount (chuỗi), currency, thời gian, `recipients{userId, IN/OUT}`; cấm số dư, SĐT, description.
  - `OutboxRelay`: claim (`UPDATE … RETURNING`, `FOR UPDATE SKIP LOCKED`) → publish NGOÀI transaction (publisher confirms + `mandatory`, unroutable = lỗi) → ghi kết quả. Fencing bằng `attempts`. Backoff 2s·2^(n-1), tối đa 10 phút, ±20%; 15 lần thì FAILED. Dòng PROCESSING quá 2 phút được phục hồi về PENDING (+1 attempt).
  - Topology: exchange topic `wallet.events`, DLX `wallet.events.dlx`; queue quorum `notification.transactions` (bind `transaction.#`, `x-delivery-limit 5`) và DLQ `notification.transactions.dlq`.
  - Consumer `TransactionNotificationListener` (module `notification`, ack thủ công): dedup bằng bảng `processed_events` (V2, PK consumer+event_id), ghi marker TRƯỚC rồi gửi ngoài transaction; gửi lỗi thì xóa marker và nack requeue; message hỏng thì reject vào DLQ.
  - Test: relay và jobs tắt trong profile test (gọi `relayBatch(1)` trực tiếp, đặt dòng cần test `next_attempt_at = 'epoch'` vì DB test có backlog PENDING). `OutboxRabbitMqTest` dùng Testcontainers (1.21.4) và tự skip khi không có Docker.
  - Admin: `/api/v1/admin/outbox` (list, summary, `/{id}/requeue`, `/requeue-failed`). Chỉ FAILED → PENDING, attempts = 0.
- Webhook merchant (Task 17, module `webhook`, chi tiết ở docs/merchant-webhooks.md): API `/api/v1/merchant/webhooks` bảo vệ 3 lớp như admin (`MerchantOnly.EXPRESSION`, bean `@merchantAccess` kiểm tra MERCHANT+ACTIVE trong DB). Admin đổi role USER↔MERCHANT qua `POST /api/v1/admin/users/{id}/role` (không bao giờ cấp ADMIN).
  - Secret: `whsec_` + 32 byte SecureRandom, chỉ hiện 1 lần (bản lưu để replay idempotency bị xóa secret). Lưu bằng AES-256-GCM (`WebhookSecretCipher`, khóa `WEBHOOK_ENC_KEY` đúng 32 byte, nonce ngẫu nhiên, AAD = id endpoint, định dạng `v1:`+Base64). Cấm log secret.
  - SSRF: `WebhookUrlGuard` kiểm tra lúc đăng ký (trong `MerchantWebhookFacade`, NGOÀI transaction vì có DNS) VÀ trước mỗi lần gửi (DNS rebinding). Chỉ https (dev cho http); mọi IP phải công khai; không redirect. `app.webhook.ssrf-exempt-hosts` CHỈ dùng trong test (127.0.0.1).
  - Ghi outbox: `TransactionEvents` → `WebhookEventService.enqueue` (MANDATORY) ghi 1 dòng WEBHOOK cho mỗi endpoint đang bật của user liên quan; lấy endpoint bằng `FOR KEY SHARE` để DELETE endpoint (FOR UPDATE) không làm hỏng FK của giao dịch đang chạy. Payload webhook chỉ có góc nhìn của merchant (direction của họ, không có user id khác).
  - `WebhookDispatcher`: claim WEBHOOK (dùng chung `OutboxDeliveries`), gửi song song bằng `HttpClient.sendAsync` NGOÀI transaction (connect 3s, request 5s), header `X-Event-Id`, `X-Timestamp`, `X-Signature` = hex(HMAC-SHA256(secret, ts + "." + body)). Thành công chỉ khi 2xx. Lỗi: backoff 5s·2^(n-1) tối đa 30 phút, 15 lần thì FAILED; `consecutive_failures` +1, đến 10 thì `is_active = false`; thành công thì reset 0.
  - Test: `WebhookIntegrationTest` dùng `com.sun.net.httpserver` làm server merchant; `MerchantSignatureVerifier` (test sources) là bản chạy được của code mẫu trong docs.
- `lock_timeout = 5s` đặt cho mỗi kết nối (application.yml). Hết thời gian chờ → 409 `RESOURCE_BUSY`.
- Lombok được override lên 1.18.42 vì máy dev chạy JDK 25 (mã vẫn biên dịch `release 17`).

## Chạy
- Biến môi trường trong `.env` (gitignored), mẫu ở `.env.example`.
- App: `set -a && . ./.env && set +a && mvn spring-boot:run` (DB dev `mock_ewallet`).
- Test: `set -a && . ./.env && set +a && mvn test`. Test dùng DB có `@ActiveProfiles("test")` → DB `mock_ewallet_test` (src/test/resources/application-test.yml). DB test tích lũy dữ liệu vì ledger là append-only. Không chạy test ghi dữ liệu lên DB dev.
- Docker 29 đã cài (user thuộc group `docker`; tiến trình mở trước khi thêm group thì chạy qua `sg docker -c "..."`). RabbitMQ dev: `docker compose up -d rabbitmq` (chỉ service này, Postgres/Redis chạy native). `OutboxRabbitMqTest` dùng Testcontainers, tự skip nếu không truy cập được Docker. RabbitMQ 4.x cấm queue transient không-exclusive: mọi queue (kể cả trong test) phải durable. Biến `RABBITMQ_USER/RABBITMQ_PASSWORD` và `WEBHOOK_ENC_KEY` bắt buộc (không có default). Redis cài bằng apt (`localhost:6379`, không password); test dùng Redis database 1 và FLUSHDB nó, dev dùng database 0.
- Load test: profile `loadtest` + `LoadTestSeeder` (chỉ chạy trên DB có tên chứa `loadtest`), JMeter plan `loadtest/jmeter/wallet-load.jmx`, script `loadtest/scripts/run.sh A|B|C|D`. `loadtest/data` chứa token: gitignored. Hướng dẫn: docs/loadtest-guide.md; báo cáo: docs/performance.md (chỉ điền số liệu JMeter thật). Profile `sqlstats` để soi số câu SQL mỗi request (không log bind values).
- VS Code (Red Hat Java) tự biên dịch vào cùng `target/classes`. Nếu `mvn test` báo `NoClassDefFoundError` hoặc `NoSuchFileException` trong target, đó là xung đột build: đợi VS Code build xong rồi chạy lại (không phải lỗi code).
- JDK 25 trên máy dev: surefire có `-Dnet.bytebuddy.experimental=true` để Mockito mock được class.
