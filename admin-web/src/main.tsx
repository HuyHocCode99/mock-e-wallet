import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, Link, RouterProvider } from 'react-router'
import { Layout } from './app/Layout'
import { applyStoredTheme } from './app/theme'
import { RequireAdmin } from './app/RequireAdmin'
import { LoginPage } from './features/auth/LoginPage'
import { AuditLogPage } from './features/audit/AuditLogPage'
import { OutboxPage } from './features/outbox/OutboxPage'
import { DashboardPage } from './features/dashboard/DashboardPage'
import { ReconciliationPage } from './features/reconciliation/ReconciliationPage'
import { RulesPage } from './features/rules/RulesPage'
import { SchedulesPage } from './features/schedules/SchedulesPage'
import { TransactionDetailPage } from './features/transactions/TransactionDetailPage'
import { TransactionsPage } from './features/transactions/TransactionsPage'
import { UserDetailPage } from './features/users/UserDetailPage'
import { UsersPage } from './features/users/UsersPage'
import { WalletDetailPage } from './features/wallets/WalletDetailPage'
import { ApiError } from './lib/apiClient'
import './index.css'

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // 4xx will not fix itself: never retry them. Network/5xx: one retry.
      retry: (failureCount, error) =>
        !(error instanceof ApiError && error.status >= 400 && error.status < 500) && failureCount < 1,
      refetchOnWindowFocus: false,
    },
    mutations: { retry: false }, // writes are retried by the user, with the SAME idempotency key
  },
})

// Code-based routing (no file-system routes as in Next.js). Nested routes share <Layout/>.
const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  {
    path: '/',
    element: <RequireAdmin><Layout /></RequireAdmin>,
    children: [
      { index: true, element: <DashboardPage /> },
      { path: 'users', element: <UsersPage /> },
      { path: 'users/:id', element: <UserDetailPage /> },
      { path: 'transactions', element: <TransactionsPage /> },
      { path: 'transactions/:id', element: <TransactionDetailPage /> },
      { path: 'reconciliation', element: <ReconciliationPage /> },
      { path: 'rules', element: <RulesPage /> },
      { path: 'schedules', element: <SchedulesPage /> },
      { path: 'wallets/:id', element: <WalletDetailPage /> },
      { path: 'outbox', element: <OutboxPage /> },
      { path: 'audit', element: <AuditLogPage /> },
      {
        path: '*',
        element: (
          <div className="py-24 text-center">
            <h1 className="text-title font-semibold">Không tìm thấy trang này</h1>
            <p className="mx-auto mt-2 max-w-[48ch] text-fg-2">Đường dẫn sai hoặc đã đổi. Tìm theo số điện thoại hoặc mã ở ô tra cứu phía trên.</p>
            <Link className="btn btn-primary mt-6" to="/">Về bảng điều khiển</Link>
          </div>
        ),
      },
    ],
  },
])

applyStoredTheme()

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
)
