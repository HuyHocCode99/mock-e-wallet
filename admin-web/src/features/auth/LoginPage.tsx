import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Navigate, useLocation, useNavigate, useSearchParams } from 'react-router'
import { IconAlert, IconShieldCheck, IconTransfer, IconWallet, IconClipboard } from '../../components/icons'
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
  const highlights = [
    { icon: IconTransfer, title: 'Kế toán kép', text: 'Mọi thay đổi số dư đều có bút toán Nợ/Có cân bằng.' },
    { icon: IconShieldCheck, title: 'Đối soát mỗi đêm', text: 'Sáu kiểm tra trên toàn bộ sổ cái, xem lại bất kỳ lúc nào.' },
    { icon: IconClipboard, title: 'Nhật ký bất biến', text: 'Mọi thao tác của admin được ghi lại, không sửa, không xóa.' },
  ]
  return (
    <div className="grid min-h-screen lg:grid-cols-2">
      <aside className="relative hidden overflow-hidden bg-slate-900 p-12 text-white lg:flex lg:flex-col lg:justify-between">
        <div className="absolute -right-24 -top-24 size-96 rounded-full bg-brand-600/30 blur-3xl" />
        <div className="absolute -bottom-32 -left-16 size-96 rounded-full bg-brand-500/20 blur-3xl" />
        <div className="relative flex items-center gap-3">
          <span className="grid size-10 place-items-center rounded-xl bg-gradient-to-br from-brand-500 to-brand-700"><IconWallet /></span>
          <span className="text-lg font-semibold">Mock E-Wallet</span>
        </div>
        <div className="relative max-w-md">
          <h2 className="text-3xl font-semibold leading-tight">Quản trị ví điện tử với tiền luôn khớp đến từng đồng.</h2>
          <ul className="mt-8 space-y-5">
            {highlights.map(({ icon: Icon, title, text }) => (
              <li key={title} className="flex gap-3">
                <span className="grid size-9 shrink-0 place-items-center rounded-lg bg-white/10 text-brand-100"><Icon className="size-5" /></span>
                <span><span className="block font-medium">{title}</span><span className="text-sm text-slate-400">{text}</span></span>
              </li>
            ))}
          </ul>
        </div>
        <p className="relative text-xs text-slate-500">Đồ án học tập: không xử lý tiền thật.</p>
      </aside>

      <main className="flex items-center justify-center bg-slate-50 p-6">
        <form onSubmit={submit} className="w-full max-w-sm">
          <div className="mb-8 flex items-center gap-3 lg:hidden">
            <span className="grid size-10 place-items-center rounded-xl bg-brand-600 text-white"><IconWallet /></span>
            <span className="text-lg font-semibold">Mock E-Wallet</span>
          </div>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">Đăng nhập quản trị</h1>
          <p className="mb-6 mt-1 text-sm text-slate-500">Chỉ tài khoản có vai trò ADMIN mới vào được.</p>
          {params.get('expired') && !login.isPending && !login.error && (
            <p className="mb-4 flex gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-900">
              <IconAlert className="size-5 shrink-0 text-amber-600" />Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại.
            </p>
          )}
          <label className="field-label" htmlFor="phone">Số điện thoại</label>
          <input id="phone" className="input mb-4 py-2" autoComplete="username" value={phone} onChange={e => setPhone(e.target.value)} placeholder="0912345678" required />
          <label className="field-label" htmlFor="password">Mật khẩu</label>
          <input id="password" type="password" className="input mb-6 py-2" autoComplete="current-password" value={password} onChange={e => setPassword(e.target.value)} required />
          <button type="submit" className="btn btn-primary w-full py-2.5" disabled={login.isPending}>
            {login.isPending && <span className="size-4 animate-spin rounded-full border-2 border-white/40 border-t-white" />}
            {login.isPending ? 'Đang đăng nhập…' : 'Đăng nhập'}
          </button>
          {notAdmin && <p role="alert" className="mt-4 rounded-lg border border-rose-200 bg-rose-50 p-3 text-sm text-rose-800">Tài khoản này không có quyền quản trị.</p>}
          {rateLimited && <p className="mt-4 text-sm text-rose-700">Sai quá nhiều lần. Thử lại sau {(login.error as ApiError).retryAfter ?? '?'} giây.</p>}
          {!rateLimited && <ErrorBox error={login.error} />}
        </form>
      </main>
    </div>
  )
}
