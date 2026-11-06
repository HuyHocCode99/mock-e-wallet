import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import type { AdminScheduleView, PageResponse, ScheduleStatus } from '../../lib/types'

export interface ScheduleFilters { userId: string; status: ScheduleStatus | ''; page: number }

export function useSchedules(f: ScheduleFilters) {
  return useQuery({
    queryKey: ['admin', 'schedules', f],
    queryFn: () => api<PageResponse<AdminScheduleView>>('/api/v1/admin/scheduled-transfers', {
      query: { userId: f.userId.trim(), status: f.status, page: f.page, size: 20 },
    }),
    placeholderData: keepPreviousData,
  })
}

/** Admin cancel (e.g. fraud). Pausing/resuming stays the owner's choice, in the app. */
export function useCancelSchedule() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { id: string; reason: string; idempotencyKey: string }) =>
      api<AdminScheduleView>(`/api/v1/admin/scheduled-transfers/${encodeURIComponent(v.id)}/cancel`, {
        method: 'POST', body: v.reason.trim() ? { reason: v.reason.trim() } : undefined, idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}
