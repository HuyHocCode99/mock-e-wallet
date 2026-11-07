import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { Link } from 'react-router'
import { IconCheckCircle, IconCoins, IconShieldCheck, IconTransfer, IconUsers, IconWallet, IconXCircle } from '../../components/icons'
import { Badge, Card, EmptyRow, ErrorBox, PageHeader, Skeleton, StatCard, TxType } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import { compareMoney, formatMoney, sumMoney } from '../../lib/money'
import type { AdminStats } from '../../lib/types'
import { DailyBarChart } from './DailyBarChart'

/** Today in the business time zone, as yyyy-mm-dd (the stats API counts days in Asia/Ho_Chi_Minh). */
function vnDate(offsetDays = 0): string {
  const d = new Date(Date.now() + offsetDays * 86_400_000)
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' }).format(d)
}

const PRESETS = [7, 30, 90] as const

/** The API returns only days that had transactions: fill the gaps with zeros so the time axis is continuous. */
function fillDays(stats: AdminStats): AdminStats['daily'] {
  const byDay = new Map(stats.daily.map(d => [d.day, d]))
  const out: AdminStats['daily'] = []
  for (let t = Date.parse(`${stats.fromDate}T00:00:00Z`); t <= Date.parse(`${stats.toDate}T00:00:00Z`); t += 86_400_000) {
    const day = new Date(t).toISOString().slice(0, 10)
    out.push(byDay.get(day) ?? { day, transactionCount: 0, completedVolume: '0.0000' })
  }
  return out
}

export function DashboardPage() {
  const [range, setRange] = useState<{ preset: number | null; from: string; to: string }>({ preset: 7, from: '', to: '' })
  const query = range.preset ? { from: vnDate(-(range.preset - 1)), to: vnDate() } : { from: range.from, to: range.to }
  const stats = useQuery({
    queryKey: ['admin', 'stats', query.from, query.to],
    queryFn: () => api<AdminStats>('/api/v1/admin/transactions/stats', { query }),
    placeholderData: keepPreviousData,
  })
  const s = stats.data
  const refetching = stats.isFetching && stats.isPlaceholderData   // keep the frame, dim it

  const balanced = s ? compareMoney(s.wallets.sumOfAllWallets, '0') === 0 : true
  const completed = s?.transactions.filter(t => t.status === 'COMPLETED') ?? []
  const completedCount = completed.reduce((n, t) => n + t.count, 0)

  return (
    <div>
      <PageHeader
        title="Tổng quan hệ thống"
        description={s
          ? <>Snapshot lúc {formatDateTime(s.snapshotAt)} · {s.fromDate.split('-').reverse().join('/')} → {s.toDate.split('-').reverse().join('/')} ({s.zone})</>
          : 'Số liệu đọc trong một snapshot REPEATABLE READ'}
      />

      {/* Filters: one row, date range first, presets before the custom range. */}
      <div className="mb-6 flex flex-wrap items-end gap-3">
        <div className="inline-flex rounded-lg border border-slate-200 bg-white p-0.5 shadow-xs" role="group" aria-label="Khoảng thời gian">
          {PRESETS.map(p => (
            <button key={p} type="button" aria-pressed={range.preset === p}
              className={`rounded-md px-3 py-1.5 text-sm font-medium transition-colors ${range.preset === p ? 'bg-brand-600 text-white shadow-sm' : 'text-slate-600 hover:bg-slate-100'}`}
              onClick={() => setRange({ preset: p, from: '', to: '' })}>
              {p} ngày
            </button>
          ))}
        </div>
        <div className="flex items-end gap-2">
          <div>
            <label className="field-label" htmlFor="from">Từ ngày</label>
            <input id="from" type="date" className="input" value={range.preset ? query.from : range.from}
              onChange={e => setRange({ preset: null, from: e.target.value, to: range.preset ? query.to : range.to })} />
          </div>
          <div>
            <label className="field-label" htmlFor="to">Đến ngày</label>
            <input id="to" type="date" className="input" value={range.preset ? query.to : range.to}
              onChange={e => setRange({ preset: null, from: range.preset ? query.from : range.from, to: e.target.value })} />
          </div>
        </div>
      </div>

      <ErrorBox error={stats.error} />

      <div className={`space-y-6 transition-opacity ${refetching ? 'opacity-60' : ''}`}>
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
          {!s ? Array.from({ length: 4 }, (_, i) => (
            <div key={i} className="rounded-xl border border-slate-200 bg-white p-5 shadow-card"><Skeleton className="h-4 w-24" /><Skeleton className="mt-4 h-7 w-32" /></div>
          )) : (
            <>
              <StatCard label="Người dùng" value={s.users.total.toLocaleString('vi-VN')} icon={<IconUsers />}
                hint={Object.entries(s.users.byStatus).map(([k, v]) => `${label(k)}: ${v.toLocaleString('vi-VN')}`).join(' · ')} />
              <StatCard label="Ví người dùng" value={s.wallets.userWallets.toLocaleString('vi-VN')} icon={<IconWallet />} tone="sky"
                hint={s.wallets.frozenWallets > 0 ? `${s.wallets.frozenWallets} ví đang đóng băng` : 'Không có ví đóng băng'} />
              <StatCard label="Tổng số dư người dùng" value={formatMoney(s.wallets.totalUserBalance)} icon={<IconCoins />} tone="amber"
                hint={`Phí đã thu: ${formatMoney(s.wallets.systemFeeBalance)}`} />
              <StatCard label="Sổ cái" tone={balanced ? 'green' : 'red'}
                icon={balanced ? <IconShieldCheck /> : <IconXCircle />}
                value={balanced ? 'Cân bằng' : 'LỆCH'}
                hint={balanced
                  ? <>Tổng mọi ví = {formatMoney(s.wallets.sumOfAllWallets)}</>
                  : <Link className="font-medium text-rose-700 underline" to="/reconciliation">Tổng mọi ví = {formatMoney(s.wallets.sumOfAllWallets)}: chạy đối soát ngay</Link>} />
            </>
          )}
        </div>

        <Card title="Giá trị giao dịch hoàn tất theo ngày"
          description={s ? <>{completedCount.toLocaleString('vi-VN')} giao dịch hoàn tất · tổng {formatMoney(sumMoney(s.daily.map(d => d.completedVolume)))}</> : ' '}>
          {s ? <DailyBarChart daily={fillDays(s)} /> : <Skeleton className="h-60 w-full" />}
        </Card>

        <div className="grid gap-6 xl:grid-cols-3">
          <Card title="Giao dịch theo loại và trạng thái" className="xl:col-span-2" flush>
            <div className="table-wrap">
              <table className="table table-hover">
                <thead><tr><th>Loại</th><th>Trạng thái</th><th className="num">Số lượng</th><th className="num">Tổng tiền</th></tr></thead>
                <tbody>
                  {s?.transactions.map(t => (
                    <tr key={`${t.type}-${t.status}`}>
                      <td><TxType type={t.type} /></td>
                      <td><Badge value={t.status} /></td>
                      <td className="num">{t.count.toLocaleString('vi-VN')}</td>
                      <td className="num font-medium">{formatMoney(t.amount)}</td>
                    </tr>
                  ))}
                  {s && s.transactions.length === 0 && <EmptyRow colSpan={4} title="Không có giao dịch trong khoảng này" />}
                </tbody>
              </table>
              {!s && <div className="space-y-3 p-5"><Skeleton /><Skeleton /><Skeleton /></div>}
            </div>
          </Card>

          <Card title="Ví hệ thống" description="Đối ứng của kế toán kép: tiền vào/ra hệ thống và phí">
            {s ? (
              <div className="space-y-4">
                <div>
                  <p className="text-xs font-medium text-slate-500">SYSTEM_CASH</p>
                  <p className="text-lg font-semibold tabular-nums text-slate-900">{formatMoney(s.wallets.systemCashBalance)}</p>
                  <p className="text-xs text-slate-500">Âm là bình thường: trị tuyệt đối bằng tổng tiền đã nạp ròng vào hệ thống.</p>
                </div>
                <div>
                  <p className="text-xs font-medium text-slate-500">SYSTEM_FEE</p>
                  <p className="text-lg font-semibold tabular-nums text-slate-900">{formatMoney(s.wallets.systemFeeBalance)}</p>
                </div>
                <div className={`flex items-start gap-2 rounded-lg p-3 text-sm ${balanced ? 'bg-emerald-50 text-emerald-800' : 'bg-rose-50 text-rose-800'}`}>
                  {balanced ? <IconCheckCircle className="size-5 shrink-0" /> : <IconXCircle className="size-5 shrink-0" />}
                  <span>{balanced ? 'Người dùng + SYSTEM_CASH + SYSTEM_FEE = 0' : 'Tổng mọi ví khác 0'}</span>
                </div>
                <div className="flex flex-wrap gap-2">
                  <Link className="btn btn-sm" to="/reconciliation"><IconShieldCheck />Đối soát</Link>
                  <Link className="btn btn-sm" to="/transactions"><IconTransfer />Giao dịch</Link>
                </div>
              </div>
            ) : <div className="space-y-3"><Skeleton className="h-8" /><Skeleton className="h-8" /></div>}
          </Card>
        </div>
      </div>
    </div>
  )
}
