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
  issues: ReconciliationIssue[]
}
