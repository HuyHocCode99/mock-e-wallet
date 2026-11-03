/**
 * Token storage: sessionStorage (decision of Task 14).
 * - Survives F5, scoped to ONE tab, gone when the tab closes; not sent automatically (no CSRF).
 * - Limit: an XSS can read it and use it for at most 15 minutes (token lifetime, no refresh token).
 *   Mitigations: React escaping, no dangerouslySetInnerHTML, CSP at deploy time.
 *   Production-grade alternative: HttpOnly cookie through a BFF.
 */
const KEY = 'mw.admin.token'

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

export function saveToken(token: string): void {
  sessionStorage.setItem(KEY, token)
}

export function clearToken(): void {
  sessionStorage.removeItem(KEY)
}

/** The stored token, or null if absent or expired (an expired token is removed). */
export function getToken(): string | null {
  const token = sessionStorage.getItem(KEY)
  if (!token) return null
  const claims = decodeClaims(token)
  if (!claims || claims.exp * 1000 <= Date.now()) {
    clearToken()
    return null
  }
  return token
}

export function isAdminToken(token: string): boolean {
  return decodeClaims(token)?.role === 'ADMIN'
}

export function currentClaims(): TokenClaims | null {
  const token = getToken()
  return token ? decodeClaims(token) : null
}
