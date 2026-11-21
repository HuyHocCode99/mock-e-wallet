import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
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
