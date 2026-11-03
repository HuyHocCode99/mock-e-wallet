import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Navigate, useLocation, useNavigate, useSearchParams } from 'react-router'
import { ErrorBox } from '../../components/ui'
import { ApiError, api } from '../../lib/apiClient'
import { getToken, isAdminToken, saveToken } from '../../lib/auth'
import type { LoginResponse } from '../../lib/types'

export function LoginPage() {
  const navigate = useNavigate()
  const location = useLocation()
  const [params] = useSearchParams()
  const [phone, setPhone] = useState('')
  const [password, setPassword] = useState('')
  const [notAdmin, setNotAdmin] = useState(false)
  const from = (location.state as { from?: string } | null)?.from ?? '/'

  const login = useMutation({
    mutationFn: () => api<LoginResponse>('/api/v1/auth/login', { method: 'POST', body: { phone, password }, auth: false }),
    onSuccess: data => {
      if (!isAdminToken(data.accessToken)) {
        setNotAdmin(true) // valid user, but not an admin: do not keep the token
        return
      }
      saveToken(data.accessToken)
      navigate(from, { replace: true })
    },
  })

  const existing = getToken()
  if (existing && isAdminToken(existing)) return <Navigate to="/" replace />

  function submit(e: FormEvent) {
    e.preventDefault()
    setNotAdmin(false)
    login.mutate()
  }

  const rateLimited = login.error instanceof ApiError && login.error.status === 429
  return (
    <div className="flex min-h-screen items-center justify-center bg-slate-100 p-4">
      <form onSubmit={submit} className="w-full max-w-sm rounded-lg bg-white p-6 shadow">
        <h1 className="mb-1 text-xl font-semibold">Mock E-Wallet Admin</h1>
        <p className="mb-5 text-sm text-slate-500">Đăng nhập bằng tài khoản quản trị</p>
        {params.get('expired') && !login.isPending && !login.error && (
          <p className="mb-3 rounded bg-amber-50 p-2 text-sm text-amber-800">Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại.</p>
        )}
        <label className="field-label" htmlFor="phone">Số điện thoại</label>
        <input id="phone" className="input mb-3" autoComplete="username" value={phone} onChange={e => setPhone(e.target.value)} placeholder="0912345678" required />
        <label className="field-label" htmlFor="password">Mật khẩu</label>
        <input id="password" type="password" className="input mb-4" autoComplete="current-password" value={password} onChange={e => setPassword(e.target.value)} required />
        <button type="submit" className="btn btn-primary w-full" disabled={login.isPending}>
          {login.isPending ? 'Đang đăng nhập…' : 'Đăng nhập'}
        </button>
        {notAdmin && <p role="alert" className="mt-3 rounded bg-red-50 p-2 text-sm text-red-800">Tài khoản này không có quyền quản trị.</p>}
        {rateLimited && <p className="mt-3 text-sm text-red-700">Sai quá nhiều lần. Thử lại sau {(login.error as ApiError).retryAfter ?? '?'} giây.</p>}
        {!rateLimited && <ErrorBox error={login.error} />}
      </form>
    </div>
  )
}
