import { useMutation } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Navigate, useLocation, useNavigate, useSearchParams } from 'react-router'
import { IconAlert, IconLedger } from '../../components/icons'
import { ErrorBox } from '../../components/ui'
import { ApiError, api, logout } from '../../lib/apiClient'
import { isAdminSession, isAdminToken, saveSession } from '../../lib/auth'
import type { LoginResponse } from '../../lib/types'

/** A T-account (Nợ | Có) drawn as the hero: the principle the whole admin is built around. */
function TAccount() {
  const rows: [string, string, string, string][] = [
    ['Ví người gửi', '20.020.000', '', ''],
    ['', '', 'Ví người nhận', '20.000.000'],
    ['', '', 'SYSTEM_FEE', '20.000'],
  ]
  return (
    <figure className="w-full max-w-md rounded-2xl border border-white/10 bg-white/[0.03] p-6 backdrop-blur-sm">
      <figcaption className="mb-4 flex items-baseline justify-between text-xs text-white/50">
        <span className="uppercase tracking-[0.16em]">Bút toán · chuyển tiền có phí</span>
        <span className="font-mono">VND</span>
      </figcaption>
      <div className="grid grid-cols-2 text-sm">
        <p className="border-b border-brass-500/60 pb-2 font-semibold text-brass-300">Nợ · Debit</p>
        <p className="border-b border-l border-brass-500/60 pb-2 pl-4 font-semibold text-brass-300">Có · Credit</p>
        {rows.map(([dl, dv, cl, cv], i) => (
          <div key={i} className="contents">
            <div className="flex justify-between gap-2 py-2 pr-4 text-white/80"><span>{dl}</span><span className="figures">{dv}</span></div>
            <div className="flex justify-between gap-2 border-l border-white/15 py-2 pl-4 text-white/80"><span>{cl}</span><span className="figures">{cv}</span></div>
          </div>
        ))}
        <div className="figures flex justify-between border-t border-white/25 pt-2 pr-4 font-semibold text-white"><span>Tổng</span><span>20.020.000</span></div>
        <div className="figures flex justify-between border-l border-t border-white/25 pl-4 pt-2 font-semibold text-white"><span>Tổng</span><span>20.020.000</span></div>
      </div>
      <p className="mt-4 text-xs text-emerald-300/90">✓ Tổng Nợ = Tổng Có: được kiểm ở ứng dụng, ở trigger cơ sở dữ liệu và mỗi đêm khi đối soát.</p>
    </figure>
  )
}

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
    <div className="grid min-h-screen lg:grid-cols-[1.1fr_1fr]">
      <aside className="relative hidden overflow-hidden bg-ink-950 p-12 text-white lg:flex lg:flex-col lg:justify-between">
        {/* ruled-paper lines, very faint */}
        <div aria-hidden="true" className="absolute inset-0 opacity-[0.07]"
          style={{ backgroundImage: 'repeating-linear-gradient(0deg, transparent 0 31px, #dcb866 31px 32px)' }} />
        <div aria-hidden="true" className="absolute inset-y-0 left-24 w-px bg-rose-400/20" />
        <div className="relative flex items-center gap-3">
          <span className="grid size-11 place-items-center rounded-xl bg-brass-500 text-ink-950"><IconLedger className="size-6" /></span>
          <div className="leading-tight">
            <p className="display text-xl">Mock E-Wallet</p>
            <p className="text-[11px] uppercase tracking-[0.16em] text-white/45">Sổ cái quản trị</p>
          </div>
        </div>
        <div className="relative space-y-8">
          <h2 className="display max-w-lg text-4xl leading-[1.15]">Mọi đồng tiền đều có hai chiều, và luôn khớp nhau.</h2>
          <TAccount />
        </div>
        <p className="relative text-xs text-white/40">Đồ án học tập · không xử lý tiền thật.</p>
      </aside>

      <main className="flex items-center justify-center p-6">
        <form onSubmit={submit} className="w-full max-w-sm">
          <div className="mb-10 flex items-center gap-3 lg:hidden">
            <span className="grid size-10 place-items-center rounded-xl bg-ink-950 text-brass-300"><IconLedger /></span>
            <span className="display text-lg">Mock E-Wallet</span>
          </div>
          <p className="eyebrow">Khu vực quản trị</p>
          <h1 className="display mt-2 text-3xl text-ink-900">Đăng nhập</h1>
          <span aria-hidden="true" className="mt-3 block h-0.5 w-12 rounded-full bg-brass-500" />
          <p className="mb-7 mt-3 text-sm text-stone-600">Chỉ tài khoản có vai trò ADMIN mới vào được. Mọi thao tác ghi sẽ được lưu vào nhật ký.</p>
          {params.get('expired') && !login.isPending && !login.error && (
            <p className="mb-4 flex gap-2 rounded-lg border border-amber-200 bg-amber-50 p-3 text-sm text-amber-900">
              <IconAlert className="size-5 shrink-0 text-amber-600" />Phiên đăng nhập đã hết hạn, vui lòng đăng nhập lại.
            </p>
          )}
          <label className="field-label" htmlFor="phone">Số điện thoại</label>
          <input id="phone" className="input mb-4 py-2.5" autoComplete="username" inputMode="tel" value={phone}
            onChange={e => setPhone(e.target.value)} placeholder="0912345678" required />
          <label className="field-label" htmlFor="password">Mật khẩu</label>
          <input id="password" type="password" className="input mb-6 py-2.5" autoComplete="current-password" value={password}
            onChange={e => setPassword(e.target.value)} required />
          <button type="submit" className="btn btn-primary w-full py-2.5 text-[15px]" disabled={login.isPending}>
            {login.isPending && <span className="size-4 animate-spin rounded-full border-2 border-white/40 border-t-white" />}
            {login.isPending ? 'Đang đăng nhập…' : 'Đăng nhập'}
          </button>
          {notAdmin && <p role="alert" className="mt-4 rounded-lg border border-rose-200 bg-rose-50 p-3 text-sm text-rose-800">Tài khoản này không có quyền quản trị.</p>}
          {rateLimited && <p role="alert" className="mt-4 text-sm text-rose-700">Sai quá nhiều lần. Thử lại sau {(login.error as ApiError).retryAfter ?? '?'} giây.</p>}
          {!rateLimited && <ErrorBox error={login.error} />}
        </form>
      </main>
    </div>
  )
}
