import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter, Link, RouterProvider } from 'react-router'
import { Layout } from './app/Layout'
import { RequireAdmin } from './app/RequireAdmin'
import { LoginPage } from './features/auth/LoginPage'
import { AuditLogPage } from './features/audit/AuditLogPage'
import { DashboardPage } from './features/dashboard/DashboardPage'
import { ReconciliationPage } from './features/reconciliation/ReconciliationPage'
import { RulesPage } from './features/rules/RulesPage'
import { SchedulesPage } from './features/schedules/SchedulesPage'
import { TransactionDetailPage } from './features/transactions/TransactionDetailPage'
import { TransactionsPage } from './features/transactions/TransactionsPage'
import { UserDetailPage } from './features/users/UserDetailPage'
import { UsersPage } from './features/users/UsersPage'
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
      { path: 'audit', element: <AuditLogPage /> },
      {
        path: '*',
        element: (
          <div className="py-24 text-center">
            <p className="text-sm font-semibold text-brand-600">404</p>
            <h1 className="mt-2 text-2xl font-semibold text-slate-900">Không tìm thấy trang</h1>
            <Link className="btn btn-primary mt-6" to="/">Về Dashboard</Link>
          </div>
        ),
      },
    ],
  },
])

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </StrictMode>,
)
