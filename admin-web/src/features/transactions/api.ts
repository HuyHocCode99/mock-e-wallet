import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import { compareMoney, sumMoney } from '../../lib/money'
import type { AdminTransactionDetail, AdminTransactionView, PageResponse, ReversalResponse } from '../../lib/types'

/** All values are sent as query parameters and bound server-side (JPA Specification). */
export interface TransactionFilters {
  from?: string; to?: string; type?: string; status?: string; walletId?: string
  minAmount?: string; maxAmount?: string; page: number
}

/**
 * The admin search API is page-based (it returns totals for the table); the user-facing history
 * (/api/v1/wallet/transactions) is cursor-based.
 */
export function useTransactions(f: TransactionFilters, enabled = true) {
  return useQuery({
    enabled,
    queryKey: ['admin', 'transactions', f],
    queryFn: () => api<PageResponse<AdminTransactionView>>('/api/v1/admin/transactions', { query: { ...f, size: 20 } }),
    placeholderData: keepPreviousData,
  })
}

/**
 * What a transaction did to one wallet's balance, as the ledger books it. The debited side pays the fee
 * on top of the amount (DEBIT amount + fee); a REVERSAL swaps source and destination and refunds the fee,
 * so there the destination gets amount + fee back. The other side always moves by the amount alone.
 */
export function walletChange(t: AdminTransactionView, walletId: string): { out: boolean; amount: string; fee: string | null } {
  const out = t.sourceWalletId === walletId
  const withFee = compareMoney(t.feeAmount, '0') > 0 && (t.type === 'REVERSAL' ? !out : out)
  return { out, amount: withFee ? sumMoney([t.amount, t.feeAmount]) : t.amount, fee: withFee ? t.feeAmount : null }
}

export function useTransaction(id: string) {
  return useQuery({
    queryKey: ['admin', 'transaction', id],
    queryFn: () => api<AdminTransactionDetail>(`/api/v1/admin/transactions/${encodeURIComponent(id)}`),
  })
}

export function useReverse() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { transactionId: string; reason: string; idempotencyKey: string }) =>
      api<ReversalResponse>(`/api/v1/admin/transactions/${encodeURIComponent(v.transactionId)}/reverse`, {
        method: 'POST', body: { reason: v.reason }, idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}
