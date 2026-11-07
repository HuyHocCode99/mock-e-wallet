import { useQueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { NavLink, Outlet, useNavigate } from 'react-router'
import {
  IconCalendar, IconClipboard, IconDashboard, IconLogout, IconMenu, IconShieldCheck, IconSliders, IconTransfer,
  IconUsers, IconWallet, IconX,
} from '../components/icons'
import { logout as endSession } from '../lib/apiClient'
import { currentClaims } from '../lib/auth'
import { shortId } from '../lib/format'

interface NavItem { to: string; label: string; icon: (p: { className?: string }) => ReactNode; end?: boolean }

const NAV: { group: string; items: NavItem[] }[] = [
  { group: 'Tổng quan', items: [{ to: '/', label: 'Dashboard', icon: IconDashboard, end: true }] },
  {
    group: 'Vận hành', items: [
      { to: '/users', label: 'Người dùng', icon: IconUsers },
      { to: '/transactions', label: 'Giao dịch', icon: IconTransfer },
      { to: '/schedules', label: 'Lịch chuyển tiền', icon: IconCalendar },
    ],
  },
  {
    group: 'Kiểm soát', items: [
      { to: '/rules', label: 'Phí & hạn mức', icon: IconSliders },
      { to: '/reconciliation', label: 'Đối soát', icon: IconShieldCheck },
      { to: '/audit', label: 'Nhật ký admin', icon: IconClipboard },
    ],
  },
]

function Brand() {
  return (
    <div className="flex items-center gap-2.5 px-2">
      <span className="grid size-9 place-items-center rounded-xl bg-gradient-to-br from-brand-500 to-brand-700 text-white shadow-sm">
        <IconWallet className="size-5" />
      </span>
      <div className="leading-tight">
        <p className="text-sm font-semibold text-white">Mock E-Wallet</p>
        <p className="text-xs text-slate-400">Bảng quản trị</p>
      </div>
    </div>
  )
}

function Sidebar({ onNavigate, onLogout }: { onNavigate: () => void; onLogout: () => void }) {
  const claims = currentClaims()
  return (
    <div className="flex h-full flex-col bg-slate-900 px-3 py-5">
      <Brand />
      <nav className="mt-8 flex-1 space-y-6 overflow-y-auto" aria-label="Điều hướng chính">
        {NAV.map(section => (
          <div key={section.group}>
            <p className="mb-1.5 px-3 text-[11px] font-semibold uppercase tracking-wider text-slate-500">{section.group}</p>
            <ul className="space-y-0.5">
              {section.items.map(({ to, label, icon: Icon, end }) => (
                <li key={to}>
                  <NavLink to={to} end={end} onClick={onNavigate}
                    className={({ isActive }) => `group flex items-center gap-3 rounded-lg px-3 py-2 text-sm font-medium transition-colors ${
                      isActive ? 'bg-white/10 text-white' : 'text-slate-400 hover:bg-white/5 hover:text-white'}`}>
                    {({ isActive }) => (
                      <>
                        <Icon className={`size-5 ${isActive ? 'text-brand-500' : 'text-slate-500 group-hover:text-slate-300'}`} />
                        {label}
                      </>
                    )}
                  </NavLink>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </nav>
      <div className="mt-4 flex items-center gap-3 rounded-xl bg-white/5 p-3">
        <span className="grid size-9 shrink-0 place-items-center rounded-full bg-brand-600 text-xs font-semibold text-white">AD</span>
        <div className="min-w-0 flex-1 leading-tight">
          <p className="text-sm font-medium text-white">Quản trị viên</p>
          <p className="truncate font-mono text-xs text-slate-400" title={claims?.sub}>{shortId(claims?.sub)}</p>
        </div>
        <button className="rounded-lg p-2 text-slate-400 hover:bg-white/10 hover:text-white" onClick={onLogout}
          aria-label="Đăng xuất" title="Đăng xuất">
          <IconLogout className="size-5" />
        </button>
      </div>
    </div>
  )
}

export function Layout() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const [drawerOpen, setDrawerOpen] = useState(false)

  function logout() {
    void endSession() // revokes the refresh token on the server, clears sessionStorage
    queryClient.clear() // no admin data left in memory after logout
    navigate('/login', { replace: true })
  }

  return (
    <div className="min-h-screen">
      {/* Desktop: fixed sidebar */}
      <aside className="fixed inset-y-0 left-0 z-30 hidden w-64 lg:block">
        <Sidebar onNavigate={() => {}} onLogout={logout} />
      </aside>

      {/* Mobile: top bar + drawer */}
      <div className="sticky top-0 z-20 flex items-center gap-3 border-b border-slate-200 bg-white/90 px-4 py-3 backdrop-blur lg:hidden">
        <button className="btn btn-ghost px-2" aria-label="Mở menu" onClick={() => setDrawerOpen(true)}><IconMenu className="size-5" /></button>
        <span className="text-sm font-semibold">Mock E-Wallet · Admin</span>
      </div>
      {drawerOpen && (
        <div className="fixed inset-0 z-40 lg:hidden" role="dialog" aria-modal="true" aria-label="Menu">
          <div className="absolute inset-0 bg-slate-900/50" onClick={() => setDrawerOpen(false)} />
          <div className="absolute inset-y-0 left-0 w-72 shadow-xl">
            <Sidebar onNavigate={() => setDrawerOpen(false)} onLogout={logout} />
            <button className="absolute right-3 top-5 rounded-lg p-1.5 text-slate-400 hover:bg-white/10 hover:text-white"
              aria-label="Đóng menu" onClick={() => setDrawerOpen(false)}><IconX className="size-5" /></button>
          </div>
        </div>
      )}

      <main className="lg:pl-64">
        <div className="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:px-8 lg:py-8">
          <Outlet />
        </div>
      </main>
    </div>
  )
}
