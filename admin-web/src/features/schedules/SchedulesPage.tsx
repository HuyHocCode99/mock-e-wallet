import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { Badge, ConfirmDialog, ErrorBox, Pagination, ReasonField, Spinner } from '../../components/ui'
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
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Lịch chuyển tiền</h1>
      <form onSubmit={search} className="flex flex-wrap items-end gap-2">
        <div className="min-w-80">
          <label className="field-label" htmlFor="s-user">User ID (chủ lệnh)</label>
          <input id="s-user" className="input font-mono" value={userId} onChange={e => setUserId(e.target.value)} />
        </div>
        <div>
          <label className="field-label" htmlFor="s-status">Trạng thái</label>
          <select id="s-status" className="input" value={status} onChange={e => setStatus(e.target.value as ScheduleStatus | '')}>
            <option value="">Tất cả</option>
            {(['ACTIVE', 'PAUSED', 'COMPLETED', 'FAILED', 'CANCELLED'] as const).map(s => <option key={s} value={s}>{label(s)}</option>)}
          </select>
        </div>
        <button className="btn btn-primary" type="submit" disabled={userId.trim() !== '' && !isUuid(userId)}>Tìm</button>
      </form>

      <ErrorBox error={schedules.error} />
      {schedules.isPending ? <Spinner /> : schedules.data && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white p-3">
          <table className="table">
            <thead><tr><th>Chủ lệnh → người nhận</th><th className="text-right">Số tiền</th><th>Lịch</th><th>Lần chạy kế</th><th>Đã chạy</th><th>Trạng thái</th><th /></tr></thead>
            <tbody>
              {schedules.data.items.map(s => (
                <tr key={s.id}>
                  <td>
                    <Link className="font-mono text-indigo-700 hover:underline" to={`/users/${s.userId}`}>{s.ownerPhone ?? s.userId.slice(0, 8)}</Link>
                    <span className="text-slate-400"> → </span><span className="font-mono">{s.receiverPhone ?? '—'}</span>
                  </td>
                  <td className="text-right">{formatMoney(s.amount, s.currency)}</td>
                  <td>{label(s.scheduleType)}{s.cron && <span className="block text-xs text-slate-500" title={s.cron}>{describeCron(s.cron)}</span>}</td>
                  <td className="text-xs">{['ACTIVE', 'PAUSED'].includes(s.status) ? formatDateTime(s.nextRunAt) : '—'}</td>
                  <td className="text-xs">
                    {s.runCount}{s.maxRuns ? `/${s.maxRuns}` : ''} lần
                    {s.consecutiveFailures > 0 && <span className="block text-red-700">{s.consecutiveFailures} lỗi liên tiếp</span>}
                    {s.lastError && <span className="block max-w-56 truncate text-red-700" title={s.lastError}>{s.lastError}</span>}
                  </td>
                  <td><Badge value={s.status} /></td>
                  <td className="text-right">
                    {(s.status === 'ACTIVE' || s.status === 'PAUSED') &&
                      <button className="btn" onClick={() => { cancel.reset(); setReason(''); setPending({ schedule: s, key: newIdempotencyKey() }) }}>Hủy lệnh</button>}
                  </td>
                </tr>
              ))}
              {schedules.data.items.length === 0 && <tr><td colSpan={7} className="text-slate-500">Không có lịch nào.</td></tr>}
            </tbody>
          </table>
          <Pagination page={schedules.data.page} totalPages={schedules.data.totalPages} totalElements={schedules.data.totalElements}
            onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
        </div>
      )}

      <ConfirmDialog open={pending !== null} title="Hủy lịch chuyển tiền" confirmLabel="Hủy lệnh" danger
        pending={cancel.isPending} error={cancel.error} onCancel={() => setPending(null)}
        onConfirm={() => pending && cancel.mutate({ id: pending.schedule.id, reason, idempotencyKey: pending.key }, { onSuccess: () => setPending(null) })}>
        {pending && <p>Hủy lệnh {formatMoney(pending.schedule.amount, pending.schedule.currency)} của <b>{pending.schedule.ownerPhone}</b> gửi <b>{pending.schedule.receiverPhone}</b>? Các lần chạy sau sẽ không diễn ra; không thể khôi phục.</p>}
        <ReasonField value={reason} onChange={setReason} locked={cancel.isPending || cancel.isError} />
      </ConfirmDialog>
    </div>
  )
}
