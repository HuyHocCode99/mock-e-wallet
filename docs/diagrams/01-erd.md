# 01. Sơ đồ thực thể – quan hệ (ERD)

## 1. Mục đích và cách đọc

ERD trả lời câu hỏi: **dữ liệu được lưu ở đâu, bảng nào liên kết với bảng nào, và cơ sở dữ liệu tự bảo vệ bất biến nào**. Hệ thống có **13 bảng**: 10 bảng của V1 (đúng như `wallet_context_document.md`) và 3 bảng thêm sau (`processed_events` ở V2, `admin_audit_log` ở V5, `refresh_tokens` ở V6).

Gồm 5 sơ đồ, theo hai mức đọc:

- **Mức khái niệm (kiểu Chen, dễ đọc, dùng khi trình bày):**
  - **1.1 Lõi tiền tệ:** `users`, `wallets`, `transactions`, `ledger_entries`, `idempotency_keys`, `scheduled_transfers`.
  - **1.2 Mở rộng:** luật phí/hạn mức, outbox và thông báo, webhook, phiên đăng nhập, nhật ký admin.
- **Mức vật lý (đủ kiểu dữ liệu và ràng buộc, dùng khi bị hỏi sâu):** 1.3, 1.4, 1.5.

**Quy ước ký hiệu ở mức khái niệm (1.1, 1.2)**

| Ký hiệu | Nghĩa |
|---|---|
| Hộp chữ nhật | Thực thể (một bảng). Dòng đầu là tên bảng, bên dưới là các thuộc tính (cột) |
| Thuộc tính gạch chân | Khóa chính |
| `(FK)` sau thuộc tính | Khóa ngoại |
| `(V2)`, `(V5)`, `(V6)` cạnh tên bảng | Bảng thêm ở migration đó; không ghi gì là có từ V1 |
| Hình thoi có chữ | Mối quan hệ, đọc theo chiều trái → phải, ví dụ "`users` **sở hữu** `wallets`" |
| Vạch đôi `‖` ở đầu đường | Đúng một (1) |
| Vạch + vòng tròn `+o` | Không hoặc một (0..1) |
| Chân chim + vòng tròn | Không hoặc nhiều (0..N) |
| Chân chim + vạch | Một hoặc nhiều (1..N) |
| Ký hiệu nằm sát thực thể | Số **tối đa**; ký hiệu xa hơn là số **tối thiểu** |
| Đường và hình thoi nét chấm, có chữ "(không FK)" | Quan hệ có thật trong nghiệp vụ nhưng **không có khóa ngoại** trong cơ sở dữ liệu (xem 3.3) |
| Đường nối | Chỉ gồm đoạn thẳng và góc vuông |

`created_at`/`updated_at` không ghi ở mức khái niệm.

**Quy ước ký hiệu ở mức vật lý (1.3–1.5)**

| Ký hiệu | Nghĩa |
|---|---|
| `<<PK>>`, `<<FK>>`, `<<UK>>` | Khóa chính, khóa ngoại, cột nằm trong ràng buộc UNIQUE |
| `*` trước tên cột | Cột `NOT NULL` |
| Phần dưới đường chấm `..` trong bảng | Ràng buộc UNIQUE nhiều cột hoặc FK kép |
| `{A, B, C}` sau kiểu | Các giá trị CHECK cho phép |
| `\|\|--o{` (chân chim) | Một – không hoặc nhiều; nhãn là tên ràng buộc FK thật |
| Kiểu `NUMERIC(19,4)` | Mọi cột tiền. Riêng `fee_rules.percent_rate` là `NUMERIC(7,6)` |
| Kiểu `TIMESTAMPTZ` | Mốc thời gian có múi giờ |

10 bảng của V1 có `created_at` và `updated_at` kiểu `TIMESTAMPTZ`; `updated_at` do trigger `fn_set_updated_at` cập nhật ở 9 bảng (không có ở `ledger_entries`, vì bảng này không bao giờ bị UPDATE). Ba bảng thêm sau chỉ có một mốc thời gian: `processed_events.processed_at`, `admin_audit_log.created_at`, `refresh_tokens.created_at`.

## 2. Sơ đồ

Mức khái niệm vẽ bằng Graphviz DOT (`src/*.dot`, sinh tự động từ migration bằng `src/gen_erd.py`); mức vật lý vẽ bằng PlantUML (`src/*.puml`). Lý do dùng DOT cho mức khái niệm: PlantUML không vẽ được hình thoi có chữ, và chế độ nhúng DOT (`@startdot`) bị tắt trong cấu hình bảo mật mặc định của PlantUML 1.2026.9. Cả hai đều render bằng Graphviz nên đường nối giống nhau.

### 1.1 Lõi tiền tệ (mức khái niệm)

![ERD lõi tiền tệ](img/01-erd-core.svg)

Mã nguồn: [`src/01-erd-core.dot`](src/01-erd-core.dot), sinh bởi [`src/gen_erd.py`](src/gen_erd.py).

Cách đọc một quan hệ, ví dụ hình thoi "sở hữu": phía `users` là `+o` (0..1), phía `wallets` là chân chim + vòng tròn (0..N). Nghĩa là một người dùng sở hữu không hoặc nhiều ví (thực tế mỗi loại tiền một ví), và một ví thuộc **không hoặc một** người dùng: ví SYSTEM không thuộc ai.

### 1.2 Mở rộng (mức khái niệm)

![ERD mở rộng](img/01-erd-extensions.svg)

Mã nguồn: [`src/01-erd-extensions.dot`](src/01-erd-extensions.dot). `transactions` ở đây chỉ vẽ khóa để nối, cột đầy đủ xem 1.1.

### 1.3 Lược đồ vật lý: lõi tiền tệ

![Lược đồ vật lý lõi tiền tệ](img/01-erd-detail-core.svg)

Mã nguồn: [`src/01-erd-detail-core.puml`](src/01-erd-detail-core.puml)

### 1.4 Lược đồ vật lý: luật phí, hạn mức và lịch

![Lược đồ vật lý luật phí, hạn mức và lịch](img/01-erd-detail-rules.svg)

Mã nguồn: [`src/01-erd-detail-rules.puml`](src/01-erd-detail-rules.puml)

### 1.5 Lược đồ vật lý: bất đồng bộ, phiên đăng nhập, kiểm toán

![Lược đồ vật lý bất đồng bộ, phiên đăng nhập, kiểm toán](img/01-erd-detail-async.svg)

Mã nguồn: [`src/01-erd-detail-async.puml`](src/01-erd-detail-async.puml)

## 3. Giải thích

### 3.1 Các bảng và vai trò

| Bảng | Vai trò | Điểm đáng chú ý |
|---|---|---|
| `users` | Tài khoản, vai trò, trạng thái | Mật khẩu và PIN chỉ lưu bản băm BCrypt |
| `wallets` | Ví và **số dư hiện tại** | Ví USER thuộc một user; ví SYSTEM (`SYSTEM_CASH`, `SYSTEM_FEE`) không thuộc ai, được tạo sẵn trong V1. `version` cho optimistic lock dự phòng; ghi số dư thật dùng khóa bi quan |
| `transactions` | Một nghiệp vụ tiền: nạp, rút, chuyển, hoàn | Quy ước: nguồn là ví bị DEBIT, đích là ví được CREDIT |
| `ledger_entries` | **Sổ cái kép**: mỗi dòng là một vế Nợ hoặc Có | Mỗi giao dịch có 2 dòng, hoặc 3 khi có phí (DEBIT amount + fee, CREDIT amount, CREDIT `SYSTEM_FEE` fee). Chỉ thêm, không sửa, không xóa |
| `idempotency_keys` | Chống trùng request ghi | Khóa duy nhất theo (user, key); lưu kết quả để trả lại khi client gửi lại |
| `fee_rules`, `limit_rules` | Luật phí và hạn mức do admin quản lý | `limit_rules.user_id` null là luật mặc định; luật riêng của user thay luật mặc định cùng loại |
| `scheduled_transfers` | Lệnh chuyển tiền hẹn giờ một lần hoặc định kỳ | Mỗi lần chạy tạo một `transactions` có `scheduled_transfer_id` |
| `outbox_events` | Sự kiện cần gửi ra ngoài, ghi **cùng transaction** với tiền | Một dòng RABBITMQ cho thông báo, thêm một dòng WEBHOOK cho mỗi endpoint của merchant liên quan |
| `processed_events` | Consumer đánh dấu sự kiện đã xử lý | Chống xử lý trùng khi RabbitMQ giao lại (at-least-once) |
| `webhook_endpoints` | URL nhận webhook của merchant | Secret mã hóa AES-256-GCM, có secret cũ khi đang xoay |
| `refresh_tokens` | Phiên đăng nhập dài hạn | Chỉ lưu SHA-256; dùng một lần rồi xoay vòng trong cùng `family_id` |
| `admin_audit_log` | Nhật ký thao tác ghi của admin | Chỉ thêm, không sửa, không xóa (trigger) |

### 3.2 Ràng buộc không vẽ được bằng đường nối

| Ràng buộc | Ở đâu | Ý nghĩa |
|---|---|---|
| `ck_wallets_balance`: `balance >= 0 OR wallet_type = 'SYSTEM'` | `wallets` | Ví người dùng không bao giờ âm; ví hệ thống được âm (SYSTEM_CASH âm bằng tổng tiền đã nạp ròng) |
| `ck_wallets_owner` | `wallets` | USER phải có `user_id` và không có `system_code`; SYSTEM thì ngược lại |
| `ck_tx_wallets` | `transactions` | CASH_IN phải có ví đích, CASH_OUT phải có ví nguồn, TRANSFER phải có cả hai và khác nhau |
| `ck_tx_reversal`: `(type = 'REVERSAL') = (reversal_of_id IS NOT NULL)` | `transactions` | Chỉ giao dịch hoàn mới trỏ về giao dịch gốc |
| `uq_tx_reversal_of` (UNIQUE một phần, V5) | `transactions` | Một giao dịch chỉ hoàn được **một lần**. Đây là lớp chặn cuối nếu hai admin bấm hoàn cùng lúc |
| `uq_tx_sched_run` (UNIQUE một phần) | `transactions` | Mỗi lệnh hẹn giờ chỉ tạo **một** giao dịch cho mỗi mốc chạy, kể cả khi hai instance cùng chạy |
| `ck_tx_sched_pair` | `transactions` | `scheduled_transfer_id` và `scheduled_run_at` cùng có hoặc cùng không |
| `trg_ledger_no_update_delete`, `trg_ledger_no_truncate` | `ledger_entries` | Sổ cái **append-only**: sửa sai bằng bút toán đảo, không sửa dòng cũ |
| `trg_ledger_balanced` (CONSTRAINT TRIGGER, `DEFERRABLE INITIALLY DEFERRED`) | `ledger_entries` | Lúc COMMIT, mỗi giao dịch phải có tổng DEBIT = tổng CREDIT; lệch thì cả transaction bị từ chối |
| `fk_ledger_wallet` là FK kép `(wallet_id, currency)` → `wallets (id, currency)` | `ledger_entries` | Dòng sổ cái không thể ghi sai đơn vị tiền so với ví |
| `uq_idem_user_key` | `idempotency_keys` | Cùng user, cùng key chỉ có một dòng; INSERT dùng `ON CONFLICT DO NOTHING` để biết là trùng |
| `uq_limit_default`, `uq_limit_user` (UNIQUE một phần, chỉ dòng `is_active`) | `limit_rules` | Mỗi (loại giao dịch, loại hạn mức, tiền tệ) chỉ có một luật đang bật, cho mặc định và cho từng user |
| `ck_outbox_webhook` | `outbox_events` | Có `webhook_endpoint_id` khi và chỉ khi `destination = 'WEBHOOK'` |
| `trg_audit_no_update_delete`, `trg_audit_no_truncate` (V5) | `admin_audit_log` | Nhật ký admin append-only |
| `ck_refresh_revoked_pair`, `ck_refresh_reason` (V6) | `refresh_tokens` | Thu hồi phải có lý do, lý do thuộc 5 giá trị |

### 3.3 Quan hệ logic không có khóa ngoại

Ở mức khái niệm (1.2), hai quan hệ đầu được vẽ nét chấm với chữ "(không FK)"; ở mức vật lý chúng không được vẽ.

| Cột | Trỏ tới | Vì sao không có FK |
|---|---|---|
| `outbox_events.aggregate_id` | `transactions.id` | Outbox là hạ tầng dùng chung, không phụ thuộc bảng nghiệp vụ nào |
| `processed_events.event_id` | `outbox_events.id` | Dòng outbox `PUBLISHED` bị dọn sau 7 ngày; marker của consumer phải sống độc lập |
| `admin_audit_log.target_id` | `users`, `wallets`, `transactions`, `scheduled_transfers`, `fee_rules`, `limit_rules`, `outbox_events` tùy `target_type` | Một cột trỏ tới nhiều bảng nên không thể có FK |
| `refresh_tokens.replaced_by` | `refresh_tokens.id` | Token kế tiếp được ghi cùng lúc trong xoay vòng; chỉ dùng để truy vết |
| `wallets.user_id` = null | (không ai) | Ví SYSTEM không có chủ, được `ck_wallets_owner` bảo đảm |

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. **Số dư có hai nguồn và luôn khớp:** `wallets.balance` là số dư nhanh để đọc; `ledger_entries` là bằng chứng. Bất biến: `balance = SUM(CREDIT) − SUM(DEBIT)` của chính ví đó, và tổng số dư mọi ví bằng 0. Đối soát kiểm tra cả hai mỗi đêm.
2. **Cơ sở dữ liệu là lớp bảo vệ cuối:** dù code có lỗi, PostgreSQL vẫn chặn ví người dùng âm (CHECK), bút toán lệch (trigger lúc COMMIT), sửa sổ cái (trigger), hoàn tiền hai lần và chạy trùng lệnh hẹn giờ (UNIQUE một phần).
3. **Tiền là `NUMERIC(19,4)`, không phải số thực:** cộng trừ chính xác tới 1/10.000 đơn vị.
4. **Thiết kế đã tiến hóa có kiểm soát:** V1 giữ nguyên, mỗi thay đổi là một migration mới (V2–V6). ERD ghi rõ bảng và cột nào thêm ở đâu.
5. **Vì sao `ledger_entries` có FK kép `(wallet_id, currency)`:** để cơ sở dữ liệu chặn luôn lỗi ghi bút toán VND vào một ví khác loại tiền, không chỉ dựa vào code.

## 5. Nguồn đã dùng

- `src/main/resources/db/migration/V1__init_schema.sql` đến `V6__refresh_tokens.sql` (toàn bộ bảng, cột, FK, CHECK, UNIQUE, trigger).
- `docs/wallet_context_document.md` mục 4: đã so từng dòng với V1, khớp.
- Mẫu trình bày do người dùng cung cấp (ERD kiểu Chen có hình thoi quan hệ).
- `transaction/service/DoubleEntryBooker.java` (số dòng bút toán khi có phí), `infrastructure/idempotency/IdempotencyKeyRepository.java` (`ON CONFLICT`), `notification/ProcessedEventStore.java` (giá trị `consumer`).
