import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { IconArrowRight, IconSearch, IconX } from '../../components/icons'
import { Badge, Card, ConfirmDialog, EmptyRow, ErrorBox, Field, FilterBar, PageHeader, Pagination, ReasonField, TableSkeleton } from '../../components/ui'
import { toast } from '../../components/toast'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, isUuid, label } from '../../lib/format'
import { formatMoney } from '../../lib/money'
import type { AdminScheduleView, ScheduleStatus } from '../../lib/types'
import { useCancelSchedule, useSchedules } from './api'

/** "0 0 8 * * MON-FRI" is unreadable for most people: show the common shapes in words. */
function describeCron(cron: string | null): string {
  if (!cron) return ''
  const p = cron.trim().split(/\s+/)
  if (p.length !== 6) return cron
  const [sec, min, hour, dom, month, dow] = p
  if (sec !== '0' || !/^\d+$/.test(min) || month !== '*') return cron
  if (hour === '*' && dom === '*' && dow === '*') return `phút ${min} mỗi giờ`
  if (!/^\d+$/.test(hour)) return cron
  const at = `${hour.padStart(2, '0')}:${min.padStart(2, '0')}`
  if (dom === '*' && dow === '*') return `${at} hằng ngày`
  if (dom === '*' && dow === 'MON-FRI') return `${at} thứ 2–6`
  if (/^\d+$/.test(dom) && dow === '*') return `${at} ngày ${dom} hằng tháng`
  return cron
}

/**
 * last_error is "CODE: English detail" (ScheduledRunExecutor.describe) or a fixed note. Show the reason in
 * Vietnamese; the stored text stays in the tooltip for support.
 */
const RUN_ERRORS: Record<string, string> = {
  INSUFFICIENT_FUNDS: 'Không đủ số dư (gồm phí)',
  LIMIT_EXCEEDED: 'Vượt hạn mức giao dịch',
  MISSED: 'Lỡ giờ chạy quá lâu, không trừ tiền',
  WALLET_NOT_ACTIVE: 'Ví nguồn hoặc ví nhận không hoạt động',
  ACCOUNT_NOT_ACTIVE: 'Tài khoản không còn hoạt động',
  INVALID_TRANSFER: 'Lệnh chuyển không hợp lệ',
  RESOURCE_BUSY: 'Ví đang bận, lần sau thử lại',
  INTERNAL_ERROR: 'Lỗi hệ thống',
}

function runError(text: string): string {
  if (text.startsWith('Run already executed')) return 'Lần chạy này đã thực hiện trước đó'
  return RUN_ERRORS[/^([A-Z_]+):/.exec(text)?.[1] ?? ''] ?? text
}

export function SchedulesPage() {
  const [params, setParams] = useSearchParams()
  const filters = { userId: params.get('userId') ?? '', status: (params.get('status') ?? '') as ScheduleStatus | '', page: Number(params.get('page') ?? 0) }
  const [userId, setUserId] = useState(filters.userId)
  const [status, setStatus] = useState(filters.status)
  const schedules = useSchedules(filters)
  const cancel = useCancelSchedule()
  const [pending, setPending] = useState<{ schedule: AdminScheduleView; key: string } | null>(null)
  const [reason, setReason] = useState('')

  function search(e: FormEvent) {
    e.preventDefault()
    setParams(Object.fromEntries(Object.entries({ userId: userId.trim(), status }).filter(([, v]) => v)))
  }

  return (
    <div>
      <PageHeader title="Lịch chuyển tiền" description="Lệnh hẹn giờ và định kỳ của mọi người dùng. Mỗi lần chạy vẫn qua đủ phí, khóa ví, hạn mức và số dư." />
      <FilterBar onSubmit={search}>
        <Field label="User ID (chủ lệnh)" htmlFor="s-user" className="w-full sm:w-96">
          <input id="s-user" className="input" value={userId} onChange={e => setUserId(e.target.value)} placeholder="xxxxxxxx-xxxx-…" />
        </Field>
        <Field label="Trạng thái" htmlFor="s-status">
          <select id="s-status" className="input" value={status} onChange={e => setStatus(e.target.value as ScheduleStatus | '')}>
            <option value="">Tất cả</option>
            {(['ACTIVE', 'PAUSED', 'COMPLETED', 'FAILED', 'CANCELLED'] as const).map(s => <option key={s} value={s}>{label(s)}</option>)}
          </select>
        </Field>
        <button className="btn btn-primary" type="submit" disabled={userId.trim() !== '' && !isUuid(userId)}><IconSearch />Tìm</button>
        {userId.trim() !== '' && !isUuid(userId) && <span className="text-small text-danger">User ID phải là UUID đầy đủ</span>}
      </FilterBar>

      <ErrorBox error={schedules.error} />
      <Card flush>
        {schedules.isPending ? <TableSkeleton cols={6} /> : schedules.data && (
          <>
            <div className="table-wrap">
              <table className="table table-hover">
                <thead><tr><th>Chủ lệnh, người nhận</th><th className="num">Số tiền</th><th>Lịch</th><th>Lần chạy kế</th><th>Đã chạy</th><th>Trạng thái</th><th className="text-right">Thao tác</th></tr></thead>
                <tbody>
                  {schedules.data.items.map(s => (
                    <tr key={s.id}>
                      <td className="whitespace-nowrap">
                        <Link className="link" to={`/users/${s.userId}`}>{s.ownerPhone ?? s.userId.slice(0, 8)}</Link>
                        <IconArrowRight className="mx-1.5 inline size-3.5 text-fg-3" /><span className="sr-only">chuyển cho</span><span className="figures text-fg-2">{s.receiverPhone ?? '—'}</span>
                      </td>
                      <td className="num font-semibold text-fg">{formatMoney(s.amount, s.currency)}</td>
                      <td>
                        <span className="font-medium text-fg">{label(s.scheduleType)}</span>
                        {s.cron && <span className="block text-small text-fg-3" title={s.cron}>{describeCron(s.cron)}</span>}
                      </td>
                      <td className="whitespace-nowrap text-small text-fg-2">{['ACTIVE', 'PAUSED'].includes(s.status) ? formatDateTime(s.nextRunAt) : '—'}</td>
                      <td className="text-small">
                        <span className="tabular-nums text-fg-2">{s.runCount}{s.maxRuns ? `/${s.maxRuns}` : ''} lần</span>
                        {s.consecutiveFailures > 0 && <span className="block font-medium text-danger">{s.consecutiveFailures} lỗi liên tiếp</span>}
                        {s.lastError && <span className="block max-w-56 truncate text-danger" title={s.lastError}>{runError(s.lastError)}</span>}
                      </td>
                      <td><Badge value={s.status} /></td>
                      <td className="text-right">
                        {(s.status === 'ACTIVE' || s.status === 'PAUSED') &&
                          <button className="btn btn-sm" onClick={() => { cancel.reset(); setReason(''); setPending({ schedule: s, key: newIdempotencyKey() }) }}><IconX />Hủy lệnh</button>}
                      </td>
                    </tr>
                  ))}
                  {schedules.data.items.length === 0 && <EmptyRow colSpan={7} title="Không có lịch chuyển tiền nào" />}
                </tbody>
              </table>
            </div>
            <Pagination page={schedules.data.page} totalPages={schedules.data.totalPages} totalElements={schedules.data.totalElements}
              onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
          </>
        )}
      </Card>

      <ConfirmDialog open={pending !== null} title="Hủy lịch chuyển tiền" confirmLabel="Hủy lệnh" danger
        pending={cancel.isPending} error={cancel.error} onCancel={() => setPending(null)}
        onConfirm={() => pending && cancel.mutate({ id: pending.schedule.id, reason, idempotencyKey: pending.key }, { onSuccess: () => { toast('success', 'Đã hủy lịch chuyển tiền'); setPending(null) } })}>
        {pending && <p>Hủy lệnh {formatMoney(pending.schedule.amount, pending.schedule.currency)} của <b>{pending.schedule.ownerPhone}</b> gửi <b>{pending.schedule.receiverPhone}</b>? Các lần chạy sau sẽ không diễn ra; không thể khôi phục.</p>}
        <ReasonField value={reason} onChange={setReason} locked={cancel.isPending || cancel.isError} />
      </ConfirmDialog>
    </div>
  )
}
