import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Navigate, useLocation, useNavigate, useSearchParams } from 'react-router'
import { IconAlert, IconScale } from '../../components/icons'
import { ErrorBox } from '../../components/ui'
import { ApiError, api, logout } from '../../lib/apiClient'
import { isAdminSession, isAdminToken, saveSession } from '../../lib/auth'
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
      saveSession(data)
      if (!isAdminToken(data.accessToken)) {
        setNotAdmin(true) // valid user, but not an admin: revoke the refresh token just issued
        void logout()
        return
      }
      navigate(from, { replace: true })
    },
  })

  if (isAdminSession()) return <Navigate to="/" replace />

  function submit(e: FormEvent) {
    e.preventDefault()
    setNotAdmin(false)
    login.mutate()
  }

  const rateLimited = login.error instanceof ApiError && login.error.status === 429
  return (
    <main className="flex min-h-screen items-center justify-center px-4 py-10">
      <div className="w-full max-w-sm">
        <div className="mb-8 flex items-center gap-3">
          <span className="grid size-10 place-items-center rounded-sm bg-accent-soft text-accent"><IconScale className="size-6" /></span>
          <p className="leading-tight">
            <span className="block text-heading font-semibold">Mock E-Wallet</span>
            <span className="block text-label text-fg-3">Quản trị sổ cái</span>
          </p>
        </div>
        <form onSubmit={submit} className="rounded-md border border-line bg-surface p-6">
          <h1 className="text-title font-semibold">Đăng nhập</h1>
          <p className="mb-6 mt-1.5 text-fg-2">Chỉ tài khoản quản trị viên đăng nhập được. Mọi thao tác ghi được lưu vào nhật ký admin.</p>
          {params.get('expired') && !login.isPending && !login.error && (
            <p role="status" className="mb-4 flex gap-2 rounded-sm border border-warn/50 bg-warn-soft p-3 text-fg">
              <IconAlert className="mt-px size-5 shrink-0 text-warn" />Phiên đăng nhập đã hết hạn. Đăng nhập lại để tiếp tục.
            </p>
          )}
          <label className="field-label" htmlFor="phone">Số điện thoại</label>
          <input id="phone" className="input mb-4 h-10" autoComplete="username" inputMode="tel" value={phone}
            onChange={e => setPhone(e.target.value)} placeholder="0912345678" required />
          <label className="field-label" htmlFor="password">Mật khẩu</label>
          <input id="password" type="password" className="input mb-6 h-10" autoComplete="current-password" value={password}
            onChange={e => setPassword(e.target.value)} required />
          <button type="submit" className="btn btn-primary h-10 w-full" disabled={login.isPending}>
            {login.isPending && <span className="size-4 animate-spin rounded-full border-2 border-current/30 border-t-current" />}
            {login.isPending ? 'Đang đăng nhập…' : 'Đăng nhập'}
          </button>
          {notAdmin && (
            <p role="alert" className="mt-4 rounded-sm border border-danger/50 bg-danger-soft p-3 text-fg">
              Tài khoản này không có quyền quản trị. Đăng nhập bằng tài khoản quản trị viên.
            </p>
          )}
          {rateLimited && (
            <p role="alert" className="mt-4 rounded-sm border border-danger/50 bg-danger-soft p-3 text-fg">
              Sai mật khẩu quá nhiều lần. Thử lại sau {(login.error as ApiError).retryAfter ?? '?'} giây.
            </p>
          )}
          {!rateLimited && <ErrorBox error={login.error} />}
        </form>
        <p className="mt-6 text-small text-fg-3">Đồ án học tập, không xử lý tiền thật.</p>
      </div>
    </main>
  )
}
