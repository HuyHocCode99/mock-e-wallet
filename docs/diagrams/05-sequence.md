# 05. Sơ đồ tuần tự

## 1. Mục đích và cách đọc

Sơ đồ tuần tự trả lời: **khi một yêu cầu đến, những lớp nào được gọi, theo thứ tự nào, và transaction bắt đầu, kết thúc ở đâu**. Lifeline là lớp thật trong code (hoặc PostgreSQL, Redis, RabbitMQ); thứ tự gọi đã đối chiếu với code.

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| Hình người | Tác nhân (app, admin) |
| Hình trụ | Kho dữ liệu: PostgreSQL, Redis |
| Hình hàng đợi | RabbitMQ |
| Số thứ tự trên mũi tên | Thứ tự các bước |
| Mũi tên liền / nét đứt | Lời gọi / giá trị trả về |
| Khung `group` có tên `@Transactional...` | **Ranh giới transaction**: mọi thứ trong khung commit hoặc rollback cùng nhau |
| `alt` / `else` | Các nhánh loại trừ nhau (thường là nhánh lỗi, ghi mã HTTP và `ErrorCode` thật) |
| `opt` | Bước chỉ chạy khi điều kiện đúng |
| `loop` | Lặp |
| Ghi chú vàng | Giải thích một quyết định thiết kế |

Mỗi luồng một sơ đồ. Tất cả là luồng **đã cài đặt**; phần gửi SMS/push thật chưa có nên không có lifeline nhà cung cấp.

## 2. Sơ đồ

### 5.1 Đăng ký

![Tuần tự đăng ký](img/05-seq-register.svg)

Mã nguồn: [`src/05-seq-register.puml`](src/05-seq-register.puml)

BCrypt chạy **trước** transaction (khoảng 100 ms) để không giữ kết nối DB trong lúc băm. Kiểm tra trùng SĐT trước chỉ là đường nhanh; lớp chặn thật là UNIQUE `uq_users_phone`.

### 5.2 Đăng nhập và xác thực JWT cho một request

![Tuần tự đăng nhập](img/05-seq-login.svg)

Mã nguồn: [`src/05-seq-login.puml`](src/05-seq-login.puml)

### 5.3 Chuyển tiền P2P

![Tuần tự chuyển tiền](img/05-seq-transfer.svg)

Mã nguồn: [`src/05-seq-transfer.puml`](src/05-seq-transfer.puml)

Ba nhánh lỗi brief yêu cầu: thiếu tiền (bước `INSUFFICIENT_FUNDS`), trùng khóa khác nội dung (`IDEMPOTENCY_KEY_REUSED`), gửi lại cùng khóa cùng nội dung (replay, trả kết quả cũ, không trừ tiền lần hai).

### 5.4 Nạp và rút tiền

![Tuần tự nạp rút](img/05-seq-cash.svg)

Mã nguồn: [`src/05-seq-cash.puml`](src/05-seq-cash.puml)

### 5.5 Hoàn tiền

![Tuần tự hoàn tiền](img/05-seq-reversal.svg)

Mã nguồn: [`src/05-seq-reversal.puml`](src/05-seq-reversal.puml)

### 5.6 Outbox → RabbitMQ → consumer

![Tuần tự outbox](img/05-seq-outbox.svg)

Mã nguồn: [`src/05-seq-outbox.puml`](src/05-seq-outbox.puml)

### 5.7 Gửi webhook cho merchant

![Tuần tự webhook](img/05-seq-webhook.svg)

Mã nguồn: [`src/05-seq-webhook.puml`](src/05-seq-webhook.puml)

### 5.8 Scheduler chạy lệnh hẹn giờ

![Tuần tự lịch](img/05-seq-schedule.svg)

Mã nguồn: [`src/05-seq-schedule.puml`](src/05-seq-schedule.puml)

## 3. Giải thích

| Luồng | Transaction | I/O ngoài transaction |
|---|---|---|
| Đăng ký | `TransactionTemplate` cho user + ví | BCrypt |
| Đăng nhập | Ngắn, chỉ khi ghi refresh token | Redis (bộ đếm), BCrypt |
| Chuyển tiền, nạp/rút | `TransferService` / `CashService`, từ claim idempotency tới complete | PIN (BCrypt + Redis), OTP (Redis) trong facade |
| Hoàn tiền | `ReversalService.reverse` | Không có |
| Outbox | Hai transaction ngắn: claim, ghi kết quả | Publish RabbitMQ ở giữa |
| Webhook | Claim và ghi kết quả | DNS, HTTP tới merchant ở giữa |
| Lịch | Claim ngắn; mỗi lần chạy một transaction riêng | Không có |

Mẫu chung: **mọi I/O ra ngoài (HTTP, RabbitMQ, Redis, BCrypt) đều nằm ngoài transaction cơ sở dữ liệu**, để transaction chỉ giữ khóa trong vài mili giây.

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. **Thứ tự khóa:** chuyển tiền khóa ví theo thứ tự UUID tăng dần; hoàn tiền khóa dòng giao dịch gốc **trước** rồi mới khóa ví. Hai thứ tự cố định này loại bỏ deadlock vòng.
2. **Idempotency nằm trong cùng transaction với tiền:** replay trả đúng status và body cũ kèm `X-Idempotency-Replayed: true`; khóa lỗi thì rollback cùng tiền.
3. **PIN trước OTP, OTP trước transaction:** sai PIN không làm mất OTP; OTP được đánh dấu theo cả khóa idempotency lẫn nội dung, nên chỉ retry đúng nội dung mới qua.
4. **Outbox tách hai transaction và fencing bằng `attempts`:** publish chậm hay instance chết giữa chừng không gây gửi trùng ngoài ý muốn hoặc ghi đè kết quả.
5. **Consumer at-least-once theo từng người nhận:** gửi rồi mới đánh dấu; lỗi giữa chừng thì nack, lần giao lại bỏ qua người đã nhận.

## 5. Nguồn đã dùng

`AuthController`, `RegistrationService`, `LoginService`, `LoginAttemptGuard`, `RefreshTokenService`, `JwtService`, `JwtAuthenticationFilter`, `WalletController`, `TransferController`, `TransferFacade`, `PinService`, `OtpService`, `TransferService`, `IdempotencyServiceImpl`, `WalletServiceImpl`, `DoubleEntryBooker`, `TransactionEvents`, `WalletCashController`, `CashFacade`, `CashService`, `AdminTransactionController`, `ReversalService`, `LedgerServiceImpl`, `AdminAuditService`, `OutboxJobs`, `OutboxRelay`, `OutboxPublisher`, `TransactionNotificationListener`, `ProcessedEventStore`, `NotificationSender`, `WebhookDispatcherJob`, `WebhookDispatcher`, `OutboxDeliveries`, `WebhookUrlGuard`, `WebhookSecretCipher`, `ScheduledTransferJob`, `ScheduledTransferRunner`, `ScheduledRunExecutor`; mã HTTP từ `ErrorCode`.
