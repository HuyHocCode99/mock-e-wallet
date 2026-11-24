# 01. Sơ đồ thực thể – quan hệ (ERD)

## 1. Mục đích và cách đọc

ERD trả lời câu hỏi: **dữ liệu được lưu ở đâu, bảng nào liên kết với bảng nào, và cơ sở dữ liệu tự bảo vệ bất biến nào**. Hệ thống có **13 bảng**: 10 bảng của V1 (đúng như `wallet_context_document.md`) và 3 bảng thêm sau (`processed_events` ở V2, `admin_audit_log` ở V5, `refresh_tokens` ở V6).

Gồm 4 sơ đồ:
- **1.1 Tổng quan:** 13 bảng, chỉ có khóa chính/khóa ngoại và lực lượng quan hệ.
- **1.2 Lõi tiền tệ**, **1.3 Luật phí, hạn mức và lịch**, **1.4 Bất đồng bộ, phiên đăng nhập và kiểm toán:** từng cụm bảng với cột đầy đủ.

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| `PK`, `FK`, `UK` | Khóa chính, khóa ngoại, cột nằm trong ràng buộc UNIQUE |
| `\|\|--o{` | Một – không hoặc nhiều (1 – 0..N) |
| `\|\|--\|{` | Một – một hoặc nhiều (1 – 1..N) |
| `\|o--o{` | Không hoặc một – không hoặc nhiều: khóa ngoại cho phép NULL |
| `\|o--o\|` | Không hoặc một – không hoặc một |
| Nhãn trên đường nối | Tên ràng buộc FK thật trong migration |
| Kiểu `NUMERIC` | Tiền luôn là `NUMERIC(19,4)`; độ chính xác ghi trong chú thích cột vì Mermaid không cho dấu phẩy trong tên kiểu. Riêng `fee_rules.percent_rate` là `NUMERIC(7,6)` |
| Kiểu `TIMESTAMPTZ` | Mốc thời gian có múi giờ |
| (V4), (V5)… trong chú thích | Cột hoặc bảng được thêm ở migration đó; không ghi gì là có từ V1 |

**Chỉ những quan hệ có khóa ngoại thật mới được vẽ bằng đường nối.** Quan hệ logic không có FK được liệt kê riêng ở mục 3.3, không vẽ, để sơ đồ không gợi ý rằng cơ sở dữ liệu kiểm tra chúng.

10 bảng của V1 có `created_at` và `updated_at` kiểu `TIMESTAMPTZ`; `updated_at` do trigger `fn_set_updated_at` cập nhật ở 9 bảng (không có ở `ledger_entries`, vì bảng này không bao giờ bị UPDATE). Ba bảng thêm sau chỉ có một mốc thời gian: `processed_events.processed_at`, `admin_audit_log.created_at`, `refresh_tokens.created_at`. Hai cột này được lược bớt trong sơ đồ chi tiết để dễ đọc, trừ chỗ có ý nghĩa nghiệp vụ.

## 2. Sơ đồ

### 1.1 Tổng quan 13 bảng

```mermaid
erDiagram
    users ||--o{ wallets : "fk_wallets_user (null với ví SYSTEM)"
    users ||--o{ transactions : "fk_tx_user (initiated_by)"
    users ||--o{ idempotency_keys : "fk_idem_user"
    users ||--o{ scheduled_transfers : "fk_sched_user"
    users |o--o{ limit_rules : "fk_limit_user (null = rule mặc định)"
    users ||--o{ webhook_endpoints : "fk_webhook_user"
    users ||--o{ refresh_tokens : "fk_refresh_user"
    users ||--o{ admin_audit_log : "fk_audit_admin (admin_id)"

    wallets |o--o{ transactions : "fk_tx_src / fk_tx_dst"
    wallets ||--o{ ledger_entries : "fk_ledger_wallet (wallet_id, currency)"
    wallets ||--o{ scheduled_transfers : "fk_sched_src / fk_sched_dst"

    transactions ||--|{ ledger_entries : "fk_ledger_tx (2 hoặc 3 dòng)"
    transactions |o--o{ idempotency_keys : "fk_idem_tx"
    transactions |o--o| transactions : "fk_tx_reversal (reversal_of_id)"
    scheduled_transfers |o--o{ transactions : "fk_tx_sched"

    webhook_endpoints |o--o{ outbox_events : "fk_outbox_webhook"

    fee_rules {
        UUID id PK
    }
    processed_events {
        VARCHAR consumer PK
        UUID event_id PK
    }
```

`fee_rules` và `processed_events` không có khóa ngoại nào nên đứng riêng.

### 1.2 Chi tiết: lõi tiền tệ

```mermaid
erDiagram
    users ||--o{ wallets : "fk_wallets_user"
    users ||--o{ transactions : "fk_tx_user"
    users ||--o{ idempotency_keys : "fk_idem_user"
    wallets |o--o{ transactions : "fk_tx_src / fk_tx_dst"
    wallets ||--o{ ledger_entries : "fk_ledger_wallet"
    transactions ||--|{ ledger_entries : "fk_ledger_tx"
    transactions |o--o{ idempotency_keys : "fk_idem_tx"
    transactions |o--o| transactions : "fk_tx_reversal"

    users {
        UUID id PK
        VARCHAR(20) phone UK "uq_users_phone"
        VARCHAR(255) email UK "uq_users_email, có thể null"
        VARCHAR(150) full_name
        VARCHAR(100) password_hash "BCrypt"
        VARCHAR(100) pin_hash "BCrypt, null khi chưa đặt PIN"
        VARCHAR(20) role "USER, MERCHANT, ADMIN"
        VARCHAR(20) status "ACTIVE, LOCKED, CLOSED"
    }
    wallets {
        UUID id PK "UK cùng currency: uq_wallets_id_ccy"
        UUID user_id FK "null với ví SYSTEM"
        VARCHAR(10) wallet_type "USER, SYSTEM"
        VARCHAR(30) system_code UK "SYSTEM_CASH, SYSTEM_FEE"
        CHAR(3) currency "VND"
        NUMERIC balance "(19,4); CHECK >= 0 nếu USER"
        VARCHAR(20) status "ACTIVE, FROZEN, CLOSED"
        BIGINT version "optimistic lock"
    }
    transactions {
        UUID id PK
        VARCHAR(20) type "CASH_IN, CASH_OUT, TRANSFER, REVERSAL"
        VARCHAR(20) status "PENDING, COMPLETED, FAILED, REVERSED"
        NUMERIC amount "(19,4); > 0"
        NUMERIC fee_amount "(19,4); >= 0"
        CHAR(3) currency
        UUID source_wallet_id FK "ví bị DEBIT"
        UUID destination_wallet_id FK "ví được CREDIT"
        UUID initiated_by FK "users.id"
        UUID scheduled_transfer_id FK "chỉ lệnh hẹn giờ"
        TIMESTAMPTZ scheduled_run_at "đi cặp với cột trên"
        UUID reversal_of_id FK "chỉ khi type = REVERSAL"
        VARCHAR(255) description
        VARCHAR(255) failure_reason
        TIMESTAMPTZ completed_at
        TIMESTAMPTZ created_at
    }
    ledger_entries {
        UUID id PK
        UUID transaction_id FK
        UUID wallet_id FK "FK kép (wallet_id, currency)"
        CHAR(3) currency FK
        VARCHAR(6) direction "DEBIT, CREDIT"
        NUMERIC amount "(19,4); > 0"
        NUMERIC balance_after "(19,4); số dư ví sau dòng này"
        TIMESTAMPTZ created_at
    }
    idempotency_keys {
        UUID id PK
        UUID user_id FK "UK cùng idempotency_key"
        VARCHAR(128) idempotency_key UK "uq_idem_user_key"
        CHAR(64) request_hash "SHA-256 của nội dung request"
        VARCHAR(20) status "IN_PROGRESS, COMPLETED, FAILED"
        UUID transaction_id FK
        SMALLINT response_status
        JSONB response_body "trả lại khi replay"
        TIMESTAMPTZ expires_at "now() + 24h"
    }
```

### 1.3 Chi tiết: luật phí, hạn mức và lịch chuyển tiền

```mermaid
erDiagram
    users |o--o{ limit_rules : "fk_limit_user"
    users ||--o{ scheduled_transfers : "fk_sched_user"
    wallets ||--o{ scheduled_transfers : "fk_sched_src / fk_sched_dst"
    scheduled_transfers |o--o{ transactions : "fk_tx_sched"

    fee_rules {
        UUID id PK
        VARCHAR(20) transaction_type "CASH_IN, CASH_OUT, TRANSFER"
        CHAR(3) currency
        VARCHAR(20) fee_type "FLAT, PERCENT, FLAT_PLUS_PERCENT"
        NUMERIC flat_amount "(19,4)"
        NUMERIC percent_rate "(7,6); 0..1"
        NUMERIC min_amount "(19,4); khoảng [min, max)"
        NUMERIC max_amount "(19,4); null = không giới hạn"
        NUMERIC min_fee "(19,4)"
        NUMERIC max_fee "(19,4); null = không giới hạn"
        BOOLEAN is_active "không xóa, chỉ tắt"
        TIMESTAMPTZ effective_from
        TIMESTAMPTZ effective_to
    }
    limit_rules {
        UUID id PK
        UUID user_id FK "null = rule mặc định"
        VARCHAR(20) transaction_type "CASH_IN, CASH_OUT, TRANSFER, ALL"
        VARCHAR(20) limit_type "PER_TRANSACTION, DAILY, MONTHLY"
        CHAR(3) currency
        NUMERIC max_amount "(19,4); > 0"
        INT max_count "null = không giới hạn số lần"
        BOOLEAN is_active
    }
    scheduled_transfers {
        UUID id PK
        UUID user_id FK
        UUID source_wallet_id FK
        UUID destination_wallet_id FK "khác ví nguồn"
        NUMERIC amount "(19,4); > 0"
        CHAR(3) currency
        VARCHAR(10) schedule_type "ONCE, RECURRING"
        VARCHAR(100) cron_expression "chỉ RECURRING"
        TIMESTAMPTZ next_run_at "giây tròn"
        TIMESTAMPTZ last_run_at
        TIMESTAMPTZ end_at
        INT run_count
        INT max_runs
        VARCHAR(20) status "ACTIVE, PAUSED, COMPLETED, CANCELLED, FAILED"
        INT consecutive_failures "(V4)"
        VARCHAR(500) last_error "không chứa số dư"
        VARCHAR(255) description
    }
    transactions {
        UUID id PK
        UUID scheduled_transfer_id FK "UK cùng scheduled_run_at: uq_tx_sched_run"
        TIMESTAMPTZ scheduled_run_at UK
    }
    users {
        UUID id PK
    }
    wallets {
        UUID id PK
    }
```

### 1.4 Chi tiết: bất đồng bộ, phiên đăng nhập và kiểm toán

```mermaid
erDiagram
    users ||--o{ webhook_endpoints : "fk_webhook_user"
    users ||--o{ refresh_tokens : "fk_refresh_user"
    users ||--o{ admin_audit_log : "fk_audit_admin"
    webhook_endpoints |o--o{ outbox_events : "fk_outbox_webhook"

    outbox_events {
        UUID id PK "cũng là event id gửi đi"
        VARCHAR(10) destination "RABBITMQ, WEBHOOK"
        UUID webhook_endpoint_id FK "chỉ khi WEBHOOK"
        VARCHAR(50) aggregate_type "TRANSACTION"
        UUID aggregate_id "id giao dịch, không có FK"
        VARCHAR(100) event_type
        VARCHAR(150) routing_key
        JSONB payload "không chứa số dư, SĐT"
        VARCHAR(12) status "PENDING, PROCESSING, PUBLISHED, FAILED"
        INT attempts "dùng làm fencing token"
        TIMESTAMPTZ next_attempt_at "backoff"
        TIMESTAMPTZ published_at
        TEXT last_error
    }
    processed_events {
        VARCHAR(100) consumer PK "notification hoặc notification:userId"
        UUID event_id PK "= outbox_events.id, không có FK"
        TIMESTAMPTZ processed_at "(V2)"
    }
    webhook_endpoints {
        UUID id PK "cũng là AAD khi mã hóa secret"
        UUID user_id FK "chủ là MERCHANT"
        VARCHAR(2048) url "https"
        TEXT secret_encrypted "AES-256-GCM"
        TEXT previous_secret_encrypted "(V5) khi xoay secret"
        TIMESTAMPTZ previous_secret_expires_at "(V5)"
        BOOLEAN is_active "tự tắt sau 10 lần lỗi"
        INT consecutive_failures
        TIMESTAMPTZ last_success_at
        TIMESTAMPTZ last_failure_at
    }
    refresh_tokens {
        UUID id PK "(V6)"
        UUID user_id FK
        UUID family_id "chuỗi xoay vòng"
        VARCHAR(64) token_hash UK "SHA-256, không lưu token gốc"
        TIMESTAMPTZ expires_at
        TIMESTAMPTZ revoked_at "đi cặp với revoke_reason"
        VARCHAR(20) revoke_reason "ROTATED, LOGOUT, LOGOUT_ALL, REUSE, ACCOUNT_LOCKED"
        UUID replaced_by "token kế tiếp, không có FK"
    }
    admin_audit_log {
        UUID id PK "(V5)"
        UUID admin_id FK
        VARCHAR(50) action "AuditActions"
        VARCHAR(30) target_type
        UUID target_id "không có FK"
        VARCHAR(255) reason
        JSONB details "không chứa số dư, secret"
        TIMESTAMPTZ created_at
    }
    users {
        UUID id PK
    }
```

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
- `transaction/service/DoubleEntryBooker.java` (số dòng bút toán khi có phí), `infrastructure/idempotency/IdempotencyKeyRepository.java` (`ON CONFLICT`), `notification/ProcessedEventStore.java` (giá trị `consumer`).
