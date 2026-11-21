import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import type { AdminUserDetail, AdminUserView, AdminWalletView, PageResponse, Role, UserStatus } from '../../lib/types'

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

/** Optional "why", kept in the admin audit log. Empty -> no body. */
function reasonBody(reason: string | undefined) {
  const r = reason?.trim()
  return r ? { reason: r } : undefined
}

/** lock / unlock. The idempotency key comes from the caller (created once when the dialog opens). */
export function useSetUserStatus() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { userId: string; action: 'lock' | 'unlock'; reason?: string; idempotencyKey: string }) =>
      api<AdminUserView>(`/api/v1/admin/users/${encodeURIComponent(v.userId)}/${v.action}`, {
        method: 'POST', body: reasonBody(v.reason), idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}

export function useSetWalletStatus() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { walletId: string; action: 'freeze' | 'unfreeze'; reason?: string; idempotencyKey: string }) =>
      api<AdminWalletView>(`/api/v1/admin/wallets/${encodeURIComponent(v.walletId)}/${v.action}`, {
        method: 'POST', body: reasonBody(v.reason), idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}

/** USER <-> MERCHANT only: the API never grants ADMIN. reason is optional and goes to the audit log. */
export function useChangeRole() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (v: { userId: string; role: Exclude<Role, 'ADMIN'>; reason?: string; idempotencyKey: string }) =>
      api<AdminUserView>(`/api/v1/admin/users/${encodeURIComponent(v.userId)}/role`, {
        method: 'POST', body: { role: v.role, ...reasonBody(v.reason) }, idempotencyKey: v.idempotencyKey,
      }),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['admin'] }),
  })
}
