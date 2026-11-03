import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Badge, Card, ErrorBox, Spinner } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import { compareMoney, formatMoney } from '../../lib/money'
import type { AdminStats } from '../../lib/types'
import { DailyBarChart } from './DailyBarChart'

export function DashboardPage() {
  const [from, setFrom] = useState('')
  const [to, setTo] = useState('')
  const stats = useQuery({
    queryKey: ['admin', 'stats', from, to],
    queryFn: () => api<AdminStats>('/api/v1/admin/transactions/stats', { query: { from, to } }),
    placeholderData: keepPreviousData,
  })
  const s = stats.data

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <div>
          <h1 className="text-2xl font-semibold">Dashboard</h1>
          {s && <p className="text-sm text-slate-500">Snapshot {formatDateTime(s.snapshotAt)} · {s.fromDate} → {s.toDate} ({s.zone})</p>}
        </div>
        <div className="flex items-end gap-2">
          <div><label className="field-label" htmlFor="from">Từ ngày</label><input id="from" type="date" className="input" value={from} onChange={e => setFrom(e.target.value)} /></div>
          <div><label className="field-label" htmlFor="to">Đến ngày</label><input id="to" type="date" className="input" value={to} onChange={e => setTo(e.target.value)} /></div>
          <button className="btn" onClick={() => { setFrom(''); setTo('') }}>7 ngày gần nhất</button>
        </div>
      </div>

      <ErrorBox error={stats.error} />
      {stats.isPending && <Spinner />}
      {s && (
        <>
          <div className="grid grid-cols-2 gap-4 md:grid-cols-4">
            <Card title="Người dùng">
              <p className="text-2xl font-semibold">{s.users.total}</p>
              <p className="text-xs text-slate-500">{Object.entries(s.users.byStatus).map(([k, v]) => `${label(k)}: ${v}`).join(' · ')}</p>
            </Card>
            <Card title="Ví người dùng">
              <p className="text-2xl font-semibold">{s.wallets.userWallets}</p>
              <p className="text-xs text-slate-500">Đóng băng: {s.wallets.frozenWallets}</p>
            </Card>
            <Card title="Tổng số dư người dùng">
              <p className="text-2xl font-semibold">{formatMoney(s.wallets.totalUserBalance)}</p>
              <p className="text-xs text-slate-500">SYSTEM_CASH {formatMoney(s.wallets.systemCashBalance)}</p>
            </Card>
            <Card title="Tổng mọi ví (phải = 0)">
              <p className="text-2xl font-semibold">{formatMoney(s.wallets.sumOfAllWallets)}</p>
              {compareMoney(s.wallets.sumOfAllWallets, '0') === 0
                ? <span className="text-xs font-medium text-emerald-700">Sổ cái cân bằng</span>
                : <span className="text-xs font-medium text-red-700">LỆCH: chạy đối soát ngay</span>}
            </Card>
          </div>

          <Card title="Giá trị giao dịch hoàn tất theo ngày (số trên cột = số giao dịch)">
            <DailyBarChart daily={s.daily} />
          </Card>

          <Card title="Giao dịch theo loại và trạng thái">
            <table className="table">
              <thead><tr><th>Loại</th><th>Trạng thái</th><th className="text-right">Số lượng</th><th className="text-right">Tổng tiền</th></tr></thead>
              <tbody>
                {s.transactions.map(t => (
                  <tr key={`${t.type}-${t.status}`}>
                    <td>{label(t.type)}</td><td><Badge value={t.status} /></td>
                    <td className="text-right">{t.count}</td><td className="text-right">{formatMoney(t.amount)}</td>
                  </tr>
                ))}
                {s.transactions.length === 0 && <tr><td colSpan={4} className="text-slate-500">Không có giao dịch.</td></tr>}
              </tbody>
            </table>
          </Card>
        </>
      )}
    </div>
  )
}
