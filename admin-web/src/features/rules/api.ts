import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import type { FeeRuleRequest, FeeRuleView, LimitRuleRequest, LimitRuleView } from '../../lib/types'

export function useFeeRules() {
  return useQuery({
    queryKey: ['admin', 'fee-rules'],
    queryFn: () => api<FeeRuleView[]>('/api/v1/admin/fee-rules'),
  })
}

/** userId empty = the default rules (for everyone). */
export function useLimitRules(userId: string) {
  return useQuery({
    queryKey: ['admin', 'limit-rules', userId],
    queryFn: () => api<LimitRuleView[]>('/api/v1/admin/limit-rules', { query: { userId } }),
  })
}

/** Create (no id) or replace (PUT, every field). Rules are never deleted: set active = false. */
export function useSaveFeeRule() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { id?: string; body: FeeRuleRequest; idempotencyKey: string }) =>
      api<FeeRuleView>(v.id ? `/api/v1/admin/fee-rules/${encodeURIComponent(v.id)}` : '/api/v1/admin/fee-rules', {
        method: v.id ? 'PUT' : 'POST', body: v.body, idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}

export function useSaveLimitRule() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { id?: string; body: LimitRuleRequest; idempotencyKey: string }) =>
      api<LimitRuleView>(v.id ? `/api/v1/admin/limit-rules/${encodeURIComponent(v.id)}` : '/api/v1/admin/limit-rules', {
        method: v.id ? 'PUT' : 'POST', body: v.body, idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}
