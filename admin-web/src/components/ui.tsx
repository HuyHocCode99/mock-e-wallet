import type { ReactNode } from 'react'
import { ApiError } from '../lib/apiClient'
import { label } from '../lib/format'

export function Spinner({ text = 'Đang tải…' }: { text?: string }) {
  return <p className="py-6 text-sm text-slate-500">{text}</p>
}

/** Shows the backend ProblemDetail (detail, code, field errors). Never shows stack traces. */
export function ErrorBox({ error }: { error: unknown }) {
  if (!error) return null
  const api = error instanceof ApiError ? error : null
  const title = api?.status === 403 ? 'Không có quyền thực hiện thao tác này' : 'Có lỗi xảy ra'
  return (
    <div role="alert" className="my-3 rounded-md border border-red-200 bg-red-50 p-3 text-sm text-red-800">
      <p className="font-medium">{title}</p>
      <p>{api?.problem.detail ?? (error instanceof Error ? error.message : String(error))}</p>
      {api && <p className="mt-1 font-mono text-xs text-red-600">{api.code}{api.retryAfter ? ` · thử lại sau ${api.retryAfter}s` : ''}</p>}
      {api?.problem.errors && (
        <ul className="mt-1 list-inside list-disc">
          {Object.entries(api.problem.errors).map(([field, msg]) => <li key={field}>{field}: {msg}</li>)}
        </ul>
      )}
    </div>
  )
}

const BADGE: Record<string, string> = {
  ACTIVE: 'bg-emerald-100 text-emerald-800', COMPLETED: 'bg-emerald-100 text-emerald-800',
  LOCKED: 'bg-red-100 text-red-800', FROZEN: 'bg-sky-100 text-sky-800', FAILED: 'bg-red-100 text-red-800',
  REVERSED: 'bg-amber-100 text-amber-800', PENDING: 'bg-slate-100 text-slate-700', CLOSED: 'bg-slate-200 text-slate-700',
  ADMIN: 'bg-violet-100 text-violet-800', ON: 'bg-emerald-100 text-emerald-800', OFF: 'bg-slate-200 text-slate-600',
  PAUSED: 'bg-amber-100 text-amber-800', CANCELLED: 'bg-slate-200 text-slate-700',
}

export function Badge({ value }: { value: string }) {
  return <span className={`inline-block rounded px-2 py-0.5 text-xs font-medium ${BADGE[value] ?? 'bg-slate-100 text-slate-700'}`}>{label(value)}</span>
}

export function Card({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="rounded-lg border border-slate-200 bg-white p-4 shadow-sm">
      <h2 className="mb-2 text-sm font-medium text-slate-500">{title}</h2>
      {children}
    </section>
  )
}

export function Pagination({ page, totalPages, totalElements, onChange }: {
  page: number; totalPages: number; totalElements: number; onChange: (page: number) => void
}) {
  return (
    <div className="mt-3 flex items-center justify-between text-sm text-slate-600">
      <span>{totalElements} kết quả · trang {totalPages === 0 ? 0 : page + 1}/{totalPages}</span>
      <div className="flex gap-2">
        <button className="btn" disabled={page <= 0} onClick={() => onChange(page - 1)}>← Trước</button>
        <button className="btn" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>Sau →</button>
      </div>
    </div>
  )
}

/** Modal confirmation. The caller generates the idempotency key when opening it. */
export function ConfirmDialog({ open, title, children, confirmLabel, danger, pending, error, confirmDisabled, onConfirm, onCancel }: {
  open: boolean; title: string; children?: ReactNode; confirmLabel: string; danger?: boolean; pending?: boolean
  error?: unknown; confirmDisabled?: boolean; onConfirm: () => void; onCancel: () => void
}) {
  if (!open) return null
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/40 p-4" role="dialog" aria-modal="true" aria-label={title}>
      <div className="w-full max-w-md rounded-lg bg-white p-5 shadow-xl">
        <h3 className="mb-3 text-lg font-semibold">{title}</h3>
        <div className="text-sm text-slate-700">{children}</div>
        <ErrorBox error={error} />
        <div className="mt-4 flex justify-end gap-2">
          <button className="btn" onClick={onCancel} disabled={pending}>Hủy</button>
          <button className={danger ? 'btn btn-danger' : 'btn btn-primary'} onClick={onConfirm} disabled={pending || confirmDisabled}>
            {pending ? 'Đang xử lý…' : confirmLabel}
          </button>
        </div>
      </div>
    </div>
  )
}

/**
 * Optional "why" of an admin action (max 255, stored in the audit log). The reason is part of the
 * request hash, so it is frozen once the request was sent: a retry reuses the SAME idempotency key
 * with the SAME reason. To change it, close the dialog and open it again (new key).
 */
export function ReasonField({ value, onChange, locked, id = 'reason' }: {
  value: string; onChange: (v: string) => void; locked?: boolean; id?: string
}) {
  return (
    <div className="mt-3">
      <label className="field-label" htmlFor={id}>Lý do (không bắt buộc, lưu vào nhật ký admin)</label>
      <textarea id={id} className="input disabled:bg-slate-100" rows={2} maxLength={255} value={value}
        disabled={locked} onChange={e => onChange(e.target.value)} />
    </div>
  )
}
