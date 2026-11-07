import { useQueryClient } from '@tanstack/react-query'
import { NavLink, Outlet, useNavigate } from 'react-router'
import { logout as endSession } from '../lib/apiClient'
import { currentClaims } from '../lib/auth'
import { shortId } from '../lib/format'

const NAV = [
  { to: '/', label: 'Dashboard', end: true },
  { to: '/users', label: 'Người dùng' },
  { to: '/transactions', label: 'Giao dịch' },
  { to: '/schedules', label: 'Lịch chuyển' },
  { to: '/rules', label: 'Phí & hạn mức' },
  { to: '/reconciliation', label: 'Đối soát' },
  { to: '/audit', label: 'Nhật ký' },
]

export function Layout() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const claims = currentClaims()

  function logout() {
    void endSession() // revokes the refresh token on the server, clears sessionStorage
    queryClient.clear() // no admin data left in memory after logout
    navigate('/login', { replace: true })
  }

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-6xl items-center justify-between px-4 py-3">
          <div className="flex items-center gap-6">
            <span className="font-semibold text-indigo-700">Mock E-Wallet · Admin</span>
            <nav className="flex gap-1">
              {NAV.map(item => (
                <NavLink key={item.to} to={item.to} end={item.end}
                  className={({ isActive }) => `rounded-md px-3 py-1.5 text-sm ${isActive ? 'bg-indigo-50 font-medium text-indigo-700' : 'text-slate-600 hover:bg-slate-100'}`}>
                  {item.label}
                </NavLink>
              ))}
            </nav>
          </div>
          <div className="flex items-center gap-3 text-sm text-slate-500">
            <span title={claims?.sub}>admin {shortId(claims?.sub)}</span>
            <button className="btn" onClick={logout}>Đăng xuất</button>
          </div>
        </div>
      </header>
      <main className="mx-auto max-w-6xl px-4 py-6">
        <Outlet />
      </main>
    </div>
  )
}
