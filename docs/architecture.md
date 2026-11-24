# Kiến trúc

Tài liệu này mô tả hệ thống **như code hiện tại đang chạy**. Mỗi sơ đồ ghi rõ nguồn: package, migration Flyway hoặc test kiểm chứng nó.

## 1. Module và quy tắc phụ thuộc

Modular Monolith: một ứng dụng Spring Boot, một database PostgreSQL, chia thành các module theo nghiệp vụ dưới `com.mockwallet`.

```mermaid
flowchart TB
    subgraph web["Lớp web (controller)"]
        C[REST controllers<br/>chỉ gọi service, không dùng repository]
    end

    subgraph modules["Module nghiệp vụ"]
        AUTH["auth<br/>UserQueryService, PinVerifier, OtpVerifier"]
        WALLET["wallet<br/>WalletService"]
        TX["transaction<br/>TransferService, CashService, ReversalService,<br/>DoubleEntryBooker, FeeService, LimitService"]
        LEDGER["ledger<br/>LedgerService, ReconciliationService"]
        WEBHOOK["webhook<br/>WebhookEventService"]
        NOTI["notification<br/>TransactionNotificationListener"]
    end

    subgraph infra["infrastructure (dùng chung)"]
        IDEM[IdempotencyService]
        OUT[OutboxService, OutboxRelay]
        SEC[Security, JWT filter]
        RL[Rate limit: FailureCounter]
        AUD[AdminAuditService]
    end

    C --> AUTH & WALLET & TX & LEDGER & WEBHOOK
    TX -->|interface| AUTH
    TX -->|interface| WALLET
    TX -->|interface| LEDGER
    TX -->|interface| WEBHOOK
    TX --> IDEM & OUT
    WEBHOOK --> OUT
    AUTH --> RL
    OUT -.->|RabbitMQ| NOTI
```

**Quy tắc**, phần lớn được `ArchitectureTest` (ArchUnit) kiểm trên mọi lần build:

| Quy tắc | Lý do | Kiểm bằng |
|---|---|---|
| Repository của module X chỉ được dùng trong module X (miễn trừ `loadtest`) | Module khác đi qua service interface: `UserQueryService`, `WalletService`, `LedgerService`, `IdempotencyService`… | `repositoriesAreUsedOnlyInsideTheirModule` |
| Entity không đi ra khỏi module của nó | Tham chiếu chéo module bằng UUID, không dùng `@ManyToOne` | `entitiesDoNotLeakAcrossModules` |
| Chỉ `DoubleEntryBooker` và `ReversalService` được gọi `LedgerService.post` và `WalletService.debit/credit` | Không có thay đổi số dư nào thiếu bút toán | `ledgerIsWrittenOnlyThroughLedgerService`, `walletBalanceChangesOnlyWithLedger` |
| Chỉ `WalletServiceImpl` gọi `Wallet.debit/credit` | Nó kiểm tra ví đã bị khóa `PESSIMISTIC_WRITE` trước | `walletEntityMutatedOnlyByWalletService` |
| Controller không dùng repository | Mọi logic nằm trong service | `controllersDoNotUseRepositories` |
| `*Facade` không `@Transactional` | BCrypt, Redis, DNS không được giữ connection hay khóa hàng | `facadesAreNotTransactional`, `facadeMethodsAreNotTransactional` |
| Service ở ranh giới module dùng `@Transactional(propagation = MANDATORY)` | Phải chạy trong transaction của bên gọi, để tiền, ledger, outbox và idempotency cùng commit hoặc cùng rollback | Code review và test tích hợp |

**Phía đọc là ngoại lệ có chủ đích:** `TransactionQueryService` dùng **một** câu SQL native JOIN bảng của nhiều module để tránh N+1 (test đếm câu SQL bằng Hibernate statistics). Thống kê admin (`AdminTransactionQueryService.stats`) cũng là read model: nó đọc `users`, `wallets` và `ledger_entries` bằng SQL tổng hợp trong một snapshot REPEATABLE READ. Phía ghi vẫn giữ ranh giới.

## 2. Mô hình dữ liệu (ERD)

Nguồn: `src/main/resources/db/migration/V1..V6`.
- Chỉ ghi các cột chính; kiểu tiền là `NUMERIC(19,4)`.
- Trong database có khóa ngoại thật. Ở code Java, module khác chỉ giữ UUID.

```mermaid
erDiagram
    USERS ||--o{ WALLETS : "owns (one per currency)"
    USERS ||--o{ TRANSACTIONS : initiated_by
    USERS ||--o{ IDEMPOTENCY_KEYS : owns
    USERS ||--o{ SCHEDULED_TRANSFERS : creates
    USERS ||--o{ WEBHOOK_ENDPOINTS : "merchant owns"
    USERS |o--o{ LIMIT_RULES : "override (NULL = default)"
    USERS ||--o{ ADMIN_AUDIT_LOG : "admin_id"
    USERS ||--o{ REFRESH_TOKENS : owns
    WALLETS |o--o{ TRANSACTIONS : "source / destination"
    WALLETS ||--o{ LEDGER_ENTRIES : "(wallet_id, currency)"
    WALLETS ||--o{ SCHEDULED_TRANSFERS : "source / destination"
    TRANSACTIONS ||--|{ LEDGER_ENTRIES : "2 or 3 lines"
    TRANSACTIONS |o--o| TRANSACTIONS : "reversal_of_id (unique)"
    SCHEDULED_TRANSFERS |o--o{ TRANSACTIONS : "one per run"
    TRANSACTIONS |o--o{ IDEMPOTENCY_KEYS : transaction_id
    WEBHOOK_ENDPOINTS |o--o{ OUTBOX_EVENTS : "WEBHOOK deliveries"

    USERS {
        uuid id PK
        varchar phone UK
        varchar email UK
        varchar password_hash "BCrypt"
        varchar pin_hash "BCrypt, nullable"
        varchar role "USER | MERCHANT | ADMIN"
        varchar status "ACTIVE | LOCKED | CLOSED"
    }
    WALLETS {
        uuid id PK
        uuid user_id FK "NULL for SYSTEM"
        varchar wallet_type "USER | SYSTEM"
        varchar system_code UK "SYSTEM_CASH | SYSTEM_FEE"
        char currency
        numeric balance "USER >= 0 (CHECK)"
        varchar status "ACTIVE | FROZEN | CLOSED"
        bigint version
    }
    TRANSACTIONS {
        uuid id PK
        varchar type "CASH_IN | CASH_OUT | TRANSFER | REVERSAL"
        varchar status "COMPLETED | REVERSED (PENDING, FAILED reserved)"
        numeric amount "> 0"
        numeric fee_amount ">= 0"
        uuid source_wallet_id FK
        uuid destination_wallet_id FK
        uuid initiated_by FK
        uuid scheduled_transfer_id FK
        timestamptz scheduled_run_at "UNIQUE with scheduled_transfer_id"
        uuid reversal_of_id FK "UNIQUE"
    }
    LEDGER_ENTRIES {
        uuid id PK
        uuid transaction_id FK
        uuid wallet_id FK
        varchar direction "DEBIT | CREDIT"
        numeric amount "> 0"
        numeric balance_after
    }
    IDEMPOTENCY_KEYS {
        uuid id PK
        uuid user_id FK
        varchar idempotency_key "UNIQUE (user_id, key)"
        char request_hash "SHA-256"
        varchar status "IN_PROGRESS | COMPLETED"
        smallint response_status
        jsonb response_body
        timestamptz expires_at "now() + ttl (24h)"
    }
    SCHEDULED_TRANSFERS {
        uuid id PK
        uuid user_id FK
        numeric amount
        varchar schedule_type "ONCE | RECURRING"
        varchar cron_expression
        timestamptz next_run_at
        varchar status "ACTIVE | PAUSED | COMPLETED | CANCELLED | FAILED"
        int consecutive_failures
    }
    FEE_RULES {
        uuid id PK
        varchar transaction_type
        varchar fee_type "FLAT | PERCENT | FLAT_PLUS_PERCENT"
        numeric min_amount
        numeric max_amount
        boolean is_active
    }
    LIMIT_RULES {
        uuid id PK
        uuid user_id FK "NULL = default rule"
        varchar transaction_type "incl. ALL"
        varchar limit_type "PER_TRANSACTION | DAILY | MONTHLY"
        numeric max_amount
        int max_count
    }
    WEBHOOK_ENDPOINTS {
        uuid id PK
        uuid user_id FK
        varchar url
        text secret_encrypted "AES-256-GCM"
        boolean is_active
        int consecutive_failures
    }
    OUTBOX_EVENTS {
        uuid id PK
        varchar destination "RABBITMQ | WEBHOOK"
        uuid webhook_endpoint_id FK
        varchar routing_key
        jsonb payload "no balance, no phone"
        varchar status "PENDING | PROCESSING | PUBLISHED | FAILED"
        int attempts
        timestamptz next_attempt_at
    }
    PROCESSED_EVENTS {
        varchar consumer PK
        uuid event_id PK
    }
    ADMIN_AUDIT_LOG {
        uuid id PK
        uuid admin_id FK
        varchar action
        varchar target_type
        uuid target_id
        varchar reason
        jsonb details
    }
    REFRESH_TOKENS {
        uuid id PK
        uuid user_id FK
        uuid family_id
        varchar token_hash UK "SHA-256"
        varchar revoke_reason "ROTATED | LOGOUT | LOGOUT_ALL | REUSE | ACCOUNT_LOCKED"
        uuid replaced_by
    }
```

**Ràng buộc quan trọng nằm trong database** (không chỉ trong code):

| Ràng buộc | Bảo vệ điều gì |
|---|---|
| `ck_wallets_balance`: `balance >= 0 OR wallet_type = 'SYSTEM'` | Ví USER không bao giờ âm, kể cả khi code có lỗi |
| `trg_ledger_no_update_delete`, `trg_ledger_no_truncate` | Sổ cái append-only: sửa sai bằng bút toán ngược, không sửa dòng cũ |
| `trg_ledger_balanced` (CONSTRAINT TRIGGER, `DEFERRABLE INITIALLY DEFERRED`) | Lúc COMMIT, mỗi transaction phải có tổng DEBIT = tổng CREDIT |
| `uq_idem_user_key (user_id, idempotency_key)` | Hai request cùng key không thể cùng chạy |
| `uq_tx_reversal_of` | Một giao dịch chỉ bị hoàn tối đa một lần |
| `uq_tx_sched_run (scheduled_transfer_id, scheduled_run_at)` | Một lần chạy của lịch không thể bị thực hiện hai lần |
| `trg_audit_no_update_delete` | Nhật ký admin append-only |
| `ck_tx_wallets`, `ck_tx_reversal`, `ck_tx_sched_pair` | Hình dạng hợp lệ của từng loại giao dịch |

## 3. Sơ đồ tuần tự: chuyển tiền

**Nguồn:**
- `TransferController` → `TransferFacade` → `TransferService.transferMoney` / `execute`.
- `DoubleEntryBooker`, `TransactionEvents`, `OutboxRelay`.

Thứ tự trong sơ đồ đúng bằng thứ tự trong code.

```mermaid
sequenceDiagram
    autonumber
    actor U as Client
    participant C as TransferController
    participant F as TransferFacade<br/>(no transaction)
    participant RD as Redis
    participant S as TransferService<br/>@Transactional
    participant DB as PostgreSQL
    participant R as OutboxRelay<br/>(scheduled)
    participant MQ as RabbitMQ

    U->>C: POST /api/v1/transfers<br/>Authorization, X-Idempotency-Key, {receiverPhone, amount, pin, otp?}
    C->>F: transfer(command, pin, otp)
    Note over F: Assert: no transaction is active
    F->>RD: count PIN attempt (Lua INCR+PEXPIRE) BEFORE BCrypt
    alt more than 5 attempts in 30 min
        F-->>U: 429 TOO_MANY_ATTEMPTS + Retry-After
    end
    F->>F: BCrypt check of the PIN (about 55 ms CPU, no DB connection held)
    opt amount > OTP threshold
        F->>RD: verify and consume OTP (HMAC, Lua, constant-time)
    end
    F->>S: transferMoney(command)
    S->>DB: BEGIN
    S->>DB: INSERT idempotency_keys ... ON CONFLICT DO NOTHING
    alt key already exists (same user)
        Note over S,DB: a concurrent holder makes this INSERT wait until it commits
        S->>DB: SELECT the stored row
        alt same request hash and COMPLETED
            S-->>U: stored status + body, header X-Idempotency-Replayed: true
        else different request hash
            S-->>U: 409 IDEMPOTENCY_KEY_REUSED
        end
    end
    S->>DB: resolve sender, receiver, wallet ids (no Wallet entity loaded)
    S->>S: fee quote (FeeCalculator), compare expectedFee (409 FEE_CHANGED)
    S->>DB: SELECT ... FOR UPDATE on wallets, sorted by UUID<br/>(source, destination, SYSTEM_FEE if fee > 0)
    S->>S: re-check on locked rows: owner, ACTIVE, currency
    S->>DB: LimitService.check (SUM/COUNT of today's and this month's transactions)
    S->>S: balance >= amount + fee, else 422 INSUFFICIENT_FUNDS
    S->>DB: DoubleEntryBooker.book: UPDATE balances,<br/>INSERT transactions (COMPLETED),<br/>INSERT ledger_entries (2 lines, or 3 with fee)
    S->>DB: INSERT outbox_events (RABBITMQ + one WEBHOOK row per active merchant endpoint)
    S->>DB: UPDATE idempotency_keys SET COMPLETED, response_status, response_body
    S->>DB: COMMIT (deferred trigger: SUM(DEBIT) = SUM(CREDIT))
    S-->>U: 201 ApiResponse{data: TransferResponse}

    Note over R,MQ: later, asynchronous, outside any money transaction
    R->>DB: claim PENDING rows (UPDATE ... RETURNING, FOR UPDATE SKIP LOCKED)
    R->>MQ: publish (publisher confirms, mandatory)
    R->>DB: mark PUBLISHED, or back to PENDING with backoff
```

**Điểm cần nhớ:**
- **Mọi thứ trong khung `BEGIN` → `COMMIT` cùng thành công hoặc cùng rollback:** số dư, giao dịch, ledger, outbox và key idempotency. Lỗi ở bất kỳ bước nào thì không còn dấu vết; client gửi lại cùng key là an toàn.
- **Thứ tự khóa theo UUID là thứ tự toàn cục:** A→B và B→A cùng khóa theo một thứ tự, nên không thể chờ vòng (`TransferConcurrencyTest`).
- **Mất RabbitMQ không làm hỏng chuyển tiền:** sự kiện nằm chờ trong `outbox_events` tới khi broker sống lại.

## 4. Sơ đồ trạng thái

### 4.1 Giao dịch (`transactions.status`)

Code ghi giao dịch **thẳng ở trạng thái `COMPLETED`** (`DoubleEntryBooker`, `ReversalService`). Lý do: dòng giao dịch, số dư và ledger nằm trong cùng một transaction của database. Nếu thất bại thì rollback, và không có dòng nào cả.

`PENDING` và `FAILED` có trong `ck_tx_status`, nhưng chưa bao giờ được ghi; chúng chỉ để dành cho luồng có bước bên ngoài (ví dụ ngân hàng thật).

```mermaid
stateDiagram-v2
    [*] --> COMPLETED : booking committed (CASH_IN, CASH_OUT, TRANSFER, REVERSAL)
    [*] --> [*] : any error, rollback (no row)
    COMPLETED --> REVERSED : admin reversal (row locked FOR UPDATE, new REVERSAL row)
    REVERSED --> [*]
    COMPLETED --> [*]
    note right of REVERSED
        A second reversal is refused:
        status check + uq_tx_reversal_of
        -> 409 TRANSACTION_ALREADY_REVERSED
    end note
```

Chỉ giao dịch `COMPLETED` loại `TRANSFER`, `CASH_IN` hoặc `CASH_OUT` mới hoàn được. Dòng `REVERSAL` mới cũng `COMPLETED`, nhưng không hoàn tiếp được: `ReversalService` trả `TRANSACTION_NOT_REVERSIBLE`.

### 4.2 Idempotency key (`idempotency_keys`)

```mermaid
stateDiagram-v2
    [*] --> IN_PROGRESS : INSERT ... ON CONFLICT DO NOTHING (inside the money transaction)
    IN_PROGRESS --> COMPLETED : UPDATE with status + body, then COMMIT
    IN_PROGRESS --> [*] : rollback, the row never existed for others
    COMPLETED --> COMPLETED : same key + same hash, replay (X-Idempotency-Replayed)
    COMPLETED --> COMPLETED : same key + different hash, 409 IDEMPOTENCY_KEY_REUSED
    COMPLETED --> [*] : expires_at < now(), deleted by IdempotencyKeyCleaner (1000 per batch)
```

- **Không có dòng `IN_PROGRESS` nào được commit.** Request khác chỉ thấy hai khả năng: chưa có key, hoặc key đã `COMPLETED`.
- **Request trùng key đang chạy song song** phải chờ ở chính câu INSERT, vì ràng buộc UNIQUE với một dòng chưa commit. Khi request đầu commit, nó đọc response đã lưu; nếu request đầu rollback, nó claim key và tự chạy.
- `FAILED` có trong schema nhưng không được dùng, vì lỗi thì rollback.

### 4.3 Sự kiện outbox (`outbox_events`)

```mermaid
stateDiagram-v2
    [*] --> PENDING : INSERT in the money transaction
    PENDING --> PROCESSING : relay claims (SKIP LOCKED, attempts + 1)
    PROCESSING --> PUBLISHED : broker confirmed / merchant replied 2xx
    PROCESSING --> PENDING : error, backoff 2s * 2^(n-1) (webhook 5s), max 10 / 30 min
    PROCESSING --> PENDING : stuck > 2 min (instance died), recovered
    PROCESSING --> FAILED : 15 attempts
    FAILED --> PENDING : admin requeue (attempts = 0)
    PUBLISHED --> [*]
```

## 5. Luồng nền

| Job | Chu kỳ | Việc làm | An toàn khi chạy nhiều instance nhờ |
|---|---|---|---|
| `OutboxRelay` | 1 s khi bảng rỗi | Gửi sự kiện RabbitMQ | `FOR UPDATE SKIP LOCKED` + fencing bằng `attempts` |
| `WebhookDispatcher` | 2 s | Gửi webhook có chữ ký HMAC, song song, ngoài transaction | Như trên |
| `ScheduledTransferRunner` | 15 s | Chạy lệnh chuyển tiền tới hạn, mỗi lần chạy một transaction | SKIP LOCKED + key `sched:{id}:{epoch}` + `uq_tx_sched_run` |
| `ReconciliationJob` | 02:30 hằng đêm | 6 kiểm tra đối soát trong snapshot REPEATABLE READ | Chỉ đọc |
| `IdempotencyKeyCleaner` | 10 phút (sau 1 phút đầu) | Xóa key hết hạn (TTL 24h), 1000 dòng một lô, mỗi lô một transaction | SKIP LOCKED |
| `RefreshTokenCleanupJob` | 1 giờ | Xóa refresh token hết hạn quá 1 ngày | SKIP LOCKED |
