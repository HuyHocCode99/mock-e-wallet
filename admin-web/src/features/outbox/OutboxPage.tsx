import { useState } from 'react'
import { Link, useSearchParams } from 'react-router'
import { IconRefresh, IconSend } from '../../components/icons'
import { Badge, Card, ConfirmDialog, EmptyRow, ErrorBox, IdChip, PageHeader, Pagination, Segmented, TableSkeleton } from '../../components/ui'
import { toast } from '../../components/toast'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import type { AdminOutboxView, OutboxStatus } from '../../lib/types'
import { countOf, useOutbox, useOutboxSummary, useRequeue, useRequeueAllFailed } from './api'

const STATUSES: OutboxStatus[] = ['FAILED', 'PENDING', 'PROCESSING', 'PUBLISHED']
const DESTINATIONS = ['RABBITMQ', 'WEBHOOK'] as const

/** Outbox wording: PENDING here means "waiting to be sent", not a pending transaction. */
const STATUS_TEXT: Record<OutboxStatus, string> = { FAILED: 'Thất bại', PENDING: 'Chờ gửi', PROCESSING: 'Đang gửi', PUBLISHED: 'Đã gửi' }

const STATUS_HELP: Record<OutboxStatus, string> = {
  FAILED: 'Đã thử 15 lần vẫn lỗi. Sửa nguyên nhân (broker, endpoint merchant) rồi gửi lại.',
  PENDING: 'Đang chờ tới lượt gửi; lỗi tạm thời được thử lại với thời gian chờ tăng dần.',
  PROCESSING: 'Relay đang gửi. Dòng kẹt quá 2 phút sẽ tự quay về PENDING.',
  PUBLISHED: 'Đã gửi thành công (broker xác nhận hoặc merchant trả 2xx). Job dọn xóa sau 7 ngày.',
}

/** The event points at a transaction (aggregate): link it when we can. */
function aggregateLink(e: AdminOutboxView): string | undefined {
  return e.aggregateType.toLowerCase().includes('transaction') ? `/transactions/${e.aggregateId}` : undefined
}

export function OutboxPage() {
  const [params, setParams] = useSearchParams()
  const status = (STATUSES.includes(params.get('status') as OutboxStatus) ? params.get('status') : 'FAILED') as OutboxStatus
  const page = Number(params.get('page') ?? 0)
  const summary = useOutboxSummary(true)
  const list = useOutbox(status, page)
  const requeue = useRequeue()
  const requeueAll = useRequeueAllFailed()
  const [one, setOne] = useState<{ event: AdminOutboxView; key: string } | null>(null)
  const [all, setAll] = useState<{ key: string } | null>(null)
  const failed = countOf(summary.data, 'FAILED')

  return (
    <div className="space-y-6">
      <PageHeader eyebrow="Kiểm soát" title="Hàng đợi sự kiện"
        description={<>Mỗi giao dịch ghi sự kiện vào bảng <code className="font-mono text-xs">outbox_events</code> trong cùng transaction với tiền; relay gửi sang RabbitMQ và webhook của merchant sau khi commit. Sự kiện không bao giờ mất, chỉ có thể chậm.</>}
        actions={<>
          <button className="btn" onClick={() => { void summary.refetch(); void list.refetch() }} disabled={list.isFetching}>
            <IconRefresh className={list.isFetching ? 'animate-spin' : ''} />Làm mới
          </button>
          <button className="btn btn-primary" disabled={failed === 0} onClick={() => { requeueAll.reset(); setAll({ key: newIdempotencyKey() }) }}>
            <IconSend />Gửi lại mọi sự kiện lỗi
          </button>
        </>} />

      {/* Status x destination matrix */}
      <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
        {STATUSES.map(st => {
          const n = countOf(summary.data, st)
          const alarm = st === 'FAILED' && n > 0
          return (
            <button key={st} type="button" onClick={() => setParams({ status: st })} aria-pressed={status === st}
              className={`rounded-xl border bg-white p-4 text-left shadow-card transition-colors hover:border-stone-300 ${
                status === st ? 'border-ink-900 ring-1 ring-ink-900' : alarm ? 'border-rose-300' : 'border-stone-200'}`}>
              <div className="flex items-center justify-between"><Badge value={st} text={STATUS_TEXT[st]} /><span className="text-[11px] text-stone-400">{status === st ? 'đang xem' : ''}</span></div>
              <p className={`figures mt-3 text-2xl font-semibold ${alarm ? 'text-rose-700' : 'text-ink-900'}`}>{summary.data ? n.toLocaleString('vi-VN') : '…'}</p>
              <p className="mt-1 text-xs text-stone-500">
                {DESTINATIONS.map(d => `${label(d)} ${(summary.data?.[st]?.[d] ?? 0).toLocaleString('vi-VN')}`).join(' · ')}
              </p>
            </button>
          )
        })}
      </div>
      <ErrorBox error={summary.error} />

      <Card flush title={<span className="flex items-center gap-2">Sự kiện <Badge value={status} text={STATUS_TEXT[status]} /></span>} description={STATUS_HELP[status]}
        actions={<Segmented ariaLabel="Trạng thái" value={status} onChange={v => setParams({ status: v })}
          options={STATUSES.map(s => ({ value: s, label: STATUS_TEXT[s] }))} />}>
        <ErrorBox error={list.error} />
        {list.isPending ? <TableSkeleton cols={6} /> : list.data && (
          <>
            <div className="table-wrap">
              <table className="table table-hover">
                <thead><tr><th>Cập nhật</th><th>Sự kiện</th><th>Đích</th><th>Đối tượng</th><th className="num">Số lần thử</th><th>Lỗi gần nhất / lần thử kế</th><th /></tr></thead>
                <tbody>
                  {list.data.items.map(e => (
                    <tr key={e.id} className="align-top">
                      <td className="whitespace-nowrap text-xs text-stone-500">{formatDateTime(e.updatedAt)}</td>
                      <td>
                        <span className="block font-mono text-xs text-stone-800">{e.eventType}</span>
                        {e.routingKey !== e.eventType && <span className="block font-mono text-[11px] text-stone-400">{e.routingKey}</span>}
                      </td>
                      <td>
                        <span className="text-sm font-medium text-stone-800">{label(e.destination)}</span>
                        {e.webhookEndpointId && <span className="block"><IdChip id={e.webhookEndpointId} /></span>}
                      </td>
                      <td className="whitespace-nowrap text-xs"><span className="block text-stone-500">{e.aggregateType}</span><IdChip id={e.aggregateId} to={aggregateLink(e)} /></td>
                      <td className="num">{e.attempts}</td>
                      <td className="max-w-72 text-xs">
                        {e.lastError && <span className="line-clamp-2 text-rose-700" title={e.lastError}>{e.lastError}</span>}
                        {e.status === 'PENDING' && <span className="block text-stone-500">Thử lại lúc {formatDateTime(e.nextAttemptAt)}</span>}
                        {e.publishedAt && <span className="block text-emerald-700">Đã gửi {formatDateTime(e.publishedAt)}</span>}
                        {!e.lastError && e.status !== 'PENDING' && !e.publishedAt && <span className="text-stone-400">—</span>}
                      </td>
                      <td className="text-right">
                        {e.status === 'FAILED' && (
                          <button className="btn btn-sm" onClick={() => { requeue.reset(); setOne({ event: e, key: newIdempotencyKey() }) }}><IconSend />Gửi lại</button>
                        )}
                      </td>
                    </tr>
                  ))}
                  {list.data.items.length === 0 && (
                    <EmptyRow colSpan={7} title={status === 'FAILED' ? 'Không có sự kiện lỗi nào' : `Không có sự kiện nào ở trạng thái “${STATUS_TEXT[status]}”`}
                      hint={status === 'FAILED' ? 'Mọi sự kiện đều đã được gửi hoặc đang chờ tới lượt.' : undefined} />
                  )}
                </tbody>
              </table>
            </div>
            <Pagination page={list.data.page} totalPages={list.data.totalPages} totalElements={list.data.totalElements}
              onChange={p => setParams({ status, page: String(p) })} />
          </>
        )}
      </Card>

      <p className="text-xs text-stone-500">
        Consumer phía nhận chống trùng theo mã sự kiện (bảng <code className="font-mono">processed_events</code>), nên gửi lại một sự kiện đã tới nơi cũng không gây xử lý hai lần.
        Chi tiết: <Link className="link" to="/audit?action=OUTBOX_REQUEUE">nhật ký gửi lại</Link>.
      </p>

      <ConfirmDialog open={one !== null} title="Gửi lại sự kiện" confirmLabel="Gửi lại" icon={<IconSend />}
        pending={requeue.isPending} error={requeue.error} onCancel={() => setOne(null)}
        onConfirm={() => one && requeue.mutate({ id: one.event.id, idempotencyKey: one.key }, {
          onSuccess: () => { toast('success', 'Đã đưa sự kiện về hàng đợi', 'Relay sẽ gửi lại trong vài giây.'); setOne(null) },
        })}>
        {one && <p>Đưa sự kiện <b className="font-mono">{one.event.eventType}</b> ({label(one.event.destination)}) từ FAILED về PENDING và đặt lại số lần thử về 0?</p>}
      </ConfirmDialog>

      <ConfirmDialog open={all !== null} title="Gửi lại mọi sự kiện lỗi" confirmLabel={`Gửi lại ${failed.toLocaleString('vi-VN')} sự kiện`} icon={<IconSend />}
        pending={requeueAll.isPending} error={requeueAll.error} onCancel={() => setAll(null)}
        onConfirm={() => all && requeueAll.mutate({ idempotencyKey: all.key }, {
          onSuccess: r => { toast('success', `Đã đưa ${r.requeued.toLocaleString('vi-VN')} sự kiện về hàng đợi`, r.requeued >= r.limit ? `Tối đa ${r.limit} sự kiện mỗi lần: bấm thêm lần nữa nếu còn.` : undefined); setAll(null) },
        })}>
        <p>Đưa toàn bộ sự kiện FAILED ({failed.toLocaleString('vi-VN')}) về PENDING. Chỉ làm sau khi đã khắc phục nguyên nhân lỗi, nếu không chúng sẽ lại thất bại sau 15 lần thử.</p>
      </ConfirmDialog>
    </div>
  )
}
