# Kiểm toán @Transactional và locking (Task 20)

Phạm vi: toàn bộ `src/main/java` ở commit `4508446`. Phần kiểm toán (mục 1–5) chỉ đọc code. **F1–F7 đã được duyệt và sửa sau đó**, kèm test; xem mục 6.

Cách làm:
- Liệt kê mọi `@Transactional`, `TransactionTemplate`, `@Modifying`, `FOR UPDATE`.
- Quét tự động các lời gọi nội bộ (self-invocation) tới method có transaction.
- Dò mọi chỗ đổi `balance` và mọi chỗ import repository của module khác.
- Bật log SQL của Hibernate để xem câu `UPDATE` thật (bằng chứng cho F1).

Mức độ:
- **Cao**: có thể làm hỏng một cơ chế bảo vệ hoặc mất dữ liệu.
- **Trung bình**: vượt giới hạn thiết kế, cần kẻ tấn công hoặc tải song song.
- **Thấp**: hiếm xảy ra, hoặc hậu quả nhỏ.
- **Thông tin**: không phải lỗi, ghi lại để không ai làm hỏng.

## 1. Tóm tắt

| # | Mức | Phát hiện | Chỗ |
|---|---|---|---|
| F1 | **Cao** | `users` bị ghi đè cả dòng (lost update): khóa tài khoản, đổi role, đổi PIN chạy đồng thời thì xóa thay đổi của nhau | `AdminUserService.setStatus/setRole`, `PinService.setPin` |
| F2 | Trung bình | Bộ đếm chống dò PIN, OTP, mật khẩu có dạng check-then-act: N request song song cho N lần thử thay vì 5 | `PinAttemptGuard`, `OtpService.verifyAndConsume`, `LoginAttemptGuard` |
| F3 | Trung bình | `setPin` đọc "đã có PIN chưa" ngoài transaction, rồi ghi không điều kiện sau BCrypt (~50 ms) | `PinService.setPin` |
| F4 | Thấp | Hạn ngạch đếm rồi mới chèn, không khóa: có thể vượt 10 lịch / 5 webhook | `ScheduledTransferService.create`, `MerchantWebhookService.create` |
| F5 | Thấp | `lockInOrder` không nạp lại `Wallet` đã có trong persistence context: lỗi `@Version` thành 500, hoặc dữ liệu cũ nếu dòng bị sửa bằng SQL thô | `WalletServiceImpl.lockInOrder`, `GlobalExceptionHandler` |
| F6 | Thấp | `REVERSAL_INSUFFICIENT_FUNDS` trả số dư trong `detail` (trái quy ước) | `ReversalService` |
| F7 | Thấp | Sửa rule phí/hạn mức không khóa dòng: hai admin sửa cùng lúc thì người sau thắng, `before` trong audit có thể cũ | `AdminRuleService.update*` |
| F8 | Thông tin | Trạng thái user (ACTIVE) được kiểm tra không khóa; khóa user giữa chừng không chặn giao dịch đang chạy (vài ms) | `TransferService`, `CashService` |
| F9 | Thông tin | Đổi secret / bật webhook dùng `FOR UPDATE`, chặn `FOR KEY SHARE` của thanh toán trong vài ms | `WebhookEndpointRepository.findOwnedForUpdate` |
| F10 | Thông tin | `idempotencyService.complete()` có `clearAutomatically`: sửa entity sau đó sẽ mất âm thầm | `IdempotencyKeyRepository.markCompleted` |
| F11 | Thông tin | Có 2 đường chuyển tiền: `DoubleEntryBooker` và `ReversalService` (nhân bản dòng ledger) | `ReversalService` |

**Đã kiểm tra, không có vấn đề:**
- Không có I/O ngoài trong transaction.
- Không có self-invocation làm mất transaction.
- Không có checked exception thoát khỏi rollback.
- Thứ tự khóa nhất quán, không có chu trình.
- Không đường nào đổi số dư mà thiếu ledger.
- Không có lazy loading (không có quan hệ JPA nào, `open-in-view: false`).

Chi tiết ở mục 3.

## 2. Bảng các method ghi dữ liệu

Isolation mặc định là READ COMMITTED (PostgreSQL). Tính đúng của tiền dựa vào **khóa dòng**: `SELECT ... FOR UPDATE` luôn trả bản đã commit mới nhất và chặn người ghi khác cho tới khi commit, không dựa vào isolation.

### Tiền

| Method | Ranh giới | Thứ tự khóa / ghi |
|---|---|---|
| `TransferFacade.transfer` | **Không** tx. PIN (BCrypt + Redis), OTP (Redis) chạy trước, có `Assert` cấm transaction | không khóa gì |
| `TransferService.transferMoney` | `@Transactional(rollbackFor = Exception)`, RC | ① key idempotency (unique index) → đọc user, rule phí (không khóa) → ② `lockInOrder{gửi, nhận, SYSTEM_FEE?}` theo UUID → ③ `SUM` hạn mức → ④ `DoubleEntryBooker` (debit/credit + `transactions` + 2-3 dòng ledger) → ⑤ outbox + `webhook_endpoints FOR KEY SHARE` → ⑥ `complete` |
| `TransferService.transferScheduled` | MANDATORY ngầm (tham gia tx của `ScheduledRunExecutor.run`) | ⓪ `scheduled_transfers` FOR UPDATE SKIP LOCKED → ①–⑥ như trên → cập nhật dòng lịch |
| `CashFacade.cashIn/cashOut` | **Không** tx. PIN, OTP (rút lớn) chạy trước | không khóa gì |
| `CashService.cashIn/cashOut` | `@Transactional(rollbackFor)`, RC | ① key → ② `lockInOrder{user, SYSTEM_CASH, SYSTEM_FEE?}` → ③ hạn mức → ④ booker → ⑤ outbox → ⑥ `complete` |
| `ReversalService.reverse` | `@Transactional(rollbackFor)`, RC | đọc role ADMIN → ① key → ② **`transactions` gốc FOR UPDATE** → đọc ledger gốc → ③ `lockInOrder{mọi ví trong ledger gốc}` → debit/credit + ledger + REVERSAL + outbox + audit → ⑥ `complete` |
| `ScheduledTransferRunner.runDueBatch` | **Không** tx; claim trong `TransactionTemplate` ngắn (SKIP LOCKED) | gọi `ScheduledRunExecutor` (bean khác) cho từng lệnh |
| `ScheduledRunExecutor.run` | `@Transactional(rollbackFor)` | như `transferScheduled` |
| `ScheduledRunExecutor.recordFailure/skipRun` | `@Transactional` (không có checked exception) | `scheduled_transfers` FOR UPDATE, có fence `next_run_at = runAt` |
| `DoubleEntryBooker.book`, `LedgerServiceImpl.post`, `LimitService.check`, `TransactionEvents`, `OutboxServiceImpl`, `WebhookEventServiceImpl.enqueue`, `AdminAuditService.record` | `MANDATORY`: chạy ngoài tx thì ném lỗi | tham gia tx của người gọi |

### Admin

| Method | Ranh giới | Khóa | Ghi chú |
|---|---|---|---|
| `AdminUserService.setStatus/setRole` | `@Transactional(rollbackFor)` | **không khóa** `users` | **F1** |
| `AdminWalletService.setStatus` | như trên | ví FOR UPDATE | đúng: chờ giao dịch đang chạy commit |
| `AdminRuleService.create*/update*` | như trên | không khóa rule | F7. Slot hạn mức có unique index làm lớp chặn cuối |
| `AdminOutboxService.requeue/requeueAllFailed` | như trên | `UPDATE … WHERE status = 'FAILED'` có điều kiện | nguyên tử |
| `AdminScheduledTransferService.cancel` | như trên | lịch FOR UPDATE | |

### Người dùng, lịch, webhook

| Method | Ranh giới | Khóa | Ghi chú |
|---|---|---|---|
| `RegistrationService.register` | không tx; BCrypt trước, `TransactionTemplate` cho user + ví | unique `phone`/`email` | existsBy chỉ là đường tắt |
| `PinService.setPin` | không tx; đọc + BCrypt ngoài, `TransactionOperations` cho lần ghi | **không khóa, ghi không điều kiện** | **F1, F3** |
| `LoginService.login` | không tx | – | Redis + BCrypt ngoài DB |
| `OtpService.request/verifyAndConsume` | không chạm DB; chỉ gọi từ facade/controller không tx | Lua nguyên tử khi tiêu thụ | F2 |
| `ScheduledTransferService.create` | `@Transactional(rollbackFor)` | không | **F4** (đếm rồi chèn) |
| `ScheduledTransferService.pause/resume/cancel` | như trên | lịch FOR UPDATE | chờ lần chạy đang diễn ra |
| `MerchantWebhookFacade.create/enable` | **không** tx (DNS) | – | |
| `MerchantWebhookService.create` | `@Transactional(rollbackFor)` | không | **F4** |
| `MerchantWebhookService.rotateSecret/enable/delete` | như trên | endpoint FOR UPDATE | F9; `enable` có fence URL không đổi |
| `AdminBootstrap.run` | khởi động | unique `phone` | |

### Nền (outbox, webhook, dọn dẹp)

| Method | Ranh giới | Ghi chú |
|---|---|---|
| `OutboxRelay.relayBatch` | claim tx ngắn (SKIP LOCKED) → publish **ngoài** tx → ghi kết quả tx ngắn, fence `attempts` | |
| `WebhookDispatcher.dispatchBatch` | claim tx → HTTP **ngoài** tx (`Assert`) → ghi kết quả tx | `recordSuccess/Failure` là UPDATE có đích, không ghi đè cả dòng |
| `TransactionNotificationListener` | với từng người nhận: gửi **ngoài** tx → marker auto-commit; xong hết thì marker sự kiện | ack thủ công |
| `IdempotencyKeyCleaner`, `OutboxCleaner`, `ProcessedEventCleanupJob` | mỗi lô một tx, SKIP LOCKED | |
| `ReconciliationService`, `AdminTransactionQueryService.stats` | `readOnly`, **REPEATABLE READ** (một snapshot cho mọi câu) | không khóa |

## 3. Chi tiết theo từng yêu cầu

### 3.1 I/O ngoài trong transaction: không có
- **BCrypt:**
  - `RegistrationService` băm trước `TransactionTemplate` (đã sửa ở lượt trước).
  - `PinService`: `encode`/`matches` ngoài tx.
  - `LoginService`: không có tx.
  - `LoadTestSeeder`: hash tính sẵn trước `tx.execute`.
- **Redis:** chỉ có `OtpService`, `PinAttemptGuard`, `LoginAttemptGuard`, `FailureCounter`. Tất cả được gọi từ `TransferFacade`, `CashFacade`, `ScheduledTransferFacade`, `PinService`, `LoginService`, `OtpController`, và không cái nào có tx. Các facade có `Assert.state(!isActualTransactionActive())`.
- **HTTP và DNS:** `WebhookDispatcher` (có assert); `MerchantWebhookFacade` kiểm URL ngoài tx.
- **RabbitMQ:** `OutboxRelay` (có assert); listener gửi thông báo ngoài tx.
- **SMS giả lập:** `OtpService.request` không có tx.

### 3.2 Self-invocation: không có lỗi
Script quét mọi lời gọi tới method `@Transactional` từ trong cùng class. Chỉ thấy:
- `TransactionQueryService.history(3 tham số) → history(4 tham số)`: cả hai `readOnly`, method vào đã có tx.
- `ScheduledTransferService.get → list`: cả hai `readOnly`.
- `IdempotencyServiceImpl.execute → claim/complete`: cả class là MANDATORY, nên đều đã nằm trong tx của người gọi.

Chỗ duy nhất *cần* proxy là runner → executor, và chúng đã là 2 bean riêng (Task 19).

### 3.3 Checked exception và rollback: không có lỗi
- Mọi service ghi tiền hoặc ghi admin đều có `rollbackFor = Exception.class`.
- Các method `@Transactional` còn lại (repository, `recordFailure`, `skipRun`, `OutboxDeliveries.claim`) không khai báo checked exception nào.
- Toàn bộ lỗi nghiệp vụ kế thừa `BusinessException` (unchecked).
- `TransactionTemplate` rollback khi gặp `RuntimeException`, và lambda không ném được checked exception.
- Chỉ 2 method khai báo `throws IOException` (`TransactionNotificationListener`, `LoadTestSeeder`), và cả hai không có tx.

### 3.4 Thứ tự khóa: nhất quán, không có chu trình
- **Ví:** mọi khóa ví đều qua `WalletService.lockInOrder`, sắp theo `UUID.toString()` (khớp thứ tự uuid của PostgreSQL), gồm cả `SYSTEM_CASH`/`SYSTEM_FEE`.
  - Ngoại lệ duy nhất: `AdminWalletService.setStatus` khóa **đúng một** ví, nên không thể tạo chu trình.
- **Các loại tài nguyên khác** luôn được khóa **trước** ví và không bao giờ sau ví:

  | Luồng | Thứ tự |
  |---|---|
  | Hoàn tiền | key idempotency → dòng `transactions` gốc → các ví |
  | Lệnh định kỳ | dòng `scheduled_transfers` → key → các ví |
  | Tạm dừng/hủy lịch | key → dòng lịch (không khóa ví) |
  | Khóa webhook | key → dòng endpoint (không khóa ví) |
  | Thanh toán | các ví → `webhook_endpoints FOR KEY SHARE` |

  Xóa/đổi secret endpoint không bao giờ chờ ví, nên thanh toán chỉ *chờ* chứ không deadlock.
- **Key idempotency** luôn được chèn trước mọi khóa dòng. Request trùng key chờ ở unique index trong khi chưa giữ khóa nào.

### 3.5 Wallet nạp vào persistence context trước khi khóa
- **Hiện tại không có đường production nào làm vậy.** Luồng ghi chỉ lấy *id* ví (`findIdByUserIdAndCurrency`). `getWalletView`/`findWalletView` chỉ được gọi từ `WalletController` và `AdminUserService.get` (tx `readOnly` riêng).
- **Lỗ hổng tiềm ẩn (F5).** Nếu sau này có code nạp `Wallet` thường trong tx ghi, query khóa vẫn khóa dòng nhưng Hibernate giữ **bản trong bộ nhớ**. `requireLocked` chỉ kiểm tra *lock mode*, không kiểm tra dữ liệu mới hay cũ. Khi sửa, test cho thấy có 2 trường hợp (bản đầu của tài liệu này mô tả chưa đúng trường hợp thứ nhất):
  - **Dòng đổi qua JPA (`version` tăng):** Hibernate kiểm tra `@Version` khi nâng khóa và ném `ObjectOptimisticLockingFailureException`. Tiền không hỏng, nhưng lỗi chưa được map nên client nhận **500**.
  - **Dòng đổi bằng SQL thô không tăng `version`:** bản cũ được trả về âm thầm. Đây là trường hợp `TransactionQueryApiTest` gặp (báo thiếu tiền giả). Production không có câu SQL nào như vậy.

### 3.6 Đổi số dư không ghi ledger: không có
- `Wallet.balance` không có setter.
- `Wallet.credit/debit` chỉ được gọi từ `WalletServiceImpl.debit/credit`. Hai hàm này kiểm tra ví đã khóa và chỉ được gọi từ `DoubleEntryBooker.book` và `ReversalService.reverse`. Cả hai đều gọi `LedgerService.post` trong cùng transaction.
- Trigger `trg_ledger_balanced` (DEFERRABLE) từ chối commit nếu ledger của một giao dịch không cân.
- Không có câu SQL thô nào `UPDATE wallets SET balance` trong `src/main`. `LoadTestSeeder` nạp tiền qua `CashService`.
- Đối soát (a), (e) bắt được nếu ai đó sửa thẳng trong DB.

### 3.7 Lazy loading và open-in-view: không có rủi ro
- `spring.jpa.open-in-view: false`.
- Không entity nào có `@ManyToOne`, `@OneToMany`, `@OneToOne`, `@ElementCollection`; tham chiếu chéo đều bằng UUID.
- Không dùng `getReferenceById`.
- Controller nhận DTO hoặc record, không nhận entity.

### 3.8 Check-then-act: đọc rồi ghi mà không khóa

| Chỗ | Có lớp chặn? | Kết luận |
|---|---|---|
| Idempotency `claim` | `INSERT … ON CONFLICT` nguyên tử | đúng |
| Hạn mức ngày/tháng | `SUM` **sau** khi khóa ví người khởi tạo | đúng (có test 30 luồng) |
| Số dư đủ? | trên dòng ví đã khóa | đúng |
| Hoàn tiền 1 lần | khóa dòng gốc + `uq_tx_reversal_of` (V5) | đúng |
| Lần chạy lịch | SKIP LOCKED + key suy ra + `uq_tx_sched_run` | đúng |
| Đăng ký trùng SĐT/email | unique constraint | đúng |
| Slot hạn mức | `uq_limit_default/uq_limit_user` | đúng (trả 409 chung) |
| OTP tiêu thụ | Lua so sánh rồi đổi nguyên tử | đúng |
| **Bộ đếm sai PIN/OTP/mật khẩu** | không | **F2** |
| **`setPin`** (đã có PIN chưa, PIN hiện tại đúng không) | không | **F3** |
| **`users`: khóa/role/PIN** | không (ghi cả dòng) | **F1** |
| **Hạn ngạch 10 lịch / 5 webhook** | không | **F4** |
| Rule phí/hạn mức khi sửa | không | F7 |
| User ACTIVE trước khi chuyển | không khóa `users` | F8 (chấp nhận) |

## 4. Phát hiện và đề xuất sửa (chờ duyệt)

### F1 (Cao): lost update trên `users`
`User` không có `@Version` và không có `@DynamicUpdate`, nên Hibernate ghi lại **mọi cột**. Log SQL thật khi admin chỉ khóa user:
```
update users set email=?,full_name=?,password_hash=?,phone=?,pin_hash=?,role=?,status=?,updated_at=? where id=?
```
Ba luồng nạp `User` không khóa rồi ghi cả dòng: `setStatus`, `setRole`, `setPin`. Hai luồng chạy chồng nhau thì luồng commit sau ghi đè bằng giá trị cũ:
- **Admin khóa tài khoản, user đổi PIN cùng lúc:** PIN commit sau thì `status` quay về ACTIVE. Tài khoản bị khóa vì gian lận hoạt động lại, trong khi audit vẫn ghi "đã khóa".
- **User đổi PIN vì lộ, admin khóa/đổi role cùng lúc:** admin commit sau thì `pin_hash` quay về PIN cũ, và **PIN đã lộ vẫn dùng được**.
- **Khóa và đổi role cùng lúc:** một trong hai bị mất.

Xác suất thấp (cửa sổ vài ms), nhưng hậu quả là mất một cơ chế bảo vệ mà không ai biết.

**Đề xuất (không cần migration):**
1. `UserRepository.findByIdForUpdate` (PESSIMISTIC_WRITE), dùng trong `setStatus`, `setRole` và phần ghi của `setPin`. Như vậy các luồng ghi `users` tuần tự với nhau.
2. Thêm `@DynamicUpdate` cho `User` để mỗi luồng chỉ ghi cột mình đổi (phòng thủ thêm).

Phương án khác: thêm `@Version` cho `User` (cần migration V6), rồi map `OptimisticLockingFailureException` sang 409. Phương án này nhất quán với `Wallet`, nhưng bắt client thử lại.

**Test:** 2 luồng có latch (khóa và đổi PIN chồng nhau) thì cả hai thay đổi đều còn.

### F2 (Trung bình): bộ đếm chống dò không chặn được request song song
`PinAttemptGuard`: `lockedFor` (GET) → BCrypt ~50 ms → `recordFailure` (INCR). 100 request song song đều đọc "0 lần sai" rồi cùng kiểm PIN, nên được **100 lần đoán** thay vì 5. OTP (`throwIfLocked` → so sánh → `recordFailure`) và đăng nhập có cùng dạng.

**Đề xuất:** đếm *lần thử* trước khi kiểm. Một script Lua `INCR` + `PEXPIRE` trả về số đếm; vượt ngưỡng thì từ chối **trước** BCrypt; đúng thì reset. Số request được kiểm song song không bao giờ vượt ngưỡng.
- Đánh đổi: PIN đúng nằm giữa một loạt request sai vẫn phải chờ lượt.
- Áp cho PIN và OTP. Đăng nhập là fail-open nên chỉ cần sửa nếu bạn muốn.

**Test:** 50 request song song với PIN sai thì tối đa 5 lần chạy BCrypt (đếm qua spy) và phần còn lại nhận 429.

### F3 (Trung bình): `setPin` ghi không điều kiện
`setPin` đọc `pin_hash` (ngoài tx), kiểm PIN hiện tại, BCrypt khoảng 50 ms, rồi `findById(...).setPinHash(new)`. Trong 50 ms đó, nếu một phiên khác vừa đặt hoặc đổi PIN, request này vẫn ghi đè:
- Lần ghi không cần biết PIN mới.
- Với user chưa có PIN, hai lần "đặt PIN lần đầu" chạy song song thì lần sau thắng.

**Đề xuất:** compare-and-set:
```sql
UPDATE users SET pin_hash = :new WHERE id = :id AND pin_hash IS NOT DISTINCT FROM :seen
```
0 dòng thì trả 409 (`DATA_CONFLICT`, "PIN vừa được đổi ở nơi khác"). Bản sửa này giải luôn phần F1 của `setPin`.

### F4 (Thấp): hạn ngạch vượt khi tạo song song
`countBy… >= max` rồi mới chèn, nên N request song song có thể tạo vượt 10 lịch hoặc 5 webhook. Không mất tiền, chỉ vượt hạn ngạch.

**Đề xuất:** `SELECT pg_advisory_xact_lock(hashtextextended('sched:' || :userId, 0))` (và tương tự cho `webhook:`) trước khi đếm. Khóa tự nhả khi transaction kết thúc, nằm gọn trong module, không đụng bảng của module khác.

### F5 (Thấp): stale Wallet và lỗi 500
**Đề xuất:**
1. Trong `lockInOrder`: nếu ví đã nằm trong persistence context thì gọi `entityManager.refresh(w, PESSIMISTIC_WRITE)` để nạp lại dòng mới nhất (vẫn giữ khóa).
2. Map `OptimisticLockingFailureException` sang 409 `RESOURCE_BUSY`, thay cho 500.

**Test:** nạp ví không khóa, sửa số dư bằng SQL ở connection khác, rồi `lockInOrder`. Phải thấy số dư mới.

### F6 (Thấp): số dư lộ trong `detail`
`REVERSAL_INSUFFICIENT_FUNDS` dùng message `"Wallet %s holds %s but the reversal needs %s"` làm `detail`.

**Đề xuất:** `detail` chỉ nêu id ví. Đưa số liệu vào log WARN như cách `InsufficientFundsException` đang làm.

### F7 (Thấp): sửa rule đồng thời
**Đề xuất:** `findByIdForUpdate` trong `updateFeeRule`/`updateLimitRule`. Chỉ admin dùng, nên rẻ.

### F8–F11 (Thông tin): giữ nguyên, ghi lại lý do
- **F8:** khóa user không chặn giao dịch đang bay. Muốn dừng tiền ngay thì **đóng băng ví** (kiểm tra trên dòng đã khóa). Khóa user chặn đăng nhập và mọi request sau.
- **F9:** có thể đổi sang `FOR NO KEY UPDATE` để thanh toán không phải chờ khi merchant đổi secret. Lợi ích nhỏ.
- **F10:** quy ước "không sửa entity sau `complete()`" đã ghi trong `ScheduledRunExecutor` và CLAUDE.md. Chỉ nên bỏ `clearAutomatically` nếu có test chứng minh không ai cần đọc lại `IdempotencyKey`.
- **F11:** `ReversalService` là đường chuyển tiền thứ hai (nhân bản N dòng). ArchUnit nên cho phép **đúng 2** lớp gọi `WalletService.debit/credit`.

## 5. Đề xuất ArchUnit (chờ đồng ý thêm dependency)

`com.tngtech.archunit:archunit-junit5`, scope `test`, bản 1.x ổn định. Đây là thư viện chính thức, chỉ chạy trong test, không vào jar. Các rule:

| Rule | Hiện trạng |
|---|---|
| Lớp ngoài module X không truy cập `com.mockwallet.X.repository..` | 1 vi phạm: `loadtest.LoadTestSeeder` dùng `auth.repository.UserRepository` (profile loadtest). Đề xuất: miễn trừ package `loadtest`, hoặc seed qua `RegistrationService` |
| Chỉ `ledger..` dùng `LedgerEntryRepository`; module khác ghi ledger qua `LedgerService` | đạt |
| `..controller..` không phụ thuộc `..repository..` | đạt |
| Chỉ `DoubleEntryBooker`, `ReversalService` gọi `WalletService.debit/credit`; chỉ `WalletServiceImpl` gọi `Wallet.debit/credit` | đạt |
| Không ai import `..entity..` của module khác, trừ enum giá trị | `transaction` dùng `ledger.entity.EntryDirection`, `wallet.entity.WalletStatus` (enum). Đề xuất: cho phép enum |
| Facade (`*Facade`) không có `@Transactional` | đạt |

## 6. Kết quả sửa (sau khi được duyệt)

| # | Đã sửa thế nào | Test chứng minh |
|---|---|---|
| F1 | `User` có `@DynamicUpdate`. `AdminUserService.setStatus/setRole` khóa dòng bằng `UserRepository.findByIdForUpdate` | `UserWriteConcurrencyTest`: admin khóa phải **chờ** người đang giữ dòng, và cả hai thay đổi đều còn. Khi gỡ bản sửa thì 2/3 test đỏ (PIN bị ghi đè mất) |
| F2 | `FailureCounter.attempt` (Lua `INCR` + TTL) đếm **trước** khi kiểm. `PinAttemptGuard.beginAttempt` thay cho `checkAllowed`/`recordFailure`; `OtpService` đếm trước khi so mã | `RateLimitIntegrationTest`: 20 PIN sai song song thì đúng 5 lần BCrypt (`INVALID_PIN`) và 15 lần `TOO_MANY_ATTEMPTS`. `OtpAndQrTest`: 20 mã sai song song thì đúng 5 lần so sánh |
| F3 | `UserRepository.updatePinHashIfUnchanged` (`… AND status = 'ACTIVE' AND pin_hash IS NOT DISTINCT FROM :seen`), có `flushAutomatically`/`clearAutomatically` để không ai đọc lại bản `User` cũ trong cùng persistence context. 0 dòng thì trả `ACCOUNT_NOT_ACTIVE` (bị khóa giữa chừng) hoặc 409 `DATA_CONFLICT` | `PinServiceTest` (2 test mới); `UserWriteConcurrencyTest`: đổi PIN xếp hàng sau lệnh khóa của admin thì bị từ chối, tài khoản vẫn LOCKED |
| F4 | `lockQuota(key)` = `pg_advisory_xact_lock(hashtextextended(key, 0))` trước khi đếm, ở `ScheduledTransferService.create` và `MerchantWebhookService.create` | `ScheduledTransferTest`: 15 lệnh tạo song song thì đúng 10 (gỡ khóa thì tạo được 11). `WebhookIntegrationTest`: 10 lệnh song song thì đúng 5 |
| F5 | `lockInOrder`: ví đã được quản lý thì `refresh(PESSIMISTIC_WRITE)` (khóa + nạp lại, 1 câu SQL, lỗi được chuyển như repository); ví chưa nạp thì vẫn 1 câu `FOR UPDATE`. `OptimisticLockingFailureException` → 409 `RESOURCE_BUSY`. Runner coi mọi `ConcurrencyFailureException` là lỗi tạm thời | `WalletLockFreshnessTest` (có/không tăng version), `GlobalExceptionHandlerTest` |
| F6 | `detail` của `REVERSAL_INSUFFICIENT_FUNDS` chỉ nêu id ví; số liệu ghi vào log WARN | `ReversalAndReconciliationTest` |
| F7 | `FeeRuleRepository/LimitRuleRepository.findByIdForUpdate` trong `updateFeeRule/updateLimitRule` | `AdminRuleConcurrencyTest`: lần sửa thứ hai phải chờ, và `before` trong audit là kết quả của lần sửa thứ nhất |
| ArchUnit | `archunit-junit5` 1.5.1 (test): 9 rule ở `ArchitectureTest`, gồm một kiểm tra phản chứng (bỏ miễn trừ `loadtest` thì rule repository phải bắt được `LoadTestSeeder`) | `ArchitectureTest` |

Đăng nhập vẫn dùng bộ đếm cũ (kiểm rồi mới đếm), vì chính sách là fail-open và mật khẩu có entropy cao hơn PIN nhiều. Nếu muốn đồng nhất, chỉ cần đổi `LoginAttemptGuard` sang `FailureCounter.attempt`.

**Test được sửa theo:** `AdminOutboxApiTest.bulkRequeueAndSummary` giả định cả backlog FAILED nằm gọn trong một lần gọi (API xử lý tối đa 1.000 dòng cũ nhất mỗi lần). DB test tích lũy hơn 1.000 dòng FAILED nên test đỏ; giờ test gọi lặp cho tới khi dòng của nó được xử lý. Đây là lỗi của test, không phải của API.
