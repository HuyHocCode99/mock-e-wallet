import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import type { AdminOutboxView, OutboxStatus, OutboxSummary, PageResponse, RequeueAllResult } from '../../lib/types'

/** Cheap GROUP BY on the server: polled for the sidebar badge (failed events need a human). */
export function useOutboxSummary(poll = false) {
  return useQuery({
    queryKey: ['admin', 'outbox', 'summary'],
    queryFn: () => api<OutboxSummary>('/api/v1/admin/outbox/summary'),
    refetchInterval: poll ? 60_000 : false,
  })
}

export function countOf(summary: OutboxSummary | undefined, status: OutboxStatus): number {
  return Object.values(summary?.[status] ?? {}).reduce((n, v) => n + v, 0)
}

export function useOutbox(status: OutboxStatus, page: number) {
  return useQuery({
    queryKey: ['admin', 'outbox', 'list', status, page],
    queryFn: () => api<PageResponse<AdminOutboxView>>('/api/v1/admin/outbox', { query: { status, page, size: 20 } }),
    placeholderData: keepPreviousData,
  })
}

/** FAILED -> PENDING with attempts = 0. Only FAILED rows can be requeued (409 otherwise). */
export function useRequeue() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { id: string; idempotencyKey: string }) =>
      api<AdminOutboxView>(`/api/v1/admin/outbox/${encodeURIComponent(v.id)}/requeue`, { method: 'POST', idempotencyKey: v.idempotencyKey }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}

export function useRequeueAllFailed() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { idempotencyKey: string }) =>
      api<RequeueAllResult>('/api/v1/admin/outbox/requeue-failed', { method: 'POST', idempotencyKey: v.idempotencyKey }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}
