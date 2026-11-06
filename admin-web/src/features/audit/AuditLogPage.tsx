import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { ErrorBox, Pagination, Spinner } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { AUDIT_ACTIONS, formatDateTime, isUuid, label, shortId } from '../../lib/format'
import type { AdminAuditView, PageResponse } from '../../lib/types'

const TARGET_LINKS: Record<string, (id: string) => string> = {
  USER: id => `/users/${id}`,
  TRANSACTION: id => `/transactions/${id}`,
  SCHEDULED_TRANSFER: () => '/schedules',
}

/** Details are small flat objects (from/to statuses, ids, rule values): render them as "key: value". */
function Details({ value }: { value: Record<string, unknown> | null }) {
  if (!value) return null
  return (
    <ul className="text-xs text-slate-600">
      {Object.entries(value).map(([k, v]) => (
        <li key={k}><span className="text-slate-400">{k}:</span> {typeof v === 'object' && v !== null ? <code className="break-all">{JSON.stringify(v)}</code> : String(v)}</li>
      ))}
    </ul>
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
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Nhật ký admin</h1>
      <p className="text-sm text-slate-500">Mọi thao tác ghi của admin (ai, lúc nào, làm gì, vì sao). Chỉ thêm, không sửa và không xóa được, kể cả ở tầng cơ sở dữ liệu.</p>
      <form onSubmit={search} className="flex flex-wrap items-end gap-2">
        <div className="min-w-72"><label className="field-label" htmlFor="a-target">Đối tượng (ID)</label><input id="a-target" className="input font-mono" value={form.targetId} onChange={e => setForm({ ...form, targetId: e.target.value })} /></div>
        <div className="min-w-72"><label className="field-label" htmlFor="a-admin">Admin (ID)</label><input id="a-admin" className="input font-mono" value={form.adminId} onChange={e => setForm({ ...form, adminId: e.target.value })} /></div>
        <div>
          <label className="field-label" htmlFor="a-action">Hành động</label>
          <select id="a-action" className="input" value={form.action} onChange={e => setForm({ ...form, action: e.target.value })}>
            <option value="">Tất cả</option>
            {AUDIT_ACTIONS.map(a => <option key={a} value={a}>{label(a)}</option>)}
          </select>
        </div>
        <button className="btn btn-primary" type="submit" disabled={badId(form.targetId) || badId(form.adminId)}>Lọc</button>
      </form>

      <ErrorBox error={log.error} />
      {log.isPending ? <Spinner /> : log.data && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white p-3">
          <table className="table">
            <thead><tr><th>Thời điểm</th><th>Admin</th><th>Hành động</th><th>Đối tượng</th><th>Lý do</th><th>Chi tiết</th></tr></thead>
            <tbody>
              {log.data.items.map(e => {
                const link = e.targetId ? TARGET_LINKS[e.targetType]?.(e.targetId) : undefined
                return (
                  <tr key={e.id}>
                    <td className="whitespace-nowrap text-xs">{formatDateTime(e.createdAt)}</td>
                    <td><Link className="font-mono text-xs text-indigo-700 hover:underline" to={`/users/${e.adminId}`} title={e.adminId}>{shortId(e.adminId)}</Link></td>
                    <td>{label(e.action)}</td>
                    <td className="text-xs">
                      <span className="text-slate-500">{e.targetType}</span>{' '}
                      {e.targetId && (link ? <Link className="font-mono text-indigo-700 hover:underline" to={link} title={e.targetId}>{shortId(e.targetId)}</Link>
                        : <span className="font-mono" title={e.targetId}>{shortId(e.targetId)}</span>)}
                    </td>
                    <td className="max-w-56">{e.reason ?? <span className="text-slate-400">—</span>}</td>
                    <td><Details value={e.details} /></td>
                  </tr>
                )
              })}
              {log.data.items.length === 0 && <tr><td colSpan={6} className="text-slate-500">Không có mục nào.</td></tr>}
            </tbody>
          </table>
          <Pagination page={log.data.page} totalPages={log.data.totalPages} totalElements={log.data.totalElements}
            onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
        </div>
      )}
    </div>
  )
}
