import { useQuery } from '@tanstack/react-query'
import { api } from '../../lib/apiClient'
import type { AdminWalletView } from '../../lib/types'

export function useWallet(id: string) {
  return useQuery({
    queryKey: ['admin', 'wallet', id],
    queryFn: () => api<AdminWalletView>(`/api/v1/admin/wallets/${encodeURIComponent(id)}`),
  })
}
