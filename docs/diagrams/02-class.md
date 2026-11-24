# 02. Sơ đồ lớp

## 1. Mục đích và cách đọc

Sơ đồ lớp trả lời câu hỏi: **code được chia thành những lớp nào, mỗi lớp chịu trách nhiệm gì, và lớp nào được phép gọi lớp nào**. Dự án là *modular monolith*: một ứng dụng Spring Boot, chia thành các module có ranh giới rõ, kiểm tra tự động bằng ArchUnit (`architecture/ArchitectureTest`).

Gồm 10 sơ đồ:

| # | Sơ đồ | Lớp chính |
|---|---|---|
| 2.1 | Tổng quan ranh giới module | Chỉ các interface ở ranh giới và lớp gọi chúng |
| 2.2 | `auth` | Đăng ký, đăng nhập, PIN, OTP, refresh token, admin người dùng |
| 2.3 | `wallet` | Ví, khóa ví, ghi nợ/ghi có |
| 2.4 | `ledger` | Sổ cái và đối soát |
| 2.5 | `transaction` (a): chuyển tiền, nạp/rút | Facade, service, `DoubleEntryBooker` |
| 2.6 | `transaction` (b): lịch chuyển tiền | Runner, executor, máy trạng thái lịch |
| 2.7 | `transaction` (c): phí, hạn mức, hoàn tiền, truy vấn | |
| 2.8 | `infrastructure` (a): idempotency, bảo mật, nhật ký admin | |
| 2.9 | `infrastructure` (b): outbox và giới hạn tần suất | |
| 2.10 | `notification` và `webhook` | Consumer RabbitMQ, dispatcher webhook |

Kế hoạch ban đầu gộp `infrastructure` vào một sơ đồ. Tôi tách làm hai (2.8, 2.9) vì gộp lại sẽ quá 25 lớp.

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| Chữ (I) trong vòng tròn / `interface` | Interface Java |
| Chữ (C) / (E) trong vòng tròn | Lớp / enum |
| `<<record>>` | Record Java |
| `<<entity>>` | Lớp `@Entity` JPA (ánh xạ một bảng ở `01-erd.md`) |
| `<<repository>>` | Interface Spring Data JPA |
| `package` | Module (namespace) |
| `<<facade>>` | Lớp `XxxFacade`: kiểm PIN/OTP **ngoài** transaction rồi gọi service |
| `<<job>>` | Lớp chạy theo `@Scheduled` |
| `..\|>` | Triển khai interface |
| `..>` | Phụ thuộc: lớp bên trái gọi lớp bên phải (thường qua constructor injection) |
| `-->` | Kết hợp: giữ tham chiếu hoặc trả về đối tượng của lớp bên phải |
| `@Tx` trước tên phương thức | Phương thức có `@Transactional` (ranh giới transaction) |
| `MANDATORY` | `@Transactional(propagation = MANDATORY)`: chỉ chạy được bên trong transaction của người gọi |

Không có lớp "dự kiến" nào trong file này: mọi lớp đều có trong `src/main/java`. Thuộc tính và phương thức là **những cái chính**, không phải đầy đủ. Kiểu Java và generic giữ nguyên như trong code (`List<LedgerLine>`). Đường nối chỉ gồm đoạn thẳng và góc vuông. Phần dự kiến (nếu có) vẽ viền nét đứt; file này không có.

## 2. Sơ đồ

Sơ đồ vẽ bằng PlantUML; ảnh SVG sinh từ mã nguồn `.puml` (cách sinh lại: xem `README.md`).

### 2.1 Tổng quan ranh giới module

![Tổng quan ranh giới module](img/02-class-overview.svg)

Mã nguồn: [`src/02-class-overview.puml`](src/02-class-overview.puml)

`TransactionNotificationListener` không gọi module nghiệp vụ nào: nó chỉ nhận message từ RabbitMQ. `ledger` không phụ thuộc module nào khác.

### 2.2 Module `auth`

![Module auth](img/02-class-auth.svg)

Mã nguồn: [`src/02-class-auth.puml`](src/02-class-auth.puml)

Ngoài sơ đồ: `RegistrationService` và `AdminUserService` gọi `WalletService` (tạo ví, hiện số dư); `LoginService` dùng `JwtService` và `LoginAttemptGuard`; `PinService` dùng `PinAttemptGuard`; `OtpService` dùng Redis và `FailureCounter` (xem 2.8, 2.9). `NoDeliveryOtpSender` là triển khai thứ hai của `OtpSender` cho profile không phải `dev`.

### 2.3 Module `wallet`

![Module wallet](img/02-class-wallet.svg)

Mã nguồn: [`src/02-class-wallet.puml`](src/02-class-wallet.puml)

### 2.4 Module `ledger`

![Module ledger](img/02-class-ledger.svg)

Mã nguồn: [`src/02-class-ledger.puml`](src/02-class-ledger.puml)

`LedgerEntry` có `@Immutable`: Hibernate không bao giờ sinh câu UPDATE cho nó. `ReconciliationService.reconcile` chạy `readOnly` với `isolation = REPEATABLE_READ`.

### 2.5 Module `transaction` (a): chuyển tiền và nạp/rút

![Module transaction: chuyển tiền và nạp/rút](img/02-class-tx-transfer.svg)

Mã nguồn: [`src/02-class-tx-transfer.puml`](src/02-class-tx-transfer.puml)

`CashService` có cùng các phụ thuộc như `TransferService` (idempotency, phí, hạn mức, khóa ví, sự kiện); để sơ đồ dễ đọc, chỉ vẽ đường tới `DoubleEntryBooker`. `CashFacade` cũng dùng `PinVerifier` và `OtpVerifier` cho rút tiền.

### 2.6 Module `transaction` (b): lịch chuyển tiền

![Module transaction: lịch chuyển tiền](img/02-class-tx-schedule.svg)

Mã nguồn: [`src/02-class-tx-schedule.puml`](src/02-class-tx-schedule.puml)

`ScheduledTransferRunner` không có transaction; mỗi lần chạy là một transaction riêng trong `ScheduledRunExecutor`. Hai lớp tách nhau vì gọi phương thức `@Transactional` trong cùng một lớp (self-invocation) sẽ không qua proxy của Spring.

### 2.7 Module `transaction` (c): phí, hạn mức, hoàn tiền, truy vấn

![Module transaction: phí, hạn mức, hoàn tiền, truy vấn](img/02-class-tx-rules.svg)

Mã nguồn: [`src/02-class-tx-rules.puml`](src/02-class-tx-rules.puml)

`FeeCalculator` là lớp thuần (không Spring, không DB): dễ test và tính phí lại được bất cứ lúc nào. `ReversalService` dùng thêm `TransactionRepository`, `WalletService`, `LedgerService`, `TransactionEvents`, `IdempotencyService`, `AdminAuditService` (xem 2.1). `TransactionQueryService` và `AdminTransactionQueryService.stats` là **read model**: đọc bằng SQL native qua bảng của nhiều module; phía ghi vẫn giữ ranh giới.

### 2.8 Module `infrastructure` (a): idempotency, bảo mật, nhật ký admin

![Module infrastructure: idempotency, bảo mật, nhật ký admin](img/02-class-infra-core.svg)

Mã nguồn: [`src/02-class-infra-core.puml`](src/02-class-infra-core.puml)

`AdminOnly.EXPRESSION` là `hasRole('ADMIN') and @adminAccess.isActiveAdmin(authentication)`: bean `AdminAccess` (module `auth`) được gọi **theo tên** trong biểu thức, nên `infrastructure` không phải import `auth`. `RequestHasher` được mọi module dùng để băm nội dung request cho idempotency.

### 2.9 Module `infrastructure` (b): outbox và giới hạn tần suất

![Module infrastructure: outbox và giới hạn tần suất](img/02-class-infra-outbox.svg)

Mã nguồn: [`src/02-class-infra-outbox.puml`](src/02-class-infra-outbox.puml)

`FailureCounter` (gói `infrastructure.ratelimit`) đứng riêng: nó dùng Redis với script Lua (INCR + PEXPIRE nguyên tử), và được `LoginAttemptGuard`, `PinAttemptGuard`, `OtpService` của module `auth` gọi.

### 2.10 Module `notification` và `webhook`

![Module notification và webhook](img/02-class-async.svg)

Mã nguồn: [`src/02-class-async.puml`](src/02-class-async.puml)

## 3. Giải thích

### 3.1 Quy tắc phụ thuộc giữa các module (đo từ `import` thật)

| Module | Gọi sang module khác qua | Không bao giờ dùng |
|---|---|---|
| `auth` | `WalletService` (tạo ví khi đăng ký); `IdempotencyService`, `AdminAuditService`, `FailureCounter` | Repository của `wallet` |
| `wallet` | `IdempotencyService`, `AdminAuditService` | Module nghiệp vụ nào khác |
| `transaction` | `UserQueryService`, `PinVerifier`, `OtpVerifier` (auth); `WalletService` (wallet); `LedgerService` (ledger); `WebhookEventService` (webhook); `IdempotencyService`, `OutboxService`, `AdminAuditService` | Repository hay entity của module khác |
| `ledger` | Không gọi module nào | |
| `webhook` | `UserQueryService`; `OutboxService`, `OutboxDeliveries`, `IdempotencyService` | |
| `notification` | Chỉ `MessagingTopology` (tên exchange/queue) | |
| `infrastructure` | **Không import module nghiệp vụ nào** (ArchUnit kiểm) | |

Một ngoại lệ có chủ đích: `transaction` dùng enum `ledger.entity.EntryDirection` và record `ledger.service.LedgerLine` để tạo dòng bút toán. Quy tắc ArchUnit về entity chỉ áp dụng cho lớp entity, **không áp dụng cho enum** (ghi rõ trong `ArchitectureTest`).

### 3.2 Các mẫu thiết kế đáng chú ý

- **Facade ngoài transaction** (`TransferFacade`, `CashFacade`, `ScheduledTransferFacade`, `MerchantWebhookFacade`): kiểm PIN (BCrypt chậm ~100 ms), OTP (Redis) hoặc DNS (webhook) **trước** khi mở transaction, để không giữ khóa ví hay kết nối DB trong lúc chờ. Facade không có `@Transactional` (ArchUnit kiểm).
- **Interface ở ranh giới** (`WalletService`, `LedgerService`, `UserQueryService`…): module khác chỉ thấy interface, không thấy repository.
- **`MANDATORY` ở ranh giới**: `LedgerService.post`, `LimitService.check`, `OutboxService.append`, `WebhookEventService.enqueue`, `AdminAuditService.record` chỉ chạy được bên trong transaction của người gọi. Nhờ vậy bút toán, outbox và nhật ký luôn commit hoặc rollback **cùng** với thay đổi số dư.
- **Một chỗ duy nhất ghi tiền**: chỉ `DoubleEntryBooker` và `ReversalService` gọi `LedgerService.post` và `WalletService.debit/credit`; chỉ `WalletServiceImpl` gọi `Wallet.debit/credit`. `debit/credit` từ chối ví chưa được khóa qua `lockInOrder`.
- **`MANDATORY` ở cả lớp**: `WalletServiceImpl` (trừ `getWalletView` chỉ đọc), `IdempotencyServiceImpl`, `LedgerServiceImpl`, `DoubleEntryBooker`, `TransactionEvents`, `OutboxServiceImpl`, `WebhookEventServiceImpl` đặt `@Transactional(propagation = MANDATORY)` trên lớp, nên mọi phương thức public của chúng đều bắt buộc có transaction của người gọi.
- **Máy trạng thái trong entity**: `ScheduledTransfer` (`pause`, `cancel`, `resume`, `recordSuccess`, `recordFailure`, `markMissed`, `skipRun`) và `Transaction.markReversed()`. Các trường trạng thái không có setter.

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. **Ranh giới được kiểm bằng test, không chỉ bằng quy ước:** `ArchitectureTest` (ArchUnit) fail nếu module gọi repository của module khác, nếu có vòng phụ thuộc, hay nếu lớp khác `DoubleEntryBooker`/`ReversalService` ghi sổ cái.
2. **Vì sao tách Facade và Service:** PIN và OTP được kiểm ngoài transaction, nên transaction tiền ngắn nhất có thể (giữ khóa ví ít thời gian).
3. **Vì sao dùng `MANDATORY`:** nếu ai đó gọi `OutboxService.append` ngoài transaction, Spring ném lỗi ngay, thay vì âm thầm ghi một sự kiện cho giao dịch có thể bị rollback.
4. **`ledger` là module "lá":** không phụ thuộc ai, mọi module khác phụ thuộc vào nó qua `LedgerService`. Sổ cái là trung tâm, không bị kéo theo thay đổi của nghiệp vụ.
5. **Read model là ngoại lệ có chủ đích:** truy vấn lịch sử và thống kê đọc thẳng bảng của nhiều module bằng một câu SQL, để tránh N+1; phía ghi không bao giờ làm vậy.

## 5. Nguồn đã dùng

- Toàn bộ `src/main/java/com/mockwallet/**` (tên lớp, chữ ký phương thức public, field được inject qua constructor, `@Transactional`, `propagation = MANDATORY`).
- Lệnh `import` giữa các module (bảng 3.1 được đo bằng `grep`, không suy đoán).
- `src/test/java/com/mockwallet/architecture/ArchitectureTest.java` (các quy tắc ranh giới, ngoại lệ cho enum).
