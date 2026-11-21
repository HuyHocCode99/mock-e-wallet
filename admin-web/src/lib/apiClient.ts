import { clearSession, getRefreshToken, getToken, isAdminToken, saveSession } from './auth'
import type { ApiResponse, LoginResponse, ProblemDetail } from './types'

/** Fail fast: a build without VITE_API_URL is unusable. */
const BASE = (import.meta.env.VITE_API_URL ?? '').replace(/\/+$/, '')
if (!BASE) {
  throw new Error('VITE_API_URL is not set (copy admin-web/.env.example to .env.local)')
}

/** Error carrying the backend ProblemDetail; retryAfter (seconds) is set on 429/503. */
export class ApiError extends Error {
  readonly problem: ProblemDetail
  readonly retryAfter?: number

  constructor(problem: ProblemDetail, retryAfter?: number) {
    super(problem.detail ?? problem.title ?? problem.code)
    this.name = 'ApiError'
    this.problem = problem
    this.retryAfter = retryAfter
  }

  get status(): number {
    return this.problem.status
  }

  get code(): string {
    return this.problem.code
  }
}

export interface ApiOptions {
  method?: 'GET' | 'POST' | 'PUT'
  body?: unknown
  /** Query parameters; empty values are skipped, values are URL-encoded ("+" becomes %2B). */
  query?: Record<string, string | number | null | undefined>
  /** Sent as X-Idempotency-Key. Generate it ONCE per user action, reuse it on retries. */
  idempotencyKey?: string
  /** false for public endpoints (login): no token, and a 401 does not redirect. */
  auth?: boolean
}

function isProblem(value: unknown): value is ProblemDetail {
  return typeof value === 'object' && value !== null && 'status' in value && 'code' in value
}

/**
 * Deadlines (review F05): without them a connection the server never answers keeps a dialog
 * spinning forever, and a hung /refresh holds every request waiting on the single flight.
 */
const REQUEST_TIMEOUT_MS = 20_000
const REFRESH_TIMEOUT_MS = 10_000
const LOGOUT_TIMEOUT_MS = 5_000

const isTimeout = (e: unknown) => e instanceof DOMException && e.name === 'TimeoutError'

type RefreshResult = 'ok' | 'rejected' | 'network'
let refreshing: Promise<RefreshResult> | null = null

/**
 * Single-flight: when N requests hit an expired token at once, only ONE /refresh is sent and the
 * others wait for it. Sending N refreshes with the same single-use token would make every one but
 * the first look like a reuse.
 */
export function refreshSession(): Promise<RefreshResult> {
  refreshing ??= doRefresh().finally(() => {
    refreshing = null
  })
  return refreshing
}

async function doRefresh(): Promise<RefreshResult> {
  const refreshToken = getRefreshToken()
  if (!refreshToken) return 'rejected'
  let res: Response
  try {
    res = await fetch(BASE + '/api/v1/auth/refresh', {
      method: 'POST',
      headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
      signal: AbortSignal.timeout(REFRESH_TIMEOUT_MS),
    })
  } catch {
    return 'network' // offline or timed out: the token may still be valid, keep the session
  }
  if (!res.ok) {
    // 401 = revoked/expired/reused: log in again. Other statuses (429, 5xx) keep the session.
    if (res.status === 401) clearSession()
    return res.status === 401 ? 'rejected' : 'network'
  }
  let session: LoginResponse | undefined
  try {
    session = ((await res.json()) as ApiResponse<LoginResponse>).data
  } catch {
    return 'network' // body cut off (timeout): we do not know the new token, try again later
  }
  if (!session || !isAdminToken(session.accessToken)) {
    clearSession() // the role is read from the database on refresh: no longer an admin
    return 'rejected'
  }
  saveSession(session)
  return 'ok'
}

function toLogin(): void {
  clearSession()
  if (window.location.pathname !== '/login') window.location.assign('/login?expired=1')
}

/** The single entry point to the backend. Returns ApiResponse.data, throws ApiError otherwise. */
export async function api<T>(path: string, opts: ApiOptions = {}): Promise<T> {
  const useAuth = opts.auth !== false
  // Refresh BEFORE sending when the access token is (almost) expired: saves a certain 401 round trip.
  if (useAuth && getToken(30) === null && getRefreshToken() !== null) {
    const refreshed = await refreshSession()
    if (refreshed === 'rejected') {
      toLogin() // the server refused the refresh token: the session is really over
      throw new ApiError({ status: 401, code: 'REFRESH_TOKEN_INVALID', detail: 'Phiên đăng nhập đã hết hạn' })
    }
    // 'network' (offline, 429, 5xx): keep the session. An access token still inside the 30 s margin
    // is sent as is; an expired one is not sent at all (a request without a token would get a 401
    // and log the user out although the refresh token is still valid).
    if (refreshed === 'network' && getToken() === null) {
      throw new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: 'Không làm mới được phiên đăng nhập, thử lại sau' })
    }
  }
  let res = await send(path, opts, useAuth)
  // Clock skew or a token that expired in flight: refresh once and retry once. A write retried this
  // way carries the same X-Idempotency-Key and body; the first attempt never reached the controller.
  if (res.status === 401 && useAuth && (await peekCode(res)) === 'TOKEN_EXPIRED') {
    const refreshed = await refreshSession()
    if (refreshed === 'network') {
      throw new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: 'Không làm mới được phiên đăng nhập, thử lại sau' })
    }
    if (refreshed === 'ok') res = await send(path, opts, useAuth)
  }

  // Read the body once as text: success and error bodies are both JSON (or empty).
  let text: string
  try {
    text = await res.text()
  } catch (e) {
    throw transportError(e) // the deadline also covers reading the body
  }
  let parsed: unknown
  try {
    parsed = text ? JSON.parse(text) : undefined
  } catch {
    parsed = undefined
  }

  if (res.ok) {
    return (parsed as ApiResponse<T> | undefined)?.data as T
  }

  const problem: ProblemDetail = isProblem(parsed)
    ? parsed
    : { status: res.status, code: `HTTP_${res.status}`, detail: res.statusText || 'Yêu cầu thất bại' }

  // 401 = no valid session left (refresh failed too): back to login. 403 is NOT a logout:
  // the session is fine, the action is not allowed.
  if (res.status === 401 && useAuth) toLogin()
  const retryAfter = res.headers.get('Retry-After')
  throw new ApiError(problem, retryAfter ? Number.parseInt(retryAfter, 10) : undefined)
}

async function send(path: string, opts: ApiOptions, useAuth: boolean): Promise<Response> {
  const url = new URL(BASE + path)
  for (const [k, v] of Object.entries(opts.query ?? {})) {
    if (v !== undefined && v !== null && v !== '') url.searchParams.set(k, String(v))
  }

  const headers: Record<string, string> = { Accept: 'application/json' }
  if (opts.body !== undefined) headers['Content-Type'] = 'application/json'
  const token = useAuth ? getToken() : null
  if (token) headers.Authorization = `Bearer ${token}`
  if (opts.idempotencyKey) headers['X-Idempotency-Key'] = opts.idempotencyKey

  try {
    return await fetch(url, {
      method: opts.method ?? 'GET',
      headers,
      body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    })
  } catch (e) {
    throw transportError(e)
  }
}

/**
 * A timeout does not prove the server did nothing: a write may have committed. The dialogs keep their
 * idempotency key, so "try again" either replays the stored result or runs the action once.
 */
function transportError(e: unknown): ApiError {
  return isTimeout(e)
    ? new ApiError({ status: 0, code: 'TIMEOUT', detail: 'Máy chủ không phản hồi kịp. Thử lại: thao tác sẽ không bị thực hiện hai lần.' })
    : new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: 'Không kết nối được tới máy chủ API' })
}

/** Reads the error code without consuming the body (the caller still reads it). */
async function peekCode(res: Response): Promise<string | undefined> {
  try {
    const body: unknown = await res.clone().json()
    return isProblem(body) ? body.code : undefined
  } catch {
    return undefined
  }
}

/** Revokes this tab's refresh token on the server (best effort), then forgets the session locally. */
export async function logout(): Promise<void> {
  const refreshToken = getRefreshToken()
  clearSession()
  if (!refreshToken) return
  try {
    await fetch(BASE + '/api/v1/auth/logout', {
      method: 'POST',
      headers: { Accept: 'application/json', 'Content-Type': 'application/json' },
      body: JSON.stringify({ refreshToken }),
      signal: AbortSignal.timeout(LOGOUT_TIMEOUT_MS),
    })
  } catch {
    // Offline: the token still expires on its own; nothing else to do.
  }
}

export function newIdempotencyKey(): string {
  return crypto.randomUUID()
}
