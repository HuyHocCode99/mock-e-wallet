# Rà soát SOLID, design pattern và Clean Architecture

Rà soát ngày 2026-11-07. Mỗi nhận định dựa trên số đo trong code (lệnh đo ở mục 6), không dựa trên cảm nhận.

**Tóm tắt:**
- Dự án vốn đã đạt phần lớn nguyên tắc.
- Tìm thấy **5 vi phạm thật**, đã sửa, không đổi hành vi API.
- Thêm **3 luật ArchUnit** để các vi phạm này không thể quay lại.
- **Không** chuyển sang Clean Architecture thuần. Lý do ở mục 4.

## 1. Số đo trước khi sửa

| Chỉ số | Kết quả | Nhận xét |
|---|---|---|
| Class lớn nhất | `TransferService` 317 dòng | Không có god class |
| Số collaborator được inject tối đa | 9 (`WebhookDispatcher`) | Chấp nhận được; phần lớn từ 5–8 |
| Field injection (`@Autowired` trên field) | 0 | 100% constructor injection, dễ test |
| Kích thước interface ở ranh giới module | 1–8 method | Nhỏ, mỗi interface một vai trò |
| Vòng phụ thuộc giữa module | **1** (`infrastructure ↔ wallet`) | Vi phạm, đã sửa |
| Controller dùng repository | 0 (ArchUnit cưỡng chế từ Task 20) | Đạt |
| Quy tắc validate tiền bị chép | **4 nơi** | Vi phạm, đã sửa |
| Chỗ đổi trạng thái lệnh hẹn giờ | **9 lời gọi `setStatus` ở 3 service** | Vi phạm, đã sửa |

**Đồ thị phụ thuộc giữa module sau khi sửa** (mũi tên = "import từ"). Không có vòng; `infrastructure` nằm dưới cùng và không biết module nào:

```mermaid
flowchart TD
    transaction --> auth & wallet & ledger & webhook
    auth --> wallet
    webhook --> auth
    transaction & auth & wallet & ledger & webhook & notification --> infrastructure
```

## 2. SOLID: từng nguyên tắc

### S: Single Responsibility (mỗi class một lý do để thay đổi)

**Trước:**
- `TransferService` vừa chuyển tiền, vừa là nơi chứa quy tắc validate đầu vào mà `ScheduledTransferService` gọi sang (dùng hàm `static`).
- `CashService` tự chép lại các quy tắc đó; chính comment trong code ghi "duplicated from TransferService".
- `FeeQuoteController` có bản chép thứ tư.

**Đã sửa:**
- Tạo [`TransactionInputs`](../src/main/java/com/mockwallet/transaction/service/TransactionInputs.java): quy tắc số tiền (> 0, ≤ 4 chữ số thập phân, vừa `NUMERIC(19,4)`), loại tiền, số điện thoại, mô tả và idempotency key, mỗi quy tắc viết **một lần**.
- Hai preset chỉ khác mã lỗi: `TRANSFER` (400 `INVALID_TRANSFER`) và `REQUEST` (400 `VALIDATION_ERROR`), nên API giữ nguyên mã lỗi cũ.
- Hằng số `MONEY_SCALE` và các giới hạn độ dài trước đây khai báo 3 lần, giờ còn 1.
- Test: `TransactionInputsTest`.

**Đạt sẵn:**
- `TransferFacade` (kiểm PIN/OTP, ngoài transaction) tách khỏi `TransferService` (chuyển tiền, trong transaction).
- `DoubleEntryBooker` chỉ ghi sổ.
- `FeeCalculator` là hàm thuần.
- `ReconciliationService` chỉ đối soát.

### O: Open/Closed (mở rộng mà không sửa code cũ)

**Trước:** `GlobalExceptionHandler` có `ex instanceof InsufficientFundsException ? …`. Mỗi exception mới cần che dữ liệu nội bộ lại phải sửa handler.

**Đã sửa:**
- Thêm [`BusinessException.publicDetail()`](../src/main/java/com/mockwallet/infrastructure/exception/BusinessException.java), exception nào mang dữ liệu nội bộ thì tự override (đa hình).
- `InsufficientFundsException` override để không trả số dư cho client. Handler không còn biết bất kỳ exception cụ thể nào.

**Đạt sẵn:**
- `OtpSender` có 2 cài đặt (`DevLogOtpSender` ở profile `dev`, `NoDeliveryOtpSender` mặc định). Thêm nhà cung cấp SMS thật = thêm một class, không sửa `OtpService`.
- Outbox có 2 đích (`RABBITMQ`, `WEBHOOK`) dùng chung cơ chế claim/retry (`OutboxDeliveries`).

**Chấp nhận có chủ đích:** `FeeCalculator` dùng `switch` trên 3 loại phí (FLAT, PERCENT, FLAT_PLUS_PERCENT).
- Tập loại phí bị chốt bởi CHECK constraint trong DB, nên thêm loại mới đằng nào cũng cần migration.
- Tách thành 3 class Strategy chỉ thêm code mà không thêm khả năng mở rộng thực tế.

### L: Liskov Substitution (lớp con thay được lớp cha)

- **Mọi exception nghiệp vụ** là `BusinessException`, và handler xử lý chung một cách. Sau khi sửa, override `publicDetail()` vẫn giữ hợp đồng "trả về chuỗi an toàn cho client".
- **`IdempotentResponse`, `TransferResult`, `CashResult`, `ReversalResult`** đều implement [`IdempotentResult`](../src/main/java/com/mockwallet/infrastructure/idempotency/IdempotentResult.java). Controller dùng chúng thay thế nhau qua `toResponseEntity()`.
- **Các fake trong test** (mobile `FakeAuth implements AuthRepository`, test backend dùng bean thật trên DB test) thay được bản thật mà không đổi hành vi được kiểm.

### I: Interface Segregation (interface nhỏ, đúng vai trò)

Interface ở ranh giới đều nhỏ:

| Interface | Số method |
|---|---|
| `PinVerifier` | 1 |
| `WebhookEventService` | 1 |
| `LedgerService` | 2 |
| `OutboxService` | 2 |
| `IdempotencyService` | 3 |
| `OtpVerifier` | 3 |
| `UserQueryService` | 5 |
| `WalletService` | 8 |

- `UserQueryService` chỉ đọc. Module khác không thấy được các thao tác ghi của `auth`.
- `PinVerifier` tách khỏi `PinService` (đặt/đổi PIN), nên `transaction` chỉ phụ thuộc đúng phần nó cần.

### D: Dependency Inversion (phụ thuộc vào trừu tượng)

**Trước:** tầng dùng chung `infrastructure` import class của module `wallet`, tức phụ thuộc **ngược lên** một module nghiệp vụ, tạo vòng.

**Đã sửa:**
- Chi tiết như mục O ở trên.
- Thêm luật ArchUnit `infrastructureKnowsNoBusinessModule` và `modulesAreFreeOfCycles`.
- Đã thử gài lại đúng vi phạm cũ: cả hai luật đều fail như mong đợi.

**Đạt sẵn:**
- Module gọi nhau qua interface: `transaction` chỉ biết `WalletService`, không biết `WalletServiceImpl` hay `WalletRepository`.
- Tham chiếu chéo module bằng UUID, không dùng `@ManyToOne`.
- 100% constructor injection.

## 3. Đóng gói và máy trạng thái (encapsulation)

**Trước:**
- **Lệnh hẹn giờ:** trạng thái (ACTIVE → PAUSED / CANCELLED / COMPLETED / FAILED) bị đổi bằng `setStatus` ở 9 chỗ trong 3 service.
  - Quy tắc "chỉ hủy được ACTIVE hoặc PAUSED" chép 2 lần (người dùng hủy, admin hủy).
  - "Tính lần chạy kế tiếp, quá `end_at` thì COMPLETED" cũng chép 2 lần.
  - Một service mới hoàn toàn có thể đặt trạng thái sai mà trình biên dịch không phát hiện.
- **Giao dịch:** chuyển `COMPLETED → REVERSED` bằng setter.

**Đã sửa:**
- **[`ScheduledTransfer`](../src/main/java/com/mockwallet/transaction/entity/ScheduledTransfer.java)** tự quản máy trạng thái của nó:
  - Các phương thức: `pause()`, `cancel()`, `resume(next)`, `recordSuccess(…)`, `recordFailure(…)`, `markMissed(…)`, `skipRun(…)`.
  - Các trường trạng thái **không còn setter**, nên mọi thay đổi bắt buộc đi qua các quy tắc, và trình biên dịch chặn đường vòng.
  - Service chỉ tính lần chạy kế tiếp từ cron rồi truyền vào; entity không phụ thuộc service.
- **[`Transaction.markReversed()`](../src/main/java/com/mockwallet/transaction/entity/Transaction.java)** chỉ cho phép đi từ `COMPLETED`; `status` không còn setter.
- **Test:** `EntityStateMachineTest`, 6 test thuần không cần Spring hay DB, phủ mọi chuyển trạng thái hợp lệ và bị cấm.

## 4. Clean Architecture: đạt đến đâu, và vì sao không đi xa hơn

**Phần đạt:**

| Nguyên tắc Clean Architecture | Trong dự án |
|---|---|
| Phụ thuộc chỉ hướng vào trong / xuống dưới | Controller → service → repository/entity trong mỗi module; module → `infrastructure`; không vòng (ArchUnit) |
| Ranh giới rõ, giao tiếp qua interface | Service interface ở ranh giới module, `MANDATORY` transaction |
| Quy tắc nghiệp vụ không phụ thuộc I/O ngoài | Không có HTTP/RabbitMQ/SMTP trong `@Transactional`; I/O đi qua outbox; BCrypt và Redis nằm ở Facade |
| Quy tắc quan trọng được bảo vệ ở nhiều lớp | Entity (máy trạng thái), service, ràng buộc và trigger trong DB, ArchUnit |
| Framework là chi tiết ở rìa | Controller mỏng; validate HTTP ở DTO; ánh xạ lỗi tập trung ở `GlobalExceptionHandler` |

**Phần không theo (có chủ đích):**
- **Entity cũng là domain model.** Class domain chính là JPA entity, có annotation `@Entity`/`@Column`. Clean Architecture thuần sẽ tách domain model thuần Java khỏi entity lưu trữ, kèm mapper hai chiều.
- **Repository không có port riêng.** Service dùng thẳng Spring Data repository. Bản thuần sẽ định nghĩa interface "port" trong domain và một "adapter" JPA cài đặt nó.
- **Service theo kiểu Transaction Script, không có lớp "use case" riêng.** Nghiệp vụ nằm trong service; entity chỉ giữ các quy tắc thuộc về chính nó (máy trạng thái, `Wallet.debit/credit` kiểm khóa).

**Vì sao không chuyển:**
1. **Chi phí lớn, lợi ích nhỏ ở quy mô này.**
   - 12 entity và 12 repository sẽ thành khoảng 60 class (domain model + entity + mapper + port + adapter), mà không thêm khả năng nào người dùng thấy được.
   - Quy tắc 8 của dự án (CLAUDE.md) yêu cầu không tạo abstraction khi chưa cần, trừ ranh giới module.
2. **Lợi ích chính đã có bằng cách khác.**
   - Domain không gọi ra ngoài: I/O đi qua outbox.
   - Đổi được hạ tầng: chỉ có PostgreSQL. Bản thân dự án dựa vào các tính năng riêng của PostgreSQL (`FOR UPDATE SKIP LOCKED`, `ON CONFLICT`, trigger, deferred constraint), nên một port "repository trừu tượng" sẽ là trừu tượng giả.
   - Test được: unit test thuần cho phần thuần (`FeeCalculator`, máy trạng thái, `TransactionInputs`); test tích hợp trên PostgreSQL thật cho phần khóa và giao dịch, vốn không mock được một cách có ý nghĩa.
3. **Rủi ro.** Cấu trúc lại toàn bộ ngay trước bảo vệ đồ án dễ làm hỏng các bất biến đã được kiểm (khóa theo thứ tự, idempotency, ledger).

**Khi nào nên chuyển:**
- Khi tách một module thành service riêng.
- Khi cần chạy cùng domain trên kho dữ liệu khác.
- Khi nghiệp vụ trong entity lớn đến mức cần test độc lập với JPA.

**Cách làm khi đó:** đi dần từng module, bắt đầu từ `ledger` (nhỏ nhất, ít phụ thuộc nhất).

## 5. Design pattern đang dùng

| Pattern | Ở đâu | Giải quyết vấn đề gì |
|---|---|---|
| **Facade** | `TransferFacade`, `CashFacade`, `ScheduledTransferFacade`, `MerchantWebhookFacade` | Gom các bước ngoài transaction (PIN, OTP, DNS) trước khi gọi service có transaction |
| **Strategy** (chọn theo profile) | `OtpSender`: `DevLogOtpSender` / `NoDeliveryOtpSender` | Đổi cách gửi OTP mà không sửa logic OTP |
| **Repository** | Spring Data `*Repository` | Truy cập dữ liệu sau một interface |
| **Specification** | `AdminUserService`, `AdminTransactionQueryService`, `AdminScheduledTransferService` | Ghép điều kiện lọc động bằng tham số bind (không nối chuỗi SQL) |
| **Transactional Outbox** | `OutboxService`, `OutboxRelay`, `WebhookDispatcher` | Gửi sự kiện tin cậy, không dual write |
| **Idempotent Receiver** | `processed_events` + `TransactionNotificationListener` | Chịu được giao nhận at-least-once |
| **Idempotency Key** | `IdempotencyService` + `IdempotentResult` | Gửi lại không trừ tiền hai lần; replay đúng response |
| **State Machine trong entity** | `ScheduledTransfer`, `Transaction.markReversed()` | Chuyển trạng thái chỉ theo quy tắc, ở một chỗ |
| **Double-Entry / Ledger** | `DoubleEntryBooker`, `LedgerService` | Mọi thay đổi số dư có bút toán cân bằng |
| **Unit of Work** | JPA persistence context trong `@Transactional` | Gom thay đổi, ghi một lần lúc commit |
| **Builder** | Lombok `@Builder` trên entity | Tạo đối tượng nhiều trường dễ đọc |
| **Command / DTO** | `TransferCommand`, `CashCommand`, `*Request`/`*Response` | Tách dữ liệu đầu vào HTTP khỏi tham số nghiệp vụ |
| **Snapshot (giá trị bất biến)** | `WalletSnapshot` (record) | Trả trạng thái ví đã khóa mà không lộ entity ra module khác |
| **Guard / Policy** | `WebhookUrlGuard`, `PinAttemptGuard`, `TransactionInputs` | Gom một quy tắc kiểm tra vào một chỗ |
| **Retry + exponential backoff** | Outbox relay, webhook dispatcher | Tự phục hồi khi broker hoặc merchant lỗi tạm thời |
| **Single-flight** (client) | `refreshSession()` ở mobile và admin-web | N request hết hạn chỉ gửi một `/refresh` |

## 6. Bảng thay đổi

| # | Vấn đề | Nguyên tắc | Thay đổi | Kiểm chứng |
|---|---|---|---|---|
| 1 | `infrastructure` import `InsufficientFundsException` của `wallet` (vòng phụ thuộc) | D, O | `BusinessException.publicDetail()` (đa hình); handler không biết exception cụ thể | ArchUnit `infrastructureKnowsNoBusinessModule`, `modulesAreFreeOfCycles` |
| 2 | Quy tắc validate chép 4 nơi | S, DRY | `TransactionInputs` (2 preset, giữ mã lỗi) | `TransactionInputsTest`, test API cũ vẫn pass |
| 3 | Máy trạng thái lệnh hẹn giờ rải ở 3 service; quy tắc chép 2 lần | Đóng gói, S | Phương thức chuyển trạng thái trong entity, bỏ setter | `EntityStateMachineTest`, `ScheduledTransferTest` |
| 4 | `transaction` dùng DTO của `auth` (regex SĐT) và enum entity của `wallet` | D, ranh giới module | `PhoneNumbers.REGEX` dùng chung; `WalletSnapshot.isClosed()` | ArchUnit `dtosAreNotSharedAcrossModules` |
| 5 | 3 controller tự dựng response replay; tên header khai báo 3 lần | DRY | Interface `IdempotentResult` (record kết quả implement), hằng số header một chỗ | Test API (header replay) vẫn pass |

**Thay đổi hành vi duy nhất:**
- Trước đây, idempotency key bắt đầu bằng `sched:` ở `/transfers` bị từ chối **sau** khi đã kiểm PIN, với mã `INVALID_TRANSFER`.
- Giờ nó bị từ chối ngay ở controller với mã `VALIDATION_ERROR`, vẫn là HTTP 400, **trước** khi kiểm PIN, nên không tốn một lượt thử PIN.

**Lệnh đo** (chạy trong `src/main/java/com/mockwallet`):

```bash
for m in auth wallet transaction ledger webhook notification infrastructure; do echo "$m:"; grep -rhoE "^import com\.mockwallet\.[a-z]+\.[A-Za-z.]+" $m | sed 's/import com.mockwallet.//' | grep -v "^$m\.\|^infrastructure\." | sort | uniq -c; done
```

## 7. Mobile và admin-web

- **Mobile (Flutter):**
  - Ba tầng `data` / `domain` / `presentation`.
  - `domain` không import Flutter hay Dio; `data` không phụ thuộc `presentation`; màn hình không gọi API trực tiếp mà qua repository và provider.
  - Phụ thuộc được tiêm bằng Riverpod (override trong test bằng fake).
- **Admin-web (React):**
  - Mọi HTTP đi qua `lib/apiClient.ts`; mọi phép tính tiền qua `lib/money.ts`.
  - `lib` không phụ thuộc `features`.
  - Thành phần giao diện dùng chung nằm ở `components/ui.tsx`.
