import { useIsFetching, useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState, type ReactNode } from 'react'
import { NavLink, Outlet, useLocation, useNavigate } from 'react-router'
import {
  IconCalendar, IconClipboard, IconDashboard, IconLogout, IconMenu, IconMoon, IconQueue, IconScale, IconShieldCheck, IconSidebar,
  IconSliders, IconSun, IconTransfer, IconUsers, IconX,
} from '../components/icons'
import { Toaster } from '../components/ui'
import { countOf, useOutboxSummary } from '../features/outbox/api'
import { logout as endSession } from '../lib/apiClient'
import { currentClaims } from '../lib/auth'
import { shortId } from '../lib/format'
import { QuickSearch } from './QuickSearch'
import { setTheme, useTheme } from './theme'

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
      { to: '/reconciliation', label: 'Đối soát sổ cái', icon: IconShieldCheck },
      { to: '/rules', label: 'Phí và hạn mức', icon: IconSliders },
      { to: '/outbox', label: 'Hàng đợi sự kiện', icon: IconQueue, badge: 'outbox' },
      { to: '/audit', label: 'Nhật ký admin', icon: IconClipboard },
    ],
  },
]

const COLLAPSE_KEY = 'admin-sidebar-collapsed'
function readCollapsed(): boolean {
  try { return localStorage.getItem(COLLAPSE_KEY) === '1' } catch { return false }
}

function Sidebar({ collapsed, onNavigate, onLogout, onToggle }: {
  collapsed: boolean; onNavigate: () => void; onLogout: () => void; onToggle?: () => void
}) {
  const claims = currentClaims()
  const outbox = useOutboxSummary(true)
  const failed = countOf(outbox.data, 'FAILED')
  return (
    <div className="flex h-full flex-col border-r border-line bg-surface">
      <div className={`flex h-14 shrink-0 items-center gap-2.5 border-b border-line ${collapsed ? 'justify-center px-2' : 'px-4'}`}>
        <span className="grid size-8 shrink-0 place-items-center rounded-sm bg-accent-soft text-accent"><IconScale className="size-5" /></span>
        {!collapsed && (
          <p className="min-w-0 flex-1 leading-tight">
            <span className="block font-semibold text-fg">Mock E-Wallet</span>
            <span className="block text-small text-fg-3">Quản trị sổ cái</span>
          </p>
        )}
      </div>

      <nav className="flex-1 space-y-5 overflow-y-auto px-2 py-4" aria-label="Điều hướng chính">
        {NAV.map(section => (
          <div key={section.group}>
            {collapsed
              ? <hr className="mx-2 mb-2 border-line" />
              : <p className="mb-1 px-3 text-small font-medium text-fg-3">{section.group}</p>}
            <ul className="space-y-px">
              {section.items.map(({ to, label, icon: Icon, end, badge }) => {
                const alert = badge === 'outbox' && failed > 0
                return (
                  <li key={to}>
                    <NavLink to={to} end={end} onClick={onNavigate} title={collapsed ? label : undefined}
                      aria-label={collapsed ? (alert ? `${label}, ${failed} sự kiện gửi lỗi` : label) : undefined}
                      className={({ isActive }) => `relative flex h-9 items-center gap-3 rounded-sm text-body transition-colors ${
                        collapsed ? 'justify-center' : 'px-3'} ${
                        isActive ? 'bg-raised font-medium text-fg' : 'text-fg-2 hover:bg-raised/60 hover:text-fg'}`}>
                      {({ isActive }) => (
                        <>
                          <span aria-hidden="true" className={`absolute inset-y-2 left-0 w-0.5 rounded-full ${isActive ? 'bg-accent' : 'bg-transparent'}`} />
                          <Icon className={`size-[18px] shrink-0 ${isActive ? 'text-accent' : ''}`} />
                          {!collapsed && <span className="flex-1 truncate">{label}</span>}
                          {alert && (collapsed
                            ? <span className="absolute right-2 top-1.5 size-2 rounded-full bg-danger" />
                            : <span className="count bg-danger-soft text-danger" title={`${failed} sự kiện gửi lỗi cần xử lý`}>{failed > 99 ? '99+' : failed}</span>)}
                        </>
                      )}
                    </NavLink>
                  </li>
                )
              })}
            </ul>
          </div>
        ))}
      </nav>

      <div className={`border-t border-line p-2 ${collapsed ? 'space-y-1' : 'flex items-center gap-2'}`}>
        {!collapsed && (
          <div className="min-w-0 flex-1 px-2 leading-tight">
            <p className="text-body font-medium text-fg">Quản trị viên</p>
            <p className="figures truncate text-small text-fg-3" title={claims?.sub}>Mã {shortId(claims?.sub)}</p>
          </div>
        )}
        {onToggle && (
          <button className="btn btn-ghost w-full px-0 lg:w-9" onClick={onToggle}
            aria-label={collapsed ? 'Mở rộng thanh bên' : 'Thu gọn thanh bên'} title={collapsed ? 'Mở rộng thanh bên' : 'Thu gọn thanh bên'}>
            <IconSidebar className="size-[18px]" />
          </button>
        )}
        <button className={`btn btn-ghost px-0 ${collapsed ? 'w-full' : 'w-9'}`} onClick={onLogout} aria-label="Đăng xuất" title="Đăng xuất">
          <IconLogout className="size-[18px]" />
        </button>
      </div>
    </div>
  )
}

/** Mobile navigation on the native <dialog>: focus trap, Esc and focus return come from the browser. */
function Drawer({ open, onClose, children }: { open: boolean; onClose: () => void; children: ReactNode }) {
  const ref = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    const d = ref.current
    if (!d) return
    if (open && !d.open) d.showModal()
    if (!open && d.open) d.close()
  }, [open])
  return (
    <dialog ref={ref} aria-label="Menu" onClose={onClose} onClick={e => { if (e.target === e.currentTarget) onClose() }}
      className="m-0 h-full max-h-none w-72 max-w-[85vw] bg-transparent p-0 backdrop:bg-scrim open:animate-toast lg:hidden">
      <div className="relative h-full">
        {children}
        <button className="absolute right-2 top-3 grid size-8 place-items-center rounded-sm text-fg-2 hover:bg-raised hover:text-fg"
          aria-label="Đóng menu" onClick={onClose}><IconX className="size-5" /></button>
      </div>
    </dialog>
  )
}

function ThemeToggle() {
  const theme = useTheme()
  const next = theme === 'dark' ? 'light' : 'dark'
  return (
    <button className="btn btn-ghost w-9 px-0" onClick={() => setTheme(next)}
      aria-label={next === 'light' ? 'Chuyển sang giao diện sáng' : 'Chuyển sang giao diện tối'}
      title={next === 'light' ? 'Giao diện sáng' : 'Giao diện tối'}>
      {theme === 'dark' ? <IconSun className="size-[18px]" /> : <IconMoon className="size-[18px]" />}
    </button>
  )
}

export function Layout() {
  const navigate = useNavigate()
  const location = useLocation()
  const queryClient = useQueryClient()
  const fetching = useIsFetching() > 0
  const [drawerOpen, setDrawerOpen] = useState(false)
  const [collapsed, setCollapsed] = useState(readCollapsed)

  useEffect(() => setDrawerOpen(false), [location.pathname])

  function toggleCollapsed() {
    setCollapsed(c => {
      try { localStorage.setItem(COLLAPSE_KEY, c ? '0' : '1') } catch { /* not remembered */ }
      return !c
    })
  }

  function logout() {
    void endSession() // revokes the refresh token on the server, clears sessionStorage
    queryClient.clear() // no admin data left in memory after logout
    navigate('/login', { replace: true })
  }

  return (
    <div className="min-h-screen">
      <aside className={`fixed inset-y-0 left-0 z-30 hidden transition-[width] duration-200 ease-out lg:block ${collapsed ? 'w-16' : 'w-58'}`}>
        <Sidebar collapsed={collapsed} onNavigate={() => {}} onLogout={logout} onToggle={toggleCollapsed} />
      </aside>

      <Drawer open={drawerOpen} onClose={() => setDrawerOpen(false)}>
        <Sidebar collapsed={false} onNavigate={() => setDrawerOpen(false)} onLogout={logout} />
      </Drawer>

      <div className={`transition-[padding] duration-200 ease-out ${collapsed ? 'lg:pl-16' : 'lg:pl-58'}`}>
        <div className="sticky top-0 z-20 h-14 border-b border-line bg-canvas">
          <div className="mx-auto flex h-full max-w-[1320px] items-center gap-2 px-4 sm:px-6">
            <button className="btn btn-ghost w-9 px-0 lg:hidden" aria-label="Mở menu" onClick={() => setDrawerOpen(true)}><IconMenu className="size-5" /></button>
            <QuickSearch />
            <div className="ml-auto flex items-center gap-1">
              <p className="mr-2 hidden text-small text-fg-3 xl:block">Giờ hiển thị: Việt Nam (UTC+7)</p>
              <ThemeToggle />
            </div>
          </div>
          {/* Background refresh: a thin line instead of dimming the page. */}
          <span aria-hidden="true" className={`absolute inset-x-0 -bottom-px h-0.5 origin-left bg-accent transition-opacity duration-300 ${fetching ? 'animate-breathe opacity-100' : 'opacity-0'}`} />
        </div>
        <main className="mx-auto max-w-[1320px] px-4 py-6 sm:px-6 lg:py-8">
          <Outlet />
        </main>
      </div>
      <Toaster />
    </div>
  )
}
