import { useQueryClient } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { NavLink, Outlet, useNavigate } from 'react-router'
import {
  IconCalendar, IconClipboard, IconClock, IconDashboard, IconLedger, IconLogout, IconMenu, IconQueue, IconShieldCheck, IconSliders,
  IconTransfer, IconUsers, IconX,
} from '../components/icons'
import { Toaster } from '../components/ui'
import { countOf, useOutboxSummary } from '../features/outbox/api'
import { logout as endSession } from '../lib/apiClient'
import { currentClaims } from '../lib/auth'
import { shortId } from '../lib/format'
import { QuickSearch } from './QuickSearch'

interface NavItem { to: string; label: string; icon: (p: { className?: string }) => ReactNode; end?: boolean; badge?: 'outbox' }

const NAV: { group: string; items: NavItem[] }[] = [
  { group: 'Tổng quan', items: [{ to: '/', label: 'Bảng điều khiển', icon: IconDashboard, end: true }] },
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
      { to: '/reconciliation', label: 'Đối soát sổ cái', icon: IconShieldCheck },
      { to: '/outbox', label: 'Hàng đợi sự kiện', icon: IconQueue, badge: 'outbox' },
      { to: '/audit', label: 'Nhật ký admin', icon: IconClipboard },
    ],
  },
]

function Brand() {
  return (
    <div className="flex items-center gap-3 px-2">
      <span className="grid size-10 place-items-center rounded-xl bg-brass-500 text-ink-950 shadow-sm">
        <IconLedger className="size-[22px]" />
      </span>
      <div className="leading-tight">
        <p className="display text-[17px] text-white">Mock E-Wallet</p>
        <p className="text-[11px] uppercase tracking-[0.14em] text-white/45">Sổ cái quản trị</p>
      </div>
    </div>
  )
}

function Sidebar({ onNavigate, onLogout }: { onNavigate: () => void; onLogout: () => void }) {
  const claims = currentClaims()
  const outbox = useOutboxSummary(true)
  const failed = countOf(outbox.data, 'FAILED')
  return (
    <div className="flex h-full flex-col bg-ink-950 px-3 py-5 text-white">
      <Brand />
      <nav className="mt-9 flex-1 space-y-7 overflow-y-auto" aria-label="Điều hướng chính">
        {NAV.map(section => (
          <div key={section.group}>
            <p className="mb-2 px-3 text-[10.5px] font-semibold uppercase tracking-[0.16em] text-white/35">{section.group}</p>
            <ul className="space-y-0.5">
              {section.items.map(({ to, label, icon: Icon, end, badge }) => (
                <li key={to}>
                  <NavLink to={to} end={end} onClick={onNavigate}
                    className={({ isActive }) => `group relative flex items-center gap-3 rounded-lg px-3 py-2 text-sm transition-colors ${
                      isActive ? 'bg-white/[0.07] font-medium text-white' : 'text-white/60 hover:bg-white/[0.04] hover:text-white'}`}>
                    {({ isActive }) => (
                      <>
                        <span aria-hidden="true" className={`absolute inset-y-2 left-0 w-[3px] rounded-r-full ${isActive ? 'bg-brass-500' : 'bg-transparent'}`} />
                        <Icon className={`size-[18px] ${isActive ? 'text-brass-300' : 'text-white/40 group-hover:text-white/70'}`} />
                        <span className="flex-1">{label}</span>
                        {badge === 'outbox' && failed > 0 && (
                          <span className="count bg-rose-500 text-white" title={`${failed} sự kiện gửi lỗi cần xử lý`}>{failed > 99 ? '99+' : failed}</span>
                        )}
                      </>
                    )}
                  </NavLink>
                </li>
              ))}
            </ul>
          </div>
        ))}
      </nav>
      <div className="mt-4 flex items-center gap-3 rounded-xl border border-white/[0.06] bg-white/[0.03] p-3">
        <span className="grid size-9 shrink-0 place-items-center rounded-full bg-brass-500/15 text-xs font-semibold text-brass-300 ring-1 ring-brass-500/30">AD</span>
        <div className="min-w-0 flex-1 leading-tight">
          <p className="text-sm font-medium text-white">Quản trị viên</p>
          <p className="truncate font-mono text-[11px] text-white/45" title={claims?.sub}>{shortId(claims?.sub)}</p>
        </div>
        <button className="rounded-lg p-2 text-white/50 hover:bg-white/10 hover:text-white" onClick={onLogout}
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

      {drawerOpen && (
        <div className="fixed inset-0 z-40 lg:hidden" role="dialog" aria-modal="true" aria-label="Menu">
          <div className="absolute inset-0 bg-ink-950/60" onClick={() => setDrawerOpen(false)} />
          <div className="absolute inset-y-0 left-0 w-72 animate-rise shadow-pop">
            <Sidebar onNavigate={() => setDrawerOpen(false)} onLogout={logout} />
            <button className="absolute right-3 top-5 rounded-lg p-1.5 text-white/50 hover:bg-white/10 hover:text-white"
              aria-label="Đóng menu" onClick={() => setDrawerOpen(false)}><IconX className="size-5" /></button>
          </div>
        </div>
      )}

      <div className="lg:pl-64">
        {/* Top bar: quick search everywhere; on small screens also the menu button. */}
        <div className="sticky top-0 z-20 border-b border-stone-200/80 bg-paper/85 backdrop-blur">
          <div className="mx-auto flex max-w-7xl items-center gap-3 px-4 py-2.5 sm:px-6 lg:px-8">
            <button className="btn btn-ghost px-2 lg:hidden" aria-label="Mở menu" onClick={() => setDrawerOpen(true)}><IconMenu className="size-5" /></button>
            <QuickSearch />
            <p className="ml-auto hidden items-center gap-1.5 text-xs text-stone-500 md:flex">
              <IconClock className="size-4 text-stone-400" />
              Mọi thời điểm hiển thị theo giờ Việt Nam
            </p>
          </div>
        </div>
        <main className="mx-auto max-w-7xl px-4 py-7 sm:px-6 lg:px-8 lg:py-9">
          <Outlet />
        </main>
      </div>
      <Toaster />
    </div>
  )
}
