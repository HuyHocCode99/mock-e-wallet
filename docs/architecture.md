# Kiến trúc

> Bộ sơ đồ thiết kế đầy đủ (ERD, lớp, DFD, trạng thái, tuần tự, hoạt động, use case, thành phần, triển khai) nằm ở [diagrams/README.md](diagrams/README.md). File này giữ phần giải thích kiến trúc; các sơ đồ dưới đây là ảnh từ bộ đó để hai nơi không lệch nhau.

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

![ERD lõi tiền tệ](diagrams/img/01-erd-core.svg)

Bộ ERD đầy đủ (mức khái niệm kiểu Chen, mức vật lý có kiểu dữ liệu, 13 bảng): [diagrams/01-erd.md](diagrams/01-erd.md).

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

![Tuần tự chuyển tiền](diagrams/img/05-seq-transfer.svg)

Các luồng khác (đăng ký, đăng nhập, nạp/rút, hoàn tiền, outbox, webhook, lịch): [diagrams/05-sequence.md](diagrams/05-sequence.md).

**Điểm cần nhớ:**
- **Mọi thứ trong khung `BEGIN` → `COMMIT` cùng thành công hoặc cùng rollback:** số dư, giao dịch, ledger, outbox và key idempotency. Lỗi ở bất kỳ bước nào thì không còn dấu vết; client gửi lại cùng key là an toàn.
- **Thứ tự khóa theo UUID là thứ tự toàn cục:** A→B và B→A cùng khóa theo một thứ tự, nên không thể chờ vòng (`TransferConcurrencyTest`).
- **Mất RabbitMQ không làm hỏng chuyển tiền:** sự kiện nằm chờ trong `outbox_events` tới khi broker sống lại.

## 4. Sơ đồ trạng thái

### 4.1 Giao dịch (`transactions.status`)

Code ghi giao dịch **thẳng ở trạng thái `COMPLETED`** (`DoubleEntryBooker`, `ReversalService`). Lý do: dòng giao dịch, số dư và ledger nằm trong cùng một transaction của database. Nếu thất bại thì rollback, và không có dòng nào cả.

`PENDING` và `FAILED` có trong `ck_tx_status`, nhưng chưa bao giờ được ghi; chúng chỉ để dành cho luồng có bước bên ngoài (ví dụ ngân hàng thật).

![Trạng thái giao dịch](diagrams/img/04-state-transaction.svg)

Chỉ giao dịch `COMPLETED` loại `TRANSFER`, `CASH_IN` hoặc `CASH_OUT` mới hoàn được. Dòng `REVERSAL` mới cũng `COMPLETED`, nhưng không hoàn tiếp được: `ReversalService` trả `TRANSACTION_NOT_REVERSIBLE`.

### 4.2 Idempotency key (`idempotency_keys`)

![Trạng thái idempotency key](diagrams/img/04-state-idempotency.svg)

- **Không có dòng `IN_PROGRESS` nào được commit.** Request khác chỉ thấy hai khả năng: chưa có key, hoặc key đã `COMPLETED`.
- **Request trùng key đang chạy song song** phải chờ ở chính câu INSERT, vì ràng buộc UNIQUE với một dòng chưa commit. Khi request đầu commit, nó đọc response đã lưu; nếu request đầu rollback, nó claim key và tự chạy.
- `FAILED` có trong schema nhưng không được dùng, vì lỗi thì rollback.

### 4.3 Sự kiện outbox (`outbox_events`)

![Trạng thái outbox](diagrams/img/04-state-outbox.svg)

Đủ 7 vòng đời (thêm lịch, user, ví, refresh token): [diagrams/04-state.md](diagrams/04-state.md).

## 5. Luồng nền

| Job | Chu kỳ | Việc làm | An toàn khi chạy nhiều instance nhờ |
|---|---|---|---|
| `OutboxRelay` | 1 s khi bảng rỗi | Gửi sự kiện RabbitMQ | `FOR UPDATE SKIP LOCKED` + fencing bằng `attempts` |
| `WebhookDispatcher` | 2 s | Gửi webhook có chữ ký HMAC, song song, ngoài transaction | Như trên |
| `ScheduledTransferRunner` | 15 s | Chạy lệnh chuyển tiền tới hạn, mỗi lần chạy một transaction | SKIP LOCKED + key `sched:{id}:{epoch}` + `uq_tx_sched_run` |
| `ReconciliationJob` | 02:30 hằng đêm | 6 kiểm tra đối soát trong snapshot REPEATABLE READ | Chỉ đọc |
| `IdempotencyKeyCleaner` | 10 phút (sau 1 phút đầu) | Xóa key hết hạn (TTL 24h), 1000 dòng một lô, mỗi lô một transaction | SKIP LOCKED |
| `RefreshTokenCleanupJob` | 1 giờ | Xóa refresh token hết hạn quá 1 ngày | SKIP LOCKED |
