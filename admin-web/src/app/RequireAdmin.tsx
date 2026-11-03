import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router'
import { getToken, isAdminToken } from '../lib/auth'

/**
 * Client-side gate: UX only. The real protection is on the backend (URL rule + hasRole +
 * ADMIN/ACTIVE re-checked in the database). A forged token here would just get 401/403.
 */
export function RequireAdmin({ children }: { children: ReactNode }) {
  const location = useLocation()
  const token = getToken()
  if (!token || !isAdminToken(token)) {
    return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />
  }
  return children
}
