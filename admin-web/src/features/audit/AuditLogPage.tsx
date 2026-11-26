import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { IconSearch } from '../../components/icons'
import { Card, EmptyRow, ErrorBox, Field, FilterBar, IdChip, PageHeader, Pagination, TableSkeleton } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { AUDIT_ACTIONS, formatDateTime, isUuid, label } from '../../lib/format'
import { formatMoney, formatRate, isValidMoneyInput } from '../../lib/money'
import type { AdminAuditView, PageResponse } from '../../lib/types'

const TARGET_LINKS: Record<string, (id: string) => string> = {
  USER: id => `/users/${id}`,
  TRANSACTION: id => `/transactions/${id}`,
  WALLET: id => `/wallets/${id}`,
  SCHEDULED_TRANSFER: () => '/schedules',
  OUTBOX_EVENT: () => '/outbox',
  FEE_RULE: () => '/rules',
  LIMIT_RULE: () => '/rules',
}

/** Write actions that remove money or access stand out; the rest are neutral. */
const ACTION_TONE: Record<string, string> = {
  USER_LOCK: 'bg-danger-soft text-danger ring-line', WALLET_FREEZE: 'bg-accent-soft text-accent ring-line',
  TRANSACTION_REVERSE: 'bg-warn-soft text-warn ring-line', USER_ROLE_CHANGE: 'bg-raised text-fg-2 ring-line',
  USER_UNLOCK: 'bg-ok-soft text-ok ring-line', WALLET_UNFREEZE: 'bg-ok-soft text-ok ring-line', SCHEDULE_CANCEL: 'bg-raised text-fg-2 ring-line',
}

const MONEY_KEYS = new Set(['amount', 'flatAmount', 'minAmount', 'maxAmount', 'minFee', 'maxFee'])
const TIME_KEYS = new Set(['effectiveFrom', 'effectiveTo', 'createdAt', 'updatedAt'])
const ISO_INSTANT = /^\d{4}-\d{2}-\d{2}T/

/** Money and rates as on the other pages; statuses and roles by their labels; anything else as stored. */
function detailText(key: string, value: unknown, currency: string): string {
  if (value === null || value === undefined) return '—'
  const s = String(value)
  if (MONEY_KEYS.has(key) && isValidMoneyInput(s)) return formatMoney(s, currency)
  if (key === 'percentRate') return formatRate(s)
  if (TIME_KEYS.has(key) && ISO_INSTANT.test(s)) return formatDateTime(s)
  if (key === 'from' || key === 'to') return label(s)
  return s
}

/** Details are small objects (from/to statuses, ids, rule values before/after): render them as "key: value". */
function Details({ value, currency }: { value: Record<string, unknown> | null; currency?: string }) {
  if (!value) return null
  const cur = currency ?? (typeof value.currency === 'string' ? value.currency : 'VND')
  return (
    <dl className="grid grid-cols-[auto_1fr] gap-x-2 gap-y-0.5 text-small">
      {Object.entries(value).map(([k, v]) => (
        <div key={k} className="contents">
          <dt className="text-fg-3">{k}</dt>
          <dd className="figures min-w-0 text-fg-2">
            {typeof v === 'object' && v !== null ? (
              <details>
                <summary className="cursor-pointer select-none text-accent hover:underline">{Object.keys(v).length} trường</summary>
                <div className="mt-1 max-w-80 rounded-sm bg-raised p-2">
                  <Details value={v as Record<string, unknown>} currency={cur} />
                </div>
              </details>
            ) : detailText(k, v, cur)}
          </dd>
        </div>
      ))}
    </dl>
  )
}

export function AuditLogPage() {
  const [params, setParams] = useSearchParams()
  const filters = { adminId: params.get('adminId') ?? '', targetId: params.get('targetId') ?? '', action: params.get('action') ?? '', page: Number(params.get('page') ?? 0) }
  const [form, setForm] = useState(filters)
  const log = useQuery({
    queryKey: ['admin', 'audit', filters],
    queryFn: () => api<PageResponse<AdminAuditView>>('/api/v1/admin/audit-log', { query: { ...filters, size: 20 } }),
    placeholderData: keepPreviousData,
  })
  const badId = (v: string) => v.trim() !== '' && !isUuid(v)

  function search(e: FormEvent) {
    e.preventDefault()
    const { adminId, targetId, action } = form
    setParams(Object.fromEntries(Object.entries({ adminId: adminId.trim(), targetId: targetId.trim(), action }).filter(([, v]) => v)))
  }

  return (
    <div>
      <PageHeader title="Nhật ký admin"
        description="Mọi thao tác ghi của admin: ai, lúc nào, làm gì, vì sao. Chỉ thêm, không sửa và không xóa được, kể cả ở tầng cơ sở dữ liệu." />
      <FilterBar onSubmit={search}>
        <Field label="Đối tượng (ID)" htmlFor="a-target" className="w-full sm:w-80">
          <input id="a-target" className="input" value={form.targetId} onChange={e => setForm({ ...form, targetId: e.target.value })} />
        </Field>
        <Field label="Admin (ID)" htmlFor="a-admin" className="w-full sm:w-80">
          <input id="a-admin" className="input" value={form.adminId} onChange={e => setForm({ ...form, adminId: e.target.value })} />
        </Field>
        <Field label="Hành động" htmlFor="a-action">
          <select id="a-action" className="input" value={form.action} onChange={e => setForm({ ...form, action: e.target.value })}>
            <option value="">Tất cả</option>
            {AUDIT_ACTIONS.map(a => <option key={a} value={a}>{label(a)}</option>)}
          </select>
        </Field>
        <button className="btn btn-primary" type="submit" disabled={badId(form.targetId) || badId(form.adminId)}><IconSearch />Lọc</button>
      </FilterBar>

      <ErrorBox error={log.error} />
      <Card flush>
        {log.isPending ? <TableSkeleton cols={6} /> : log.data && (
          <>
            <div className="table-wrap">
              <table className="table">
                <thead><tr><th>Thời điểm</th><th>Hành động</th><th>Đối tượng</th><th>Admin</th><th>Lý do</th><th>Chi tiết</th></tr></thead>
                <tbody>
                  {log.data.items.map(e => {
                    const link = e.targetId ? TARGET_LINKS[e.targetType]?.(e.targetId) : undefined
                    return (
                      <tr key={e.id} className="align-top">
                        <td className="whitespace-nowrap text-small text-fg-3">{formatDateTime(e.createdAt)}</td>
                        <td>
                          <span className={`inline-block whitespace-nowrap rounded-sm px-2 py-0.5 text-small font-medium ring-1 ring-inset ${ACTION_TONE[e.action] ?? 'bg-accent-soft text-accent ring-line'}`}>
                            {label(e.action)}
                          </span>
                        </td>
                        <td className="whitespace-nowrap text-small">
                          <span className="block text-fg-3">{e.targetType}</span>
                          <IdChip id={e.targetId} to={link} />
                        </td>
                        <td><IdChip id={e.adminId} to={`/users/${e.adminId}`} /></td>
                        <td className="max-w-56 text-fg-2">{e.reason ?? <span className="text-fg-3">—</span>}</td>
                        <td><Details value={e.details} /></td>
                      </tr>
                    )
                  })}
                  {log.data.items.length === 0 && <EmptyRow colSpan={6} title="Chưa có mục nhật ký nào phù hợp" />}
                </tbody>
              </table>
            </div>
            <Pagination page={log.data.page} totalPages={log.data.totalPages} totalElements={log.data.totalElements}
              onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
          </>
        )}
      </Card>
    </div>
  )
}
