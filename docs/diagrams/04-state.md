# 04. Sơ đồ trạng thái

## 1. Mục đích và cách đọc

Sơ đồ trạng thái trả lời: **một đối tượng (một dòng trong bảng) có thể ở những trạng thái nào, chuyển sang trạng thái khác khi nào, và trạng thái nào là cuối**. Mỗi sơ đồ vẽ đúng giá trị của cột `status` (CHECK trong migration, enum trong Java) và **chỉ những chuyển đổi mà code thật sự thực hiện**.

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| Chấm đen đặc | Trạng thái bắt đầu (dòng được tạo) |
| Chấm đen có vòng | Kết thúc: trạng thái cuối, hoặc dòng bị xóa (job dọn dẹp) |
| Hộp bo góc | Trạng thái; dòng dưới tên là mô tả |
| Mũi tên có chữ | Sự kiện kích hoạt (thường là phương thức thật, ví dụ `markReversed()`), điều kiện trong `[ ]` |
| Hộp nét đứt, chữ "(dự phòng, chưa dùng)" / "(chưa có chức năng)" | Giá trị có trong schema và enum nhưng **không có code nào ghi** |
| Khung lớn chứa trạng thái con | Trạng thái gộp (ví dụ "Trong một transaction PostgreSQL", "REVOKED") |
| Đường nối | Chỉ gồm đoạn thẳng và góc vuông |

## 2. Sơ đồ

### 4.1 `transactions.status`

![Trạng thái transactions](img/04-state-transaction.svg)

Mã nguồn: [`src/04-state-transaction.puml`](src/04-state-transaction.puml)

Giao dịch **ghi thẳng `COMPLETED`** cùng transaction với bút toán: hoặc mọi thứ được ghi, hoặc không có gì (rollback). Vì vậy không có giao dịch "đang xử lý" hay "thất bại" nào nằm trong bảng. `PENDING` và `FAILED` được giữ trong schema để mở rộng sau này (ví dụ khi nạp/rút gọi ngân hàng thật, cần trạng thái chờ).

### 4.2 `idempotency_keys.status`

![Trạng thái idempotency_keys](img/04-state-idempotency.svg)

Mã nguồn: [`src/04-state-idempotency.puml`](src/04-state-idempotency.puml)

`IN_PROGRESS` chỉ tồn tại **bên trong** transaction tiền; không bao giờ có dòng `IN_PROGRESS` đã commit. Nếu nghiệp vụ lỗi, dòng khóa rollback cùng tiền, nên client gửi lại đúng khóa đó sẽ được xử lý như mới. Đây là lý do không tách `claim()` sang `REQUIRES_NEW`.

### 4.3 `scheduled_transfers.status`

![Trạng thái scheduled_transfers](img/04-state-schedule.svg)

Mã nguồn: [`src/04-state-schedule.puml`](src/04-state-schedule.puml)

Máy trạng thái nằm trong chính entity `ScheduledTransfer` (`pause`, `cancel`, `resume`, `recordSuccess`, `recordFailure`, `markMissed`, `skipRun`); chuyển đổi không hợp lệ ném `INVALID_STATE_TRANSITION`. `ACTIVE → ACTIVE` là lệnh định kỳ chạy xong một lần và chờ mốc kế tiếp.

### 4.4 `outbox_events.status`

![Trạng thái outbox_events](img/04-state-outbox.svg)

Mã nguồn: [`src/04-state-outbox.puml`](src/04-state-outbox.puml)

`attempts` vừa đếm số lần thử vừa làm **fencing token**: kết quả chỉ được ghi nếu `attempts` chưa đổi kể từ lúc claim. Nhờ vậy một instance chậm không ghi đè kết quả sau khi dòng đã được `recoverStuck` trả về `PENDING` cho instance khác.

### 4.5 `users.status` và `wallets.status`

![Trạng thái users và wallets](img/04-state-user-wallet.svg)

Mã nguồn: [`src/04-state-user-wallet.puml`](src/04-state-user-wallet.puml)

### 4.6 `refresh_tokens`

![Trạng thái refresh_tokens](img/04-state-refresh.svg)

Mã nguồn: [`src/04-state-refresh.puml`](src/04-state-refresh.puml)

Bảng không có cột `status`: trạng thái suy ra từ `revoked_at`, `revoke_reason` và `expires_at`.

## 3. Giải thích

| Vòng đời | Trạng thái cuối | Ai gây chuyển đổi |
|---|---|---|
| `transactions` | `REVERSED`; `COMPLETED` nếu không bao giờ bị hoàn | `DoubleEntryBooker` (tạo), `ReversalService` (hoàn) |
| `idempotency_keys` | Bị xóa sau `expires_at` | `IdempotencyServiceImpl`, `IdempotencyKeyCleaner` |
| `scheduled_transfers` | `COMPLETED`, `CANCELLED`, `FAILED` | Chủ lịch, admin, `ScheduledRunExecutor` |
| `outbox_events` | `PUBLISHED` (rồi bị xóa sau 7 ngày); `FAILED` cho tới khi admin gửi lại | `OutboxRelay`, `WebhookDispatcher`, `OutboxCleaner`, admin |
| `users`, `wallets` | Không có (`CLOSED` chưa dùng) | Admin |
| `refresh_tokens` | Bị xóa 1 ngày sau khi hết hạn | `RefreshTokenService`, `RefreshTokenCleanupJob` |

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. **Không có giao dịch "treo":** nhờ ghi `COMPLETED` trong cùng transaction với bút toán, hệ thống không cần job dọn giao dịch `PENDING` và không bao giờ có tiền "đang bay".
2. **Hoàn tiền một lần được chặn ở hai lớp:** kiểm trạng thái sau khi khóa dòng gốc, và UNIQUE `uq_tx_reversal_of` trong cơ sở dữ liệu.
3. **Outbox không mất sự kiện:** mọi nhánh lỗi đều quay về `PENDING` (có backoff) hoặc dừng ở `FAILED` để người xử lý; không có nhánh nào xóa sự kiện chưa gửi, trừ khi chính endpoint webhook bị xóa.
4. **Phát hiện refresh token bị đánh cắp:** token đã xoay mà bị dùng lại sau 10 giây thì token đang còn hiệu lực cùng family bị thu hồi (`REUSE`), buộc cả kẻ trộm lẫn chủ thật đăng nhập lại.
5. **Trạng thái chưa dùng được vẽ nét đứt, không giấu:** `PENDING`/`FAILED` của giao dịch, `FAILED` của idempotency, `CLOSED` của user và ví.

## 5. Nguồn đã dùng

- CHECK `ck_*_status` trong `V1__init_schema.sql`, `ck_refresh_reason` trong `V6__refresh_tokens.sql`.
- `Transaction.markReversed`, `ScheduledTransfer` (các phương thức máy trạng thái), `IdempotencyKeyRepository` (`insertIfAbsent`, `markCompleted`, `deleteExpiredBatch`), `OutboxEventRepository` (`claimBatch`, `markPublished`, `markFailed`, `recoverStuck`, `requeueFailed`), `WebhookDispatcher` (DROP), `AdminUserService`, `AdminWalletService`, `RefreshTokenService`, `RefreshTokenRepository` (`revokeFamily` chỉ thu hồi dòng `revoked_at IS NULL`).
- Cấu hình: `application.yml` (`app.outbox.*`, `app.webhook.*`, `app.schedule.*`, `app.auth.refresh-token.*`).
