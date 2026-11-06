import { clearToken, getToken } from './auth'
import type { ApiResponse, ProblemDetail } from './types'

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

/** The single entry point to the backend. Returns ApiResponse.data, throws ApiError otherwise. */
export async function api<T>(path: string, opts: ApiOptions = {}): Promise<T> {
  const url = new URL(BASE + path)
  for (const [k, v] of Object.entries(opts.query ?? {})) {
    if (v !== undefined && v !== null && v !== '') url.searchParams.set(k, String(v))
  }

  const headers: Record<string, string> = { Accept: 'application/json' }
  if (opts.body !== undefined) headers['Content-Type'] = 'application/json'
  const useAuth = opts.auth !== false
  const token = useAuth ? getToken() : null
  if (token) headers.Authorization = `Bearer ${token}`
  if (opts.idempotencyKey) headers['X-Idempotency-Key'] = opts.idempotencyKey

  let res: Response
  try {
    res = await fetch(url, {
      method: opts.method ?? 'GET',
      headers,
      body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
    })
  } catch {
    throw new ApiError({ status: 0, code: 'NETWORK_ERROR', detail: 'Không kết nối được tới máy chủ API' })
  }

  // Read the body once as text: success and error bodies are both JSON (or empty).
  const text = await res.text()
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

  // 401 = no valid session (expired/forged token): back to login. 403 is NOT a logout:
  // the session is fine, the action is not allowed.
  if (res.status === 401 && useAuth) {
    clearToken()
    if (window.location.pathname !== '/login') window.location.assign('/login?expired=1')
  }
  const retryAfter = res.headers.get('Retry-After')
  throw new ApiError(problem, retryAfter ? Number.parseInt(retryAfter, 10) : undefined)
}

export function newIdempotencyKey(): string {
  return crypto.randomUUID()
}
