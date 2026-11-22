/**
 * DTOs mirroring the backend records (com.mockwallet.*.dto). Money is ALWAYS a string such as
 * "300.5000" (NUMERIC(19,4) serialized as text): never convert it to number for arithmetic,
 * use lib/money.ts.
 */
export type Money = string

/** Success envelope. "data" is omitted by the backend when null. */
export interface ApiResponse<T> {
  code: string
  message: string
  data?: T
}

/** Every error response (RFC 9457) + our extensions "code" and "errors". */
export interface ProblemDetail {
  type?: string
  title?: string
  status: number
  detail?: string
  instance?: string
  code: string
  errors?: Record<string, string>
}

export interface LoginResponse {
  accessToken: string
  tokenType: string
  expiresIn: number
  expiresAt: string
  refreshToken: string
  refreshExpiresAt: string
}

export interface PageResponse<T> {
  items: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export type Role = 'USER' | 'MERCHANT' | 'ADMIN'
export type UserStatus = 'ACTIVE' | 'LOCKED' | 'CLOSED'
export type WalletStatus = 'ACTIVE' | 'FROZEN' | 'CLOSED'
export type TransactionType = 'CASH_IN' | 'CASH_OUT' | 'TRANSFER' | 'REVERSAL'
export type TransactionStatus = 'PENDING' | 'COMPLETED' | 'FAILED' | 'REVERSED'

export interface AdminUserView {
  userId: string
  phone: string
  email: string | null
  fullName: string
  role: Role
  status: UserStatus
  createdAt: string
}

export interface WalletView {
  walletId: string
  currency: string
  balance: Money
  status: WalletStatus
  updatedAt: string
}

export interface AdminUserDetail {
  user: AdminUserView
  pinSet: boolean
  wallet: WalletView | null
}

export interface AdminWalletView {
  walletId: string
  userId: string | null
  walletType: 'USER' | 'SYSTEM'
  systemCode: string | null
  currency: string
  balance: Money
  status: WalletStatus
  updatedAt: string
}

export interface AdminTransactionView {
  transactionId: string
  type: TransactionType
  status: TransactionStatus
  amount: Money
  feeAmount: Money
  currency: string
  sourceWalletId: string | null
  destinationWalletId: string | null
  initiatedBy: string
  reversalOfId: string | null
  description: string | null
  createdAt: string
  completedAt: string | null
}

export interface LedgerLineView {
  walletId: string
  direction: 'DEBIT' | 'CREDIT'
  amount: Money
  balanceAfter: Money
}

export interface AdminTransactionDetail {
  transaction: AdminTransactionView
  ledger: LedgerLineView[]
  reversedByTransactionId: string | null
}

export interface ReversalResponse {
  reversalTransactionId: string
  originalTransactionId: string
  originalStatus: TransactionStatus
  amount: Money
  currency: string
  reason: string
  reversedBy: string
  reversedAt: string
}

export interface AdminStats {
  snapshotAt: string
  zone: string
  fromDate: string
  toDate: string
  users: { total: number; byStatus: Record<string, number> }
  wallets: {
    userWallets: number
    frozenWallets: number
    totalUserBalance: Money
    systemCashBalance: Money
    systemFeeBalance: Money
    sumOfAllWallets: Money
  }
  /** Sums over every ledger line in the same snapshot: double entry means they are equal. */
  ledger: { totalDebit: Money; totalCredit: Money }
  transactions: { type: TransactionType; status: TransactionStatus; count: number; amount: Money }[]
  daily: { day: string; transactionCount: number; completedVolume: Money }[]
}

export type ReconciliationCheck =
  | 'WALLET_BALANCE_MISMATCH'
  | 'SYSTEM_UNBALANCED'
  | 'TRANSACTION_UNBALANCED'
  | 'NEGATIVE_USER_BALANCE'
  | 'LAST_BALANCE_AFTER_MISMATCH'
  | 'TRANSACTION_TOTAL_MISMATCH'

export interface ReconciliationIssue {
  check: ReconciliationCheck
  subjectId: string | null
  expected: string | null
  actual: string | null
  detail: string
}

export interface ReconciliationReport {
  ok: boolean
  isolationLevel: string
  snapshotAt: string
  walletsChecked: number
  transactionsChecked: number
  ledgerEntriesChecked: number
  totalDebit: Money
  totalCredit: Money
  issues: ReconciliationIssue[]
}

// ---------------------------------------------------------------- fees and limits (Task 18)

export type FeeType = 'FLAT' | 'PERCENT' | 'FLAT_PLUS_PERCENT'
export type LimitType = 'PER_TRANSACTION' | 'DAILY' | 'MONTHLY'

export interface FeeRuleView {
  id: string
  transactionType: 'CASH_IN' | 'CASH_OUT' | 'TRANSFER'
  currency: string
  feeType: FeeType
  flatAmount: Money
  /** Fraction, e.g. "0.001000" = 0.1 %. */
  percentRate: Money
  minAmount: Money
  maxAmount: Money | null
  minFee: Money
  maxFee: Money | null
  active: boolean
  effectiveFrom: string
  effectiveTo: string | null
  updatedAt: string | null
}

/** Body of POST/PUT /api/v1/admin/fee-rules: a PUT replaces every field. */
export interface FeeRuleRequest {
  transactionType: string
  currency: string
  feeType: FeeType
  flatAmount: Money | null
  percentRate: Money | null
  minAmount: Money | null
  maxAmount: Money | null
  minFee: Money | null
  maxFee: Money | null
  active: boolean
  effectiveFrom: string | null
  effectiveTo: string | null
}

export interface LimitRuleView {
  id: string
  /** null = default rule for everyone */
  userId: string | null
  transactionType: 'CASH_IN' | 'CASH_OUT' | 'TRANSFER' | 'ALL'
  limitType: LimitType
  currency: string
  maxAmount: Money
  maxCount: number | null
  active: boolean
  updatedAt: string | null
}

export interface LimitRuleRequest {
  userId: string | null
  transactionType: string
  limitType: LimitType
  currency: string
  maxAmount: Money
  maxCount: number | null
  active: boolean
}

// ---------------------------------------------------------------- scheduled transfers (Task 19)

export type ScheduleStatus = 'ACTIVE' | 'PAUSED' | 'COMPLETED' | 'CANCELLED' | 'FAILED'

export interface AdminScheduleView {
  id: string
  userId: string
  ownerPhone: string | null
  scheduleType: 'ONCE' | 'RECURRING'
  status: ScheduleStatus
  receiverPhone: string | null
  amount: Money
  currency: string
  cron: string | null
  nextRunAt: string
  lastRunAt: string | null
  endAt: string | null
  runCount: number
  maxRuns: number | null
  consecutiveFailures: number
  lastError: string | null
  createdAt: string
}

// ---------------------------------------------------------------- admin audit log

export interface AdminAuditView {
  id: string
  adminId: string
  action: string
  targetType: string
  targetId: string | null
  reason: string | null
  /** Small object: ids, from/to statuses, rule values. Never balances or secrets. */
  details: Record<string, unknown> | null
  createdAt: string
}

// ---------------------------------------------------------------- transactional outbox (Task 16/17)

export type OutboxStatus = 'PENDING' | 'PROCESSING' | 'PUBLISHED' | 'FAILED'

/** Admin view of an outbox row: no payload, the ids, status and error are enough to act. */
export interface AdminOutboxView {
  id: string
  destination: 'RABBITMQ' | 'WEBHOOK'
  webhookEndpointId: string | null
  aggregateType: string
  aggregateId: string
  eventType: string
  routingKey: string
  status: OutboxStatus
  attempts: number
  nextAttemptAt: string
  publishedAt: string | null
  lastError: string | null
  createdAt: string
  updatedAt: string
}

/** {"PENDING": {"RABBITMQ": 3}, "FAILED": {"WEBHOOK": 1}}: statuses with no rows are absent. */
export type OutboxSummary = Record<string, Record<string, number>>

export interface RequeueAllResult { requeued: number; limit: number }
