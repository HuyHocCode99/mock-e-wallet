import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState, type ReactNode } from 'react'
import { Link } from 'react-router'
import {
  IconArrowRight, IconCheckCircle, IconCoins, IconQueue, IconShieldCheck, IconSnowflake, IconLock, IconUsers, IconWallet, IconXCircle,
} from '../../components/icons'
import { Badge, Card, EmptyRow, ErrorBox, PageHeader, Segmented, Skeleton, TxType } from '../../components/ui'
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

// Temporary until the dashboard is rebuilt in the next commit.
function StatCard({ label, value, hint }: { label: string; value: ReactNode; hint?: ReactNode; icon?: ReactNode; tone?: string; to?: string }) {
  return <section className="rounded-md border border-line bg-surface p-5"><p className="text-label text-fg-2">{label}</p><p className="figures mt-2 text-figure font-semibold">{value}</p>{hint && <div className="mt-1 text-small text-fg-3">{hint}</div>}</section>
}

/** One line of the health panel: icon, what, value, optional link to act on it. */
function HealthRow({ ok, icon, title, value, to }: { ok: boolean; icon: ReactNode; title: string; value: ReactNode; to?: string }) {
  const body = (
    <>
      <span className={`grid size-8 shrink-0 place-items-center rounded-lg [&>svg]:size-4 ${ok ? 'bg-emerald-50 text-emerald-700' : 'bg-rose-50 text-rose-700'}`}>{icon}</span>
      <span className="min-w-0 flex-1 text-sm text-stone-700">{title}</span>
      <span className={`figures text-sm font-semibold ${ok ? 'text-ink-900' : 'text-rose-700'}`}>{value}</span>
      {to && <IconArrowRight className="size-4 text-stone-400" />}
    </>
  )
  const cls = 'flex items-center gap-3 py-2.5'
  return <li>{to ? <Link to={to} className={`${cls} -mx-2 rounded-lg px-2 hover:bg-stone-50`}>{body}</Link> : <div className={cls}>{body}</div>}</li>
}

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

  const balanced = s ? compareMoney(s.wallets.sumOfAllWallets, '0') === 0 : true
  const completed = s?.transactions.filter(t => t.status === 'COMPLETED') ?? []
  const completedCount = completed.reduce((n, t) => n + t.count, 0)
  const failedEvents = countOf(outbox.data, 'FAILED')
  const waitingEvents = countOf(outbox.data, 'PENDING') + countOf(outbox.data, 'PROCESSING')
  const locked = s?.users.byStatus.LOCKED ?? 0

  return (
    <div>
      <PageHeader
        title="Bảng điều khiển"
        description={s
          ? <>Ảnh chụp số liệu lúc <b className="font-medium text-stone-800">{formatDateTime(s.snapshotAt)}</b> · từ {dmy(s.fromDate)} đến {dmy(s.toDate)} · mọi con số đọc trong một snapshot REPEATABLE READ nên luôn khớp nhau.</>
          : 'Số liệu đọc trong một snapshot REPEATABLE READ.'}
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

      <div className={`space-y-6 transition-opacity ${refetching ? 'opacity-60' : ''}`}>
        <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4">
          {!s ? Array.from({ length: 4 }, (_, i) => (
            <div key={i} className="rounded-xl border border-stone-200 bg-white p-5 shadow-card"><Skeleton className="h-3 w-24" /><Skeleton className="mt-4 h-7 w-32" /></div>
          )) : (
            <>
              <StatCard label="Người dùng" value={s.users.total.toLocaleString('vi-VN')} icon={<IconUsers />} to="/users"
                hint={Object.entries(s.users.byStatus).map(([k, v]) => `${label(k)} ${v.toLocaleString('vi-VN')}`).join(' · ')} />
              <StatCard label="Ví người dùng" value={s.wallets.userWallets.toLocaleString('vi-VN')} icon={<IconWallet />} tone="sky"
                hint={s.wallets.frozenWallets > 0 ? `${s.wallets.frozenWallets} ví đang đóng băng` : 'Không có ví đóng băng'} />
              <StatCard label="Tiền của người dùng" value={formatMoney(s.wallets.totalUserBalance)} icon={<IconCoins />} tone="brass"
                hint={`Phí đã thu: ${formatMoney(s.wallets.systemFeeBalance)}`} />
              <StatCard label="Sổ cái" tone={balanced ? 'green' : 'red'} to="/reconciliation"
                icon={balanced ? <IconShieldCheck /> : <IconXCircle />}
                value={balanced ? 'Cân bằng' : 'Đang lệch'}
                hint={<>Tổng mọi ví = {formatMoney(s.wallets.sumOfAllWallets)}{!balanced && ' · bấm để đối soát'}</>} />
            </>
          )}
        </div>

        <div className="grid items-start gap-6 xl:grid-cols-3">
          <Card title="Giá trị giao dịch hoàn tất theo ngày" className="xl:col-span-2"
            description={s ? <>{completedCount.toLocaleString('vi-VN')} giao dịch hoàn tất · tổng {formatMoney(sumMoney(s.daily.map(d => d.completedVolume)))}</> : ' '}>
            {s ? <DailyBarChart daily={fillDays(s)} /> : <Skeleton className="h-60 w-full" />}
          </Card>

          <Card title="Sức khỏe hệ thống" description="Những gì cần người xử lý hiện ở màu đỏ.">
            {s ? (
              <>
                <ul className="divide-y divide-stone-100">
                  <HealthRow ok={balanced} icon={balanced ? <IconCheckCircle /> : <IconXCircle />} title="Tổng mọi ví bằng 0"
                    value={balanced ? 'Đạt' : formatMoney(s.wallets.sumOfAllWallets)} to="/reconciliation" />
                  <HealthRow ok={failedEvents === 0} icon={<IconQueue />} title="Sự kiện gửi lỗi (outbox)"
                    value={outbox.data ? failedEvents.toLocaleString('vi-VN') : '…'} to="/outbox" />
                  <HealthRow ok icon={<IconQueue />} title="Sự kiện đang chờ gửi"
                    value={outbox.data ? waitingEvents.toLocaleString('vi-VN') : '…'} to="/outbox?status=PENDING" />
                  <HealthRow ok={s.wallets.frozenWallets === 0} icon={<IconSnowflake />} title="Ví đang đóng băng"
                    value={s.wallets.frozenWallets.toLocaleString('vi-VN')} />
                  <HealthRow ok={locked === 0} icon={<IconLock />} title="Tài khoản đang khóa"
                    value={locked.toLocaleString('vi-VN')} to="/users?status=LOCKED" />
                </ul>
                <div className="mt-4 rounded-xl bg-ink-950 p-4 text-white">
                  <p className="text-[11px] uppercase tracking-[0.14em] text-white/50">Ví hệ thống · đối ứng kế toán kép</p>
                  <dl className="mt-3 space-y-2 text-sm">
                    <div className="flex items-baseline justify-between gap-3">
                      <dt className="font-mono text-xs text-white/60">SYSTEM_CASH</dt>
                      <dd className="figures whitespace-nowrap font-semibold">{formatMoney(s.wallets.systemCashBalance)}</dd>
                    </div>
                    <div className="flex items-baseline justify-between gap-3">
                      <dt className="font-mono text-xs text-white/60">SYSTEM_FEE</dt>
                      <dd className="figures whitespace-nowrap font-semibold text-brass-300">{formatMoney(s.wallets.systemFeeBalance)}</dd>
                    </div>
                  </dl>
                  <p className="mt-3 text-xs leading-relaxed text-white/55">SYSTEM_CASH âm là bình thường: trị tuyệt đối bằng tổng tiền đã nạp ròng vào hệ thống.</p>
                </div>
              </>
            ) : <div className="space-y-3"><Skeleton className="h-8" /><Skeleton className="h-8" /><Skeleton className="h-8" /><Skeleton className="h-24" /></div>}
          </Card>
        </div>

        <div className="grid items-start gap-6 xl:grid-cols-3">
          <Card title="Giao dịch theo loại và trạng thái" description="Trong khoảng thời gian đã chọn." className="xl:col-span-2" flush>
            <div className="table-wrap">
              <table className="table">
                <thead><tr><th>Loại</th><th>Trạng thái</th><th className="num">Số lượng</th><th className="num">Tổng tiền</th></tr></thead>
                <tbody>
                  {s?.transactions.map(t => (
                    <tr key={`${t.type}-${t.status}`}>
                      <td><TxType type={t.type} /></td>
                      <td><Badge value={t.status} /></td>
                      <td className="num">{t.count.toLocaleString('vi-VN')}</td>
                      <td className="num font-medium text-ink-900">{formatMoney(t.amount)}</td>
                    </tr>
                  ))}
                  {s && s.transactions.length === 0 && <EmptyRow colSpan={4} title="Không có giao dịch trong khoảng này" />}
                </tbody>
              </table>
              {!s && <div className="space-y-3 p-5"><Skeleton /><Skeleton /><Skeleton /></div>}
            </div>
          </Card>

          <Card title="Giao dịch mới nhất" flush actions={<Link className="link text-xs" to="/transactions">Xem tất cả</Link>}>
            <ErrorBox error={recent.error} />
            <ul className="divide-y divide-stone-100">
              {recent.data?.items.slice(0, 7).map(t => (
                <li key={t.transactionId}>
                  <Link to={`/transactions/${t.transactionId}`} className="flex items-center gap-3 px-5 py-3 hover:bg-brass-50/60">
                    <TxType type={t.type} compact />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-sm font-medium text-stone-800">{t.description || label(t.type)}</span>
                      <span className="block text-xs text-stone-500">{formatDateTime(t.createdAt)}</span>
                    </span>
                    <span className="figures text-sm font-semibold text-ink-900">{formatMoney(t.amount, t.currency)}</span>
                  </Link>
                </li>
              ))}
              {recent.isPending && Array.from({ length: 5 }, (_, i) => <li key={i} className="px-5 py-3.5"><Skeleton /></li>)}
              {recent.data?.items.length === 0 && <li className="px-5 py-10 text-center text-sm text-stone-500">Chưa có giao dịch nào.</li>}
            </ul>
          </Card>
        </div>
      </div>
    </div>
  )
}
