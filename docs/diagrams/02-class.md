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
| `<<interface>>` | Interface Java |
| `<<record>>`, `<<enum>>` | Record, enum |
| `<<entity>>` | Lớp `@Entity` JPA (ánh xạ một bảng ở `01-erd.md`) |
| `<<repository>>` | Interface Spring Data JPA |
| `<<facade>>` | Lớp `XxxFacade`: kiểm PIN/OTP **ngoài** transaction rồi gọi service |
| `<<job>>` | Lớp chạy theo `@Scheduled` |
| `..\|>` | Triển khai interface |
| `..>` | Phụ thuộc: lớp bên trái gọi lớp bên phải (thường qua constructor injection) |
| `-->` | Kết hợp: giữ tham chiếu hoặc trả về đối tượng của lớp bên phải |
| `@Tx` trước tên phương thức | Phương thức có `@Transactional` (ranh giới transaction) |
| `MANDATORY` | `@Transactional(propagation = MANDATORY)`: chỉ chạy được bên trong transaction của người gọi |

Không có lớp "dự kiến" nào trong file này: mọi lớp đều có trong `src/main/java`. Thuộc tính và phương thức là **những cái chính**, không phải đầy đủ. Kiểu Java giữ nguyên tên, generic viết `List~T~` (cú pháp Mermaid).

## 2. Sơ đồ

### 2.1 Tổng quan ranh giới module

```mermaid
classDiagram
    direction LR
    namespace auth {
        class UserQueryService { <<interface>> }
        class PinVerifier { <<interface>> }
        class OtpVerifier { <<interface>> }
    }
    namespace wallet {
        class WalletService { <<interface>> }
    }
    namespace ledger {
        class LedgerService { <<interface>> }
    }
    namespace infrastructure {
        class IdempotencyService { <<interface>> }
        class OutboxService { <<interface>> }
        class OutboxDeliveries
        class AdminAuditService
    }
    namespace webhook {
        class WebhookEventService { <<interface>> }
        class WebhookDispatcher
    }
    namespace transaction {
        class TransferFacade { <<facade>> }
        class TransferService
        class DoubleEntryBooker
        class TransactionEvents
        class ReversalService
    }
    namespace notification {
        class TransactionNotificationListener
    }

    TransferFacade ..> PinVerifier
    TransferFacade ..> OtpVerifier
    TransferFacade ..> TransferService
    TransferService ..> UserQueryService
    TransferService ..> IdempotencyService
    TransferService ..> DoubleEntryBooker
    TransferService ..> TransactionEvents
    DoubleEntryBooker ..> WalletService
    DoubleEntryBooker ..> LedgerService
    ReversalService ..> LedgerService
    ReversalService ..> AdminAuditService
    TransactionEvents ..> OutboxService
    TransactionEvents ..> WebhookEventService
    WebhookDispatcher ..> OutboxDeliveries
    WebhookDispatcher ..> UserQueryService
```

`TransactionNotificationListener` không gọi module nghiệp vụ nào: nó chỉ nhận message từ RabbitMQ. `ledger` không phụ thuộc module nào khác.

### 2.2 Module `auth`

```mermaid
classDiagram
    class AuthController {
        +register(RegisterRequest)
        +login(LoginRequest)
        +refresh(RefreshRequest)
        +logout(RefreshRequest)
        +logoutAll()
        +setPin(SetPinRequest)
    }
    class RegistrationService {
        +register(RegisterRequest) RegisterResponse
    }
    class LoginService {
        +login(LoginRequest, String clientIp) LoginResponse
        +refresh(String refreshToken) LoginResponse
    }
    class RefreshTokenService {
        +issueForLogin(User) Issued
        +@Tx rotate(String rawToken) Issued
        +logout(String rawToken)
        +logoutAll(UUID userId) int
        +MANDATORY revokeAllForLockedUser(UUID userId) int
    }
    class PinVerifier {
        <<interface>>
        +verify(UUID userId, String pin)
    }
    class PinService {
        +setPin(UUID userId, String currentPin, String newPin)
        +verify(UUID userId, String pin)
    }
    class OtpVerifier {
        <<interface>>
        +transferRequiresOtp(BigDecimal) boolean
        +cashOutRequiresOtp(BigDecimal) boolean
        +verifyAndConsume(UUID, OtpPurpose, String context, String code, String consumerKey)
    }
    class OtpService {
        +request(UUID, OtpPurpose, String context) Issued
    }
    class OtpSender {
        <<interface>>
        +send(String phone, String code, OtpPurpose, Duration ttl)
    }
    class DevLogOtpSender
    class UserQueryService {
        <<interface>>
        +findActiveUserIdByPhone(String) Optional~UUID~
        +isActive(UUID) boolean
        +isActiveAdmin(UUID) boolean
        +isActiveMerchant(UUID) boolean
        +findPhone(UUID) Optional~String~
    }
    class UserQueryServiceImpl
    class AdminUserService {
        +@Tx setStatus(UUID adminId, UUID targetId, UserStatus, String reason, String key) IdempotentResponse
        +@Tx setRole(UUID adminId, UUID targetId, UserRole, String reason, String key) IdempotentResponse
    }
    class User {
        <<entity>>
        UUID id
        String phone
        String passwordHash
        String pinHash
        UserRole role
        UserStatus status
    }
    class RefreshToken {
        <<entity>>
        UUID id
        UUID familyId
        String tokenHash
        Instant expiresAt
        RevokeReason revokeReason
        +isRevoked() boolean
    }
    class UserRepository { <<repository>> }
    class RefreshTokenRepository { <<repository>> }

    AuthController ..> RegistrationService
    AuthController ..> LoginService
    AuthController ..> RefreshTokenService
    AuthController ..> PinService
    LoginService ..> RefreshTokenService
    PinService ..|> PinVerifier
    OtpService ..|> OtpVerifier
    OtpService ..> OtpSender
    DevLogOtpSender ..|> OtpSender
    UserQueryServiceImpl ..|> UserQueryService
    AdminUserService ..> RefreshTokenService
    RegistrationService ..> UserRepository
    LoginService ..> UserRepository
    UserQueryServiceImpl ..> UserRepository
    RefreshTokenService ..> RefreshTokenRepository
    UserRepository --> User
    RefreshTokenRepository --> RefreshToken
```

Ngoài sơ đồ: `RegistrationService` và `AdminUserService` gọi `WalletService` (tạo ví, hiện số dư); `LoginService` dùng `JwtService` và `LoginAttemptGuard`; `PinService` dùng `PinAttemptGuard`; `OtpService` dùng Redis và `FailureCounter` (xem 2.8, 2.9). `NoDeliveryOtpSender` là triển khai thứ hai của `OtpSender` cho profile không phải `dev`.

### 2.3 Module `wallet`

```mermaid
classDiagram
    class WalletController {
        +myWallet()
    }
    class AdminWalletController {
        +get(UUID id)
        +freeze(UUID id)
        +unfreeze(UUID id)
    }
    class WalletService {
        <<interface>>
        +MANDATORY createWallet(UUID userId, String currency) UUID
        +getSystemWalletId(String systemCode) UUID
        +@Tx getWalletView(UUID userId, String currency) WalletView
        +MANDATORY getWalletId(UUID userId, String currency) UUID
        +MANDATORY lockInOrder(Collection~UUID~ walletIds) Map~UUID,WalletSnapshot~
        +MANDATORY debit(UUID walletId, BigDecimal amount) BigDecimal
        +MANDATORY credit(UUID walletId, BigDecimal amount) BigDecimal
    }
    class WalletServiceImpl {
        LOCK_ORDER : Comparator~UUID~
        -systemWalletIds : Map~String,UUID~
        -requireLocked(UUID walletId) Wallet
    }
    class AdminWalletService {
        +get(UUID walletId) AdminWalletView
        +@Tx setStatus(UUID adminId, UUID walletId, WalletStatus, String reason, String key) IdempotentResponse
    }
    class WalletRepository {
        <<repository>>
        +findIdByUserIdAndCurrency(UUID, String) Optional~UUID~
        +findIdBySystemCode(String) Optional~UUID~
        +findByIdForUpdate(UUID) Optional~Wallet~
    }
    class Wallet {
        <<entity>>
        UUID id
        UUID userId
        WalletType walletType
        String systemCode
        BigDecimal balance
        WalletStatus status
        Long version
        +debit(BigDecimal amount)
        +credit(BigDecimal amount)
    }
    class WalletSnapshot {
        <<record>>
        UUID id
        UUID userId
        WalletStatus status
        BigDecimal balance
        +isActive() boolean
    }
    class WalletType {
        <<enum>>
        USER
        SYSTEM
    }
    class WalletStatus {
        <<enum>>
        ACTIVE
        FROZEN
        CLOSED
    }
    class InsufficientFundsException
    class WalletNotActiveException

    WalletController ..> WalletService
    AdminWalletController ..> AdminWalletService
    WalletServiceImpl ..|> WalletService
    WalletServiceImpl ..> WalletRepository
    AdminWalletService ..> WalletRepository
    WalletServiceImpl --> WalletSnapshot : trả về
    WalletRepository --> Wallet
    Wallet --> WalletType
    Wallet --> WalletStatus
    WalletServiceImpl ..> InsufficientFundsException : ném
    WalletServiceImpl ..> WalletNotActiveException : ném
```

### 2.4 Module `ledger`

```mermaid
classDiagram
    class LedgerService {
        <<interface>>
        +MANDATORY post(UUID transactionId, List~LedgerLine~ lines)
        +MANDATORY linesOf(UUID transactionId) List~LedgerLine~
    }
    class LedgerServiceImpl
    class LedgerLine {
        <<record>>
        UUID walletId
        String currency
        EntryDirection direction
        BigDecimal amount
        BigDecimal balanceAfter
    }
    class LedgerEntry {
        <<entity>>
        UUID id
        UUID transactionId
        UUID walletId
        EntryDirection direction
        BigDecimal amount
        BigDecimal balanceAfter
    }
    class EntryDirection {
        <<enum>>
        DEBIT
        CREDIT
    }
    class LedgerEntryRepository { <<repository>> }
    class ReconciliationService {
        +@Tx reconcile() ReconciliationReport
    }
    class ReconciliationJob {
        <<job>>
        +run()
    }
    class AdminReconciliationController {
        +reconcile()
    }
    class ReconciliationReport {
        <<record>>
        boolean ok
        String isolationLevel
        long ledgerEntriesChecked
        BigDecimal totalDebit
        BigDecimal totalCredit
        List~ReconciliationIssue~ issues
    }
    class ReconciliationIssue {
        <<record>>
        Check check
        UUID subjectId
        String expected
        String actual
    }

    LedgerServiceImpl ..|> LedgerService
    LedgerServiceImpl ..> LedgerEntryRepository
    LedgerService --> LedgerLine
    LedgerEntryRepository --> LedgerEntry
    LedgerEntry --> EntryDirection
    AdminReconciliationController ..> ReconciliationService
    ReconciliationJob ..> ReconciliationService
    ReconciliationService --> ReconciliationReport
    ReconciliationReport *-- ReconciliationIssue
```

`LedgerEntry` có `@Immutable`: Hibernate không bao giờ sinh câu UPDATE cho nó. `ReconciliationService.reconcile` chạy `readOnly` với `isolation = REPEATABLE_READ`.

### 2.5 Module `transaction` (a): chuyển tiền và nạp/rút

```mermaid
classDiagram
    class TransferController {
        +transfer(TransferRequest, idempotencyKey)
    }
    class WalletCashController {
        +cashIn(CashInRequest, idempotencyKey)
        +cashOut(CashOutRequest, idempotencyKey)
    }
    class TransferFacade {
        <<facade>>
        +transfer(TransferCommand, String pin) TransferResult
        +transfer(TransferCommand, String pin, String otp) TransferResult
    }
    class CashFacade {
        <<facade>>
        +cashIn(CashCommand) CashResult
        +cashOut(CashCommand, String pin) CashResult
        +cashOut(CashCommand, String pin, String otp) CashResult
    }
    class TransferService {
        +@Tx transferMoney(TransferCommand) TransferResult
        +@Tx transferScheduled(ScheduledTransferCommand) TransferResult
        -execute(...) TransferResult
    }
    class CashService {
        +@Tx cashIn(CashCommand) CashResult
        +@Tx cashOut(CashCommand) CashResult
    }
    class DoubleEntryBooker {
        +MANDATORY book(TransactionType, UUID debitWalletId, UUID creditWalletId, BigDecimal amount, BigDecimal fee, UUID feeWalletId, ...) Booking
    }
    class TransactionEvents {
        +MANDATORY completed(Transaction, List~Recipient~) UUID
    }
    class TransactionInputs {
        +amount(BigDecimal) BigDecimal
        +phone(String) String
        +clientKey(String) String
    }
    class Transaction {
        <<entity>>
        UUID id
        TransactionType type
        TransactionStatus status
        BigDecimal amount
        BigDecimal feeAmount
        UUID sourceWalletId
        UUID destinationWalletId
        UUID reversalOfId
        +markReversed()
    }
    class TransactionRepository { <<repository>> }
    class FeeService
    class LimitService
    class PinVerifier { <<interface>> }
    class OtpVerifier { <<interface>> }
    class WalletService { <<interface>> }
    class LedgerService { <<interface>> }
    class IdempotencyService { <<interface>> }

    TransferController ..> TransferFacade
    WalletCashController ..> CashFacade
    TransferFacade ..> PinVerifier
    TransferFacade ..> OtpVerifier
    TransferFacade ..> TransferService
    CashFacade ..> CashService
    TransferService ..> IdempotencyService
    TransferService ..> FeeService
    TransferService ..> LimitService
    TransferService ..> WalletService : lockInOrder
    TransferService ..> DoubleEntryBooker
    TransferService ..> TransactionEvents
    CashService ..> DoubleEntryBooker
    DoubleEntryBooker ..> WalletService : debit / credit
    DoubleEntryBooker ..> LedgerService : post
    DoubleEntryBooker ..> TransactionRepository
    TransactionRepository --> Transaction
    TransferController ..> TransactionInputs
    WalletCashController ..> TransactionInputs
```

`CashService` có cùng các phụ thuộc như `TransferService` (idempotency, phí, hạn mức, khóa ví, sự kiện); để sơ đồ dễ đọc, chỉ vẽ đường tới `DoubleEntryBooker`. `CashFacade` cũng dùng `PinVerifier` và `OtpVerifier` cho rút tiền.

### 2.6 Module `transaction` (b): lịch chuyển tiền

```mermaid
classDiagram
    class ScheduledTransferController {
        +create(CreateScheduleRequest, idempotencyKey)
        +list()
        +get(UUID id)
        +pause(UUID id)
        +resume(UUID id)
        +cancel(UUID id)
    }
    class ScheduledTransferFacade {
        <<facade>>
        +create(UUID userId, CreateScheduleRequest, String key) IdempotentResponse
    }
    class ScheduledTransferService {
        +@Tx create(UUID userId, CreateScheduleRequest, String key) IdempotentResponse
        +@Tx pause(UUID userId, UUID id, String key) IdempotentResponse
        +@Tx resume(UUID userId, UUID id, String key) IdempotentResponse
        +@Tx cancel(UUID userId, UUID id, String key) IdempotentResponse
    }
    class ScheduledTransferJob {
        <<job>>
        +run()
    }
    class ScheduledTransferRunner {
        +runDueBatch(int limit) int
        -runOne(DueRun)
    }
    class ScheduledRunExecutor {
        +@Tx run(UUID scheduleId, Instant runAt) Outcome
        +recordFailure(UUID scheduleId, Instant runAt, String error)
        +skipRun(UUID scheduleId, Instant runAt, String note)
    }
    class ScheduleCalendar {
        +parse(String cron) CronExpression
        +next(CronExpression, Instant after, ZoneId) Instant
    }
    class ScheduledTransfer {
        <<entity>>
        ScheduleType scheduleType
        String cronExpression
        Instant nextRunAt
        ScheduleStatus status
        int consecutiveFailures
        +pause()
        +cancel()
        +resume(Instant next)
        +recordSuccess(Instant at, Instant next)
        +recordFailure(String error, Instant next, int pauseAfter)
        +markMissed(String error)
        +skipRun(String note, Instant next)
    }
    class ScheduledTransferRepository {
        <<repository>>
        +claimDue(int limit) List~Due~
        +lockIfStillDue(UUID id, Instant runAt) Optional
        +lockQuota(String key) int
    }
    class ScheduleStatus {
        <<enum>>
        ACTIVE
        PAUSED
        COMPLETED
        CANCELLED
        FAILED
    }
    class TransferService
    class AdminScheduledTransferService {
        +@Tx cancel(UUID adminId, UUID scheduleId, String reason, String key) IdempotentResponse
    }

    ScheduledTransferController ..> ScheduledTransferFacade
    ScheduledTransferController ..> ScheduledTransferService
    ScheduledTransferFacade ..> ScheduledTransferService
    ScheduledTransferJob ..> ScheduledTransferRunner
    ScheduledTransferRunner ..> ScheduledRunExecutor
    ScheduledTransferRunner ..> ScheduledTransferRepository
    ScheduledRunExecutor ..> TransferService : transferScheduled
    ScheduledRunExecutor ..> ScheduledTransferRepository
    ScheduledTransferService ..> ScheduledTransferRepository
    ScheduledTransferService ..> ScheduleCalendar
    AdminScheduledTransferService ..> ScheduledTransferRepository
    ScheduledTransferRepository --> ScheduledTransfer
    ScheduledTransfer --> ScheduleStatus
```

`ScheduledTransferRunner` không có transaction; mỗi lần chạy là một transaction riêng trong `ScheduledRunExecutor`. Hai lớp tách nhau vì gọi phương thức `@Transactional` trong cùng một lớp (self-invocation) sẽ không qua proxy của Spring.

### 2.7 Module `transaction` (c): phí, hạn mức, hoàn tiền, truy vấn

```mermaid
classDiagram
    class FeeQuoteController {
        +quote(type, amount)
    }
    class AdminRuleController
    class AdminRuleService {
        +createFeeRule(UUID adminId, FeeRuleRequest, String key) IdempotentResponse
        +updateFeeRule(UUID adminId, UUID id, FeeRuleRequest, String key) IdempotentResponse
        +createLimitRule(UUID adminId, LimitRuleRequest, String key) IdempotentResponse
        +updateLimitRule(UUID adminId, UUID id, LimitRuleRequest, String key) IdempotentResponse
    }
    class FeeService {
        +@Tx quote(TransactionType, String currency, BigDecimal amount) Quote
        +requireExpected(BigDecimal expected, BigDecimal actual)
    }
    class FeeCalculator {
        +quote(List~Rule~, String type, String currency, BigDecimal amount, Instant at) Quote
    }
    class LimitService {
        +MANDATORY check(UUID userId, TransactionType, String currency, BigDecimal amount)
    }
    class FeeRule {
        <<entity>>
        FeeType feeType
        BigDecimal flatAmount
        BigDecimal percentRate
        BigDecimal minFee
        BigDecimal maxFee
    }
    class LimitRule {
        <<entity>>
        UUID userId
        String transactionType
        LimitType limitType
        BigDecimal maxAmount
        Integer maxCount
    }
    class AdminTransactionController {
        +search(...)
        +detail(UUID id)
        +stats(from, to)
        +reverse(UUID id, ReverseRequest)
    }
    class ReversalService {
        +@Tx reverse(UUID adminId, UUID originalId, String reason, String key) ReversalResult
    }
    class AdminTransactionQueryService {
        +search(TransactionSearchCriteria, int page, int size) PageResponse
        +detail(UUID transactionId) AdminTransactionDetail
        +@Tx stats(LocalDate from, LocalDate to) AdminStats
    }
    class TransactionQueryService {
        +@Tx history(UUID userId, int limit, String cursor, HistoryFilter) HistoryPage
        +@Tx detail(UUID userId, UUID transactionId) TransactionDetail
    }
    class FeeRuleRepository { <<repository>> }
    class LimitRuleRepository { <<repository>> }

    FeeQuoteController ..> FeeService
    AdminRuleController ..> AdminRuleService
    AdminRuleService ..> FeeRuleRepository
    AdminRuleService ..> LimitRuleRepository
    FeeService ..> FeeRuleRepository
    FeeService ..> FeeCalculator
    LimitService ..> LimitRuleRepository
    FeeRuleRepository --> FeeRule
    LimitRuleRepository --> LimitRule
    AdminTransactionController ..> ReversalService
    AdminTransactionController ..> AdminTransactionQueryService
```

`FeeCalculator` là lớp thuần (không Spring, không DB): dễ test và tính phí lại được bất cứ lúc nào. `ReversalService` dùng thêm `TransactionRepository`, `WalletService`, `LedgerService`, `TransactionEvents`, `IdempotencyService`, `AdminAuditService` (xem 2.1). `TransactionQueryService` và `AdminTransactionQueryService.stats` là **read model**: đọc bằng SQL native qua bảng của nhiều module; phía ghi vẫn giữ ranh giới.

### 2.8 Module `infrastructure` (a): idempotency, bảo mật, nhật ký admin

```mermaid
classDiagram
    class IdempotencyService {
        <<interface>>
        +MANDATORY claim(UUID userId, String key, String requestHash) Optional~StoredResponse~
        +MANDATORY complete(UUID userId, String key, UUID txId, int status, Object body)
        +MANDATORY execute(UUID userId, String key, String hash, int status, Supplier action) IdempotentResponse
    }
    class IdempotencyServiceImpl
    class IdempotencyKeyRepository {
        <<repository>>
        +insertIfAbsent(...) int
        +markCompleted(...) int
        +deleteExpiredBatch(int) int
    }
    class IdempotencyKey {
        <<entity>>
        String idempotencyKey
        String requestHash
        IdempotencyStatus status
        JsonNode responseBody
        Instant expiresAt
    }
    class IdempotentResult {
        <<interface>>
        +httpStatus() int
        +body() JsonNode
        +replayed() boolean
        +toResponseEntity() ResponseEntity
    }
    class IdempotentResponse { <<record>> }
    class StoredResponse { <<record>> }
    class RequestHasher {
        +sha256Hex(String payload) String
    }
    class IdempotencyKeyCleaner {
        +purgeExpired(int batch) int
    }
    class SecurityConfig
    class JwtAuthenticationFilter {
        #doFilterInternal(request, response, chain)
    }
    class JwtService {
        +issue(UUID userId, String role) IssuedToken
        +parse(String token) AuthenticatedUser
    }
    class AuthenticatedUser {
        <<record>>
        UUID userId
        String role
    }
    class AdminOnly {
        EXPRESSION$ : String
    }
    class AdminAuditService {
        +MANDATORY record(UUID adminId, String action, String targetType, UUID targetId, String reason, ...)
        +search(...) PageResponse
    }

    IdempotencyServiceImpl ..|> IdempotencyService
    IdempotencyServiceImpl ..> IdempotencyKeyRepository
    IdempotencyKeyRepository --> IdempotencyKey
    IdempotentResponse ..|> IdempotentResult
    IdempotencyService --> StoredResponse
    IdempotencyService --> IdempotentResponse
    IdempotencyKeyCleaner ..> IdempotencyKeyRepository
    SecurityConfig ..> JwtAuthenticationFilter
    JwtAuthenticationFilter ..> JwtService
    JwtService --> AuthenticatedUser
```

`AdminOnly.EXPRESSION` là `hasRole('ADMIN') and @adminAccess.isActiveAdmin(authentication)`: bean `AdminAccess` (module `auth`) được gọi **theo tên** trong biểu thức, nên `infrastructure` không phải import `auth`. `RequestHasher` được mọi module dùng để băm nội dung request cho idempotency.

### 2.9 Module `infrastructure` (b): outbox và giới hạn tần suất

```mermaid
classDiagram
    class OutboxService {
        <<interface>>
        +MANDATORY append(OutboxMessage) UUID
        +MANDATORY appendWebhook(UUID endpointId, OutboxMessage) UUID
    }
    class OutboxServiceImpl
    class OutboxMessage {
        <<record>>
        String aggregateType
        UUID aggregateId
        String eventType
        String routingKey
        JsonNode data
    }
    class OutboxEvent {
        <<entity>>
        OutboxDestination destination
        OutboxStatus status
        int attempts
        Instant nextAttemptAt
        String lastError
    }
    class OutboxEventRepository { <<repository>> }
    class OutboxJobs {
        <<job>>
        +relay()
        +recoverStuck()
        +cleanup()
    }
    class OutboxRelay {
        +relayBatch(int batchSize) int
        +recoverStuck(Duration timeout) int
        +backoff(int attempts, Duration base, Duration max, double random) Duration
    }
    class OutboxDeliveries {
        +claim(OutboxDestination, int batchSize) List~ClaimedEvent~
        +MANDATORY markDelivered(ClaimedEvent) boolean
        +MANDATORY markFailed(ClaimedEvent, int maxAttempts, Duration delay, String error) boolean
    }
    class OutboxPublisher {
        +publish(List~ClaimedEvent~, Duration confirmTimeout) List~Result~
    }
    class ClaimedEvent { <<record>> }
    class OutboxStatus {
        <<enum>>
        PENDING
        PROCESSING
        PUBLISHED
        FAILED
    }
    class OutboxDestination {
        <<enum>>
        RABBITMQ
        WEBHOOK
    }
    class FailureCounter {
        +attempt(String key, int limit, Duration window, Duration lock) Attempt
        +recordFailure(String key, int limit, Duration window, Duration lock) long
        +lockedFor(String key, int limit) Duration
        +reset(String key)
    }

    OutboxServiceImpl ..|> OutboxService
    OutboxService ..> OutboxMessage
    OutboxServiceImpl --> OutboxEvent : persist
    OutboxEventRepository --> OutboxEvent
    OutboxJobs ..> OutboxRelay
    OutboxRelay ..> OutboxEventRepository
    OutboxRelay ..> OutboxPublisher
    OutboxDeliveries ..> OutboxEventRepository
    OutboxDeliveries --> ClaimedEvent
    OutboxEvent --> OutboxStatus
    OutboxEvent --> OutboxDestination
```

`FailureCounter` (gói `infrastructure.ratelimit`) đứng riêng: nó dùng Redis với script Lua (INCR + PEXPIRE nguyên tử), và được `LoginAttemptGuard`, `PinAttemptGuard`, `OtpService` của module `auth` gọi.

### 2.10 Module `notification` và `webhook`

```mermaid
classDiagram
    class TransactionNotificationListener {
        +onTransactionEvent(Message, Channel)
        +recipientConsumer(UUID userId) String
    }
    class ProcessedEventStore {
        +isProcessed(String consumer, UUID eventId) boolean
        +markProcessed(String consumer, UUID eventId) boolean
    }
    class NotificationSender {
        +send(UUID userId, TransactionEvent, Direction)
    }
    class TransactionEvent {
        <<record>>
        UUID eventId
        UUID transactionId
        String transactionType
        List~Recipient~ recipients
    }
    class MerchantWebhookController
    class MerchantWebhookFacade {
        <<facade>>
        +create(UUID merchantId, String url, String key) IdempotentResponse
        +enable(UUID merchantId, UUID endpointId, String key) IdempotentResponse
    }
    class MerchantWebhookService {
        +@Tx create(UUID merchantId, URI url, String key) IdempotentResponse
        +@Tx rotateSecret(UUID merchantId, UUID endpointId, int graceHours, String key) IdempotentResponse
        +@Tx delete(UUID merchantId, UUID endpointId, String key) IdempotentResponse
    }
    class WebhookEventService {
        <<interface>>
        +MANDATORY enqueue(String eventType, String aggregateType, UUID aggregateId, Map dataByUser)
    }
    class WebhookEventServiceImpl
    class WebhookDispatcherJob {
        <<job>>
        +run()
    }
    class WebhookDispatcher {
        +dispatchBatch(int batchSize) int
    }
    class WebhookUrlGuard {
        +validateForRegistration(String url) URI
        +validateBeforeSend(String url) URI
    }
    class WebhookSecretCipher {
        +encrypt(String secret, UUID endpointId) String
        +decrypt(String stored, UUID endpointId) String
    }
    class WebhookSigner {
        +sign(String secret, long timestamp, String body) String
    }
    class WebhookEndpoint {
        <<entity>>
        String url
        String secretEncrypted
        boolean active
        int consecutiveFailures
    }
    class WebhookEndpointRepository { <<repository>> }
    class OutboxDeliveries

    TransactionNotificationListener ..> ProcessedEventStore
    TransactionNotificationListener ..> NotificationSender
    TransactionNotificationListener --> TransactionEvent : parse
    MerchantWebhookController ..> MerchantWebhookFacade
    MerchantWebhookController ..> MerchantWebhookService
    MerchantWebhookFacade ..> WebhookUrlGuard
    MerchantWebhookFacade ..> MerchantWebhookService
    MerchantWebhookService ..> WebhookSecretCipher
    WebhookEventServiceImpl ..|> WebhookEventService
    WebhookEventServiceImpl ..> WebhookEndpointRepository
    WebhookDispatcherJob ..> WebhookDispatcher
    WebhookDispatcher ..> OutboxDeliveries
    WebhookDispatcher ..> WebhookUrlGuard
    WebhookDispatcher ..> WebhookSecretCipher
    WebhookDispatcher ..> WebhookSigner
    WebhookEndpointRepository --> WebhookEndpoint
```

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
