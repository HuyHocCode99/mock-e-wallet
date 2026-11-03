import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import type { AdminUserDetail, AdminUserView, AdminWalletView, PageResponse, UserStatus } from '../../lib/types'

export interface UserFilters { phone: string; status: UserStatus | ''; page: number }

export function useUsers(f: UserFilters) {
  return useQuery({
    queryKey: ['admin', 'users', f],
    queryFn: () => api<PageResponse<AdminUserView>>('/api/v1/admin/users', {
      query: { phone: f.phone.trim(), status: f.status, page: f.page, size: 20 },
    }),
    placeholderData: keepPreviousData,
  })
}

export function useUser(id: string) {
  return useQuery({
    queryKey: ['admin', 'user', id],
    queryFn: () => api<AdminUserDetail>(`/api/v1/admin/users/${encodeURIComponent(id)}`),
  })
}

/** lock / unlock. The idempotency key comes from the caller (created once when the dialog opens). */
export function useSetUserStatus() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { userId: string; action: 'lock' | 'unlock'; idempotencyKey: string }) =>
      api<AdminUserView>(`/api/v1/admin/users/${encodeURIComponent(v.userId)}/${v.action}`, {
        method: 'POST', idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}

export function useSetWalletStatus() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { walletId: string; action: 'freeze' | 'unfreeze'; idempotencyKey: string }) =>
      api<AdminWalletView>(`/api/v1/admin/wallets/${encodeURIComponent(v.walletId)}/${v.action}`, {
        method: 'POST', idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}
