import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import { BalanceScale } from '../../components/BalanceScale'
import { IconCheckCircle, IconQueue, IconXCircle } from '../../components/icons'
import { Badge, Card, EmptyRow, ErrorBox, PageHeader, Segmented, Skeleton, StatStrip, TxType } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import { compareMoney, formatMoney, sumMoney } from '../../lib/money'
import type { AdminStats } from '../../lib/types'
import { countOf, useOutboxSummary } from '../outbox/api'
import { useTransactions } from '../transactions/api'
import { DailyBarChart } from './DailyBarChart'

/** Today in the business time zone, as yyyy-mm-dd (the stats API counts days in Asia/Ho_Chi_Minh). */
function vnDate(offsetDays = 0): string {
  const d = new Date(Date.now() + offsetDays * 86_400_000)
  return new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Ho_Chi_Minh' }).format(d)
}

const PRESETS = ['7', '30', '90'] as const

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

const dmy = (iso: string) => iso.split('-').reverse().join('/')

/** "2026-11-26" -> "2026-11-27": the stats include the last day, the transactions filter is [from, to). */
const nextDay = (iso: string) => new Date(Date.parse(`${iso}T00:00:00Z`) + 86_400_000).toISOString().slice(0, 10)

export function DashboardPage() {
  const [preset, setPreset] = useState<(typeof PRESETS)[number] | ''>('7')
  const [custom, setCustom] = useState({ from: vnDate(-6), to: vnDate() })
  const query = preset ? { from: vnDate(-(Number(preset) - 1)), to: vnDate() } : custom
  const stats = useQuery({
    queryKey: ['admin', 'stats', query.from, query.to],
    queryFn: () => api<AdminStats>('/api/v1/admin/transactions/stats', { query }),
    placeholderData: keepPreviousData,
  })
  const outbox = useOutboxSummary()
  const recent = useTransactions({ page: 0 })
  const s = stats.data
  const refetching = stats.isFetching && stats.isPlaceholderData // keep the frame, dim it

  const walletsZero = s ? compareMoney(s.wallets.sumOfAllWallets, '0') === 0 : true
  const ledgerBalanced = s ? compareMoney(s.ledger.totalDebit, s.ledger.totalCredit) === 0 : true
  const completed = s?.transactions.filter(t => t.status === 'COMPLETED') ?? []
  const completedCount = completed.reduce((n, t) => n + t.count, 0)
  const failedEvents = countOf(outbox.data, 'FAILED')
  const waitingEvents = countOf(outbox.data, 'PENDING') + countOf(outbox.data, 'PROCESSING')
  const locked = s?.users.byStatus.LOCKED ?? 0

  const todo: { id: string; ok: boolean; icon: ReactNode; text: ReactNode; to: string; action: string }[] = s ? [
    { id: 'ledger', ok: ledgerBalanced, icon: <IconXCircle />, text: 'Tổng Nợ khác tổng Có', to: '/reconciliation', action: 'Đối soát' },
    { id: 'wallets', ok: walletsZero, icon: <IconXCircle />, text: <>Tổng mọi ví là <span className="figures">{formatMoney(s.wallets.sumOfAllWallets)}</span>, phải bằng 0</>, to: '/reconciliation', action: 'Đối soát' },
    { id: 'outbox', ok: failedEvents === 0, icon: <IconQueue />, text: <><span className="figures">{failedEvents.toLocaleString('vi-VN')}</span> sự kiện gửi lỗi, thông báo chưa tới người dùng</>, to: '/outbox?status=FAILED', action: 'Xem' },
  ] : []
  const open = todo.filter(t => !t.ok)

  return (
    <div className="space-y-6">
      <PageHeader
        title="Bảng điều khiển"
        description={s
          ? <>Số liệu lúc <span className="figures text-fg">{formatDateTime(s.snapshotAt)}</span>, giao dịch từ {dmy(s.fromDate)} đến {dmy(s.toDate)}. Mọi con số đọc trong cùng một thời điểm nên luôn khớp nhau.</>
          : 'Mọi con số đọc trong cùng một thời điểm nên luôn khớp nhau.'}
        actions={
          <div className="flex flex-wrap items-end gap-2">
            <Segmented ariaLabel="Khoảng thời gian" value={preset}
              options={[...PRESETS.map(p => ({ value: p, label: `${p} ngày` })), { value: '' as const, label: 'Tùy chọn' }]}
              onChange={v => { setPreset(v); if (!v) setCustom(query) }} />
            {!preset && (
              <div className="flex items-end gap-2">
                <input aria-label="Từ ngày" type="date" className="input w-auto" value={custom.from} max={custom.to}
                  onChange={e => setCustom({ ...custom, from: e.target.value })} />
                <input aria-label="Đến ngày" type="date" className="input w-auto" value={custom.to} min={custom.from}
                  onChange={e => setCustom({ ...custom, to: e.target.value })} />
              </div>
            )}
          </div>
        }
      />

      <ErrorBox error={stats.error} />

      {s ? (
        <BalanceScale settle debit={s.ledger.totalDebit} credit={s.ledger.totalCredit}
          action={<Link to="/reconciliation" className={ledgerBalanced ? 'btn btn-sm' : 'btn btn-sm btn-primary'}>Mở đối soát</Link>}
          aside={
            <dl className="grid gap-x-8 gap-y-2 sm:grid-cols-3">
              <div><dt className="text-label text-fg-2">Tiền người dùng đang giữ</dt><dd className="figures font-medium">{formatMoney(s.wallets.totalUserBalance)}</dd></div>
              <div><dt className="text-label text-fg-2">Phí đã thu</dt><dd className="figures font-medium">{formatMoney(s.wallets.systemFeeBalance)}</dd></div>
              <div>
                <dt className="text-label text-fg-2" title="SYSTEM_CASH: đối ứng của mọi lần nạp và rút">Quỹ tiền mặt hệ thống</dt>
                <dd className="figures font-medium">{formatMoney(s.wallets.systemCashBalance)}</dd>
              </div>
            </dl>
          } />
      ) : (
        <div className="rounded-md border border-line bg-surface p-5"><Skeleton className="h-4 w-40" /><Skeleton className="mt-6 h-24 w-full" /></div>
      )}

      <div className="space-y-6">
        {s ? (
          <StatStrip items={[
            { label: 'Người dùng', value: s.users.total.toLocaleString('vi-VN'), to: '/users' },
            { label: 'Ví người dùng', value: s.wallets.userWallets.toLocaleString('vi-VN') },
            { label: 'Ví đóng băng', value: s.wallets.frozenWallets.toLocaleString('vi-VN') },
            { label: 'Tài khoản đang khóa', value: locked.toLocaleString('vi-VN'), to: '/users?status=LOCKED' },
            { label: 'Giao dịch hoàn tất', value: completedCount.toLocaleString('vi-VN'), hint: 'trong khoảng đã chọn',
              // Both count by created_at in Vietnam time, so the list shows exactly these transactions.
              to: `/transactions?status=COMPLETED&fromLocal=${s.fromDate}T00:00&toLocal=${nextDay(s.toDate)}T00:00` },
            { label: 'Sự kiện chờ gửi', value: outbox.data ? waitingEvents.toLocaleString('vi-VN') : '…', to: '/outbox?status=PENDING' },
          ]} />
        ) : <Skeleton className="h-20 w-full rounded-md" />}

        <div className={`grid items-start gap-6 xl:grid-cols-3 ${refetching ? 'opacity-70' : ''}`}>
          <Card title="Giá trị giao dịch hoàn tất theo ngày" className="xl:col-span-2"
            description={s ? <>Tổng <span className="figures">{formatMoney(sumMoney(s.daily.map(d => d.completedVolume)))}</span> trong khoảng đã chọn</> : ' '}>
            {s ? <DailyBarChart daily={fillDays(s)} /> : <Skeleton className="h-60 w-full" />}
          </Card>

          <Card title="Cần xử lý">
            {!s ? <div className="space-y-3"><Skeleton className="h-8" /><Skeleton className="h-8" /></div>
              : open.length === 0 ? (
                <p className="flex items-start gap-2 text-fg-2"><IconCheckCircle className="mt-px size-5 shrink-0 text-ok" />Không có việc cần xử lý. Sổ cái cân bằng và mọi sự kiện đã gửi.</p>
              ) : (
                <ul className="divide-y divide-line">
                  {open.map(t => (
                    <li key={t.id} className="flex items-center gap-3 py-2.5 first:pt-0 last:pb-0">
                      <span className="grid size-8 shrink-0 place-items-center rounded-sm bg-danger-soft text-danger [&>svg]:size-4">{t.icon}</span>
                      <span className="min-w-0 flex-1 text-fg">{t.text}</span>
                      <Link to={t.to} className="btn btn-sm">{t.action}</Link>
                    </li>
                  ))}
                </ul>
              )}
          </Card>
        </div>

        <div className="grid items-start gap-6 xl:grid-cols-3">
          <Card title="Giao dịch theo loại và trạng thái" description="Trong khoảng thời gian đã chọn" className="xl:col-span-2" flush>
            <div className="table-wrap">
              <table className="table">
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
                  {s && s.transactions.length === 0 && <EmptyRow colSpan={4} title="Không có giao dịch trong khoảng này" hint="Chọn khoảng thời gian dài hơn ở góc trên." />}
                </tbody>
              </table>
              {!s && <div className="space-y-3 p-5"><Skeleton /><Skeleton /><Skeleton /></div>}
            </div>
          </Card>

          <Card title="Giao dịch mới nhất" flush actions={<Link className="link text-label" to="/transactions">Xem tất cả</Link>}>
            <ErrorBox error={recent.error} />
            <ul className="divide-y divide-line">
              {recent.data?.items.slice(0, 7).map(t => (
                <li key={t.transactionId}>
                  <Link to={`/transactions/${t.transactionId}`} className="flex items-center gap-3 px-5 py-2.5 transition-colors hover:bg-raised/60">
                    <TxType type={t.type} compact />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-fg">{t.description || label(t.type)}</span>
                      <span className="figures block text-small text-fg-3">{formatDateTime(t.createdAt)}</span>
                    </span>
                    <span className="figures font-medium">{formatMoney(t.amount, t.currency)}</span>
                  </Link>
                </li>
              ))}
              {recent.isPending && Array.from({ length: 5 }, (_, i) => <li key={i} className="px-5 py-3.5"><Skeleton /></li>)}
              {recent.data?.items.length === 0 && <li className="px-5 py-10 text-center text-fg-2">Chưa có giao dịch nào.</li>}
            </ul>
          </Card>
        </div>
      </div>
    </div>
  )
}
