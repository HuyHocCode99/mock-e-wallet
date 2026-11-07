import type { LoginResponse } from './types'

/**
 * Session storage: sessionStorage (decision of Task 14), now holding access + refresh token.
 * - Survives F5, scoped to ONE tab, gone when the tab closes; not sent automatically (no CSRF).
 * - Limit: an XSS can read both tokens. The refresh token outlives the 15-minute access token, but
 *   it is single-use: if a thief uses it, the next refresh from this tab presents a rotated token and
 *   the backend revokes the whole family. "Đăng xuất" revokes it server-side.
 *   Mitigations: React escaping, no dangerouslySetInnerHTML, CSP at deploy time.
 *   Production-grade alternative: HttpOnly cookie through a BFF.
 * - "Duplicate tab" copies sessionStorage: both tabs then share one refresh token, and the second one
 *   to refresh looks like a reuse, so both tabs must log in again. Open the admin in a fresh tab instead.
 */
const ACCESS = 'mw.admin.token'
const REFRESH = 'mw.admin.refresh'
const REFRESH_EXP = 'mw.admin.refreshExp'

export interface TokenClaims {
  sub: string
  role: string
  exp: number
}

/** Reads the JWT payload. NOT a verification (only the server can verify): UX only. */
export function decodeClaims(token: string): TokenClaims | null {
  try {
    const part = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/')
    const json = atob(part.padEnd(part.length + ((4 - (part.length % 4)) % 4), '='))
    return JSON.parse(json) as TokenClaims
  } catch {
    return null
  }
}

export function saveSession(session: LoginResponse): void {
  sessionStorage.setItem(ACCESS, session.accessToken)
  sessionStorage.setItem(REFRESH, session.refreshToken)
  sessionStorage.setItem(REFRESH_EXP, session.refreshExpiresAt)
}

export function clearSession(): void {
  sessionStorage.removeItem(ACCESS)
  sessionStorage.removeItem(REFRESH)
  sessionStorage.removeItem(REFRESH_EXP)
}

/** The access token if it is still valid for at least `marginSeconds`, else null (kept for refresh). */
export function getToken(marginSeconds = 0): string | null {
  const token = sessionStorage.getItem(ACCESS)
  const claims = token ? decodeClaims(token) : null
  if (!token || !claims || claims.exp * 1000 <= Date.now() + marginSeconds * 1000) return null
  return token
}

/** The refresh token, or null if absent or past its expiry (then the whole session is dropped). */
export function getRefreshToken(): string | null {
  const token = sessionStorage.getItem(REFRESH)
  const exp = Date.parse(sessionStorage.getItem(REFRESH_EXP) ?? '')
  if (!token) return null
  if (!Number.isFinite(exp) || exp <= Date.now()) {
    clearSession()
    return null
  }
  return token
}

/** Logged in = a valid access token, or a refresh token that can get one. */
export function hasSession(): boolean {
  return getToken() !== null || getRefreshToken() !== null
}

export function isAdminToken(token: string | null): boolean {
  return token !== null && decodeClaims(token)?.role === 'ADMIN'
}

/** Claims of the stored access token, even if it has expired (for display and the UX role gate). */
export function currentClaims(): TokenClaims | null {
  const token = sessionStorage.getItem(ACCESS)
  return token ? decodeClaims(token) : null
}

/** UX gate only (the backend re-checks ADMIN + ACTIVE in the database on every admin call). */
export function isAdminSession(): boolean {
  return hasSession() && currentClaims()?.role === 'ADMIN'
}
