import { useEffect, useState, type FormEvent, type ReactNode } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../lib/apiClient'
import { label, shortId } from '../lib/format'
import {
  IconAlert, IconArrowDownLeft, IconArrowUpRight, IconCheck, IconChevronLeft, IconChevronRight, IconCopy,
  IconInbox, IconTransfer, IconUndo, IconX,
} from './icons'

// ------------------------------------------------------------------ feedback

export function Spinner({ text = 'Đang tải…' }: { text?: string }) {
  return (
    <div role="status" className="flex items-center justify-center gap-3 py-10 text-sm text-slate-500">
      <span className="size-5 animate-spin rounded-full border-2 border-slate-200 border-t-brand-600" />
      {text}
    </div>
  )
}

export function Skeleton({ className = 'h-4 w-full' }: { className?: string }) {
  return <span className={`block animate-pulse rounded bg-slate-200/80 ${className}`} />
}

/** Placeholder rows while a table loads: same frame as the real table, no layout jump. */
export function TableSkeleton({ rows = 6, cols = 5 }: { rows?: number; cols?: number }) {
  return (
    <div role="status" aria-label="Đang tải" className="divide-y divide-slate-100">
      {Array.from({ length: rows }, (_, r) => (
        <div key={r} className="flex gap-4 px-4 py-3.5">
          {Array.from({ length: cols }, (_, c) => <Skeleton key={c} className={`h-4 ${c === 0 ? 'w-1/4' : 'flex-1'}`} />)}
        </div>
      ))}
    </div>
  )
}

/** Shows the backend ProblemDetail (detail, code, field errors). Never shows stack traces. */
export function ErrorBox({ error }: { error: unknown }) {
  if (!error) return null
  const api = error instanceof ApiError ? error : null
  const title = api?.status === 403 ? 'Không có quyền thực hiện thao tác này' : 'Có lỗi xảy ra'
  return (
    <div role="alert" className="my-3 flex gap-3 rounded-xl border border-rose-200 bg-rose-50 p-4 text-sm text-rose-900">
      <IconAlert className="mt-0.5 size-5 shrink-0 text-rose-600" />
      <div className="min-w-0">
        <p className="font-semibold">{title}</p>
        <p className="mt-0.5">{api?.problem.detail ?? (error instanceof Error ? error.message : String(error))}</p>
        {api && <p className="mt-1 font-mono text-xs text-rose-700">{api.code}{api.retryAfter ? ` · thử lại sau ${api.retryAfter}s` : ''}</p>}
        {api?.problem.errors && (
          <ul className="mt-1 list-inside list-disc">
            {Object.entries(api.problem.errors).map(([field, msg]) => <li key={field}>{field}: {msg}</li>)}
          </ul>
        )}
      </div>
    </div>
  )
}

/** Inside a table body: one full-width row with an icon and a short explanation. */
export function EmptyRow({ colSpan, title, hint }: { colSpan: number; title: string; hint?: string }) {
  return (
    <tr>
      <td colSpan={colSpan} className="py-12 text-center">
        <IconInbox className="mx-auto size-8 text-slate-300" />
        <p className="mt-2 text-sm font-medium text-slate-600">{title}</p>
        {hint && <p className="mt-0.5 text-xs text-slate-500">{hint}</p>}
      </td>
    </tr>
  )
}

// ------------------------------------------------------------------ status

type Tone = 'green' | 'red' | 'amber' | 'sky' | 'violet' | 'slate' | 'brand'

const TONE: Record<Tone, { badge: string; dot: string }> = {
  green: { badge: 'bg-emerald-50 text-emerald-700 ring-emerald-600/20', dot: 'bg-emerald-500' },
  red: { badge: 'bg-rose-50 text-rose-700 ring-rose-600/20', dot: 'bg-rose-500' },
  amber: { badge: 'bg-amber-50 text-amber-800 ring-amber-600/25', dot: 'bg-amber-500' },
  sky: { badge: 'bg-sky-50 text-sky-700 ring-sky-600/20', dot: 'bg-sky-500' },
  violet: { badge: 'bg-violet-50 text-violet-700 ring-violet-600/20', dot: 'bg-violet-500' },
  brand: { badge: 'bg-brand-50 text-brand-700 ring-brand-600/20', dot: 'bg-brand-500' },
  slate: { badge: 'bg-slate-100 text-slate-600 ring-slate-500/20', dot: 'bg-slate-400' },
}

const STATUS_TONE: Record<string, Tone> = {
  ACTIVE: 'green', COMPLETED: 'green', ON: 'green', PUBLISHED: 'green',
  LOCKED: 'red', FAILED: 'red',
  REVERSED: 'amber', PAUSED: 'amber', PENDING: 'amber',
  FROZEN: 'sky', ADMIN: 'violet', MERCHANT: 'brand',
  CLOSED: 'slate', CANCELLED: 'slate', OFF: 'slate', USER: 'slate',
}

/** Status pill: colored dot + Vietnamese label, so the state never relies on color alone. */
export function Badge({ value }: { value: string }) {
  const tone = TONE[STATUS_TONE[value] ?? 'slate']
  return (
    <span className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-full px-2 py-0.5 text-xs font-medium ring-1 ring-inset ${tone.badge}`}>
      <span className={`size-1.5 rounded-full ${tone.dot}`} />
      {label(value)}
    </span>
  )
}

const TX_TYPE: Record<string, { icon: (p: { className?: string }) => ReactNode; className: string }> = {
  CASH_IN: { icon: IconArrowDownLeft, className: 'bg-emerald-50 text-emerald-600' },
  CASH_OUT: { icon: IconArrowUpRight, className: 'bg-amber-50 text-amber-600' },
  TRANSFER: { icon: IconTransfer, className: 'bg-brand-50 text-brand-600' },
  REVERSAL: { icon: IconUndo, className: 'bg-rose-50 text-rose-600' },
}

/** Transaction type with its icon (direction of money), e.g. "Nạp tiền". */
export function TxType({ type }: { type: string }) {
  const t = TX_TYPE[type]
  const Icon = t?.icon
  return (
    <span className="inline-flex items-center gap-2 whitespace-nowrap">
      {Icon && <span className={`grid size-7 place-items-center rounded-lg ${t.className}`}><Icon className="size-4" /></span>}
      <span className="font-medium text-slate-800">{label(type)}</span>
    </span>
  )
}

// ------------------------------------------------------------------ layout pieces

export function PageHeader({ title, description, actions, back }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; back?: { to: string; label: string }
}) {
  return (
    <header className="mb-6">
      {back && (
        <Link to={back.to} className="mb-2 inline-flex items-center gap-1 text-sm font-medium text-slate-500 hover:text-brand-700">
          <IconChevronLeft className="size-4" />{back.label}
        </Link>
      )}
      <div className="flex flex-wrap items-start justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">{title}</h1>
          {description && <div className="mt-1 max-w-3xl text-sm text-slate-500">{description}</div>}
        </div>
        {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
      </div>
    </header>
  )
}

export function Card({ title, description, actions, children, flush, className = '' }: {
  title?: ReactNode; description?: ReactNode; actions?: ReactNode; children: ReactNode
  /** No body padding: for tables that run edge to edge. */
  flush?: boolean; className?: string
}) {
  const hasHeader = title || description || actions
  return (
    <section className={`overflow-hidden rounded-xl border border-slate-200 bg-white shadow-card ${className}`}>
      {hasHeader && (
        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-slate-100 px-5 py-4">
          <div className="min-w-0">
            {title && <h2 className="text-sm font-semibold text-slate-900">{title}</h2>}
            {description && <div className="mt-0.5 text-xs text-slate-500">{description}</div>}
          </div>
          {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
        </div>
      )}
      <div className={flush ? '' : 'p-5'}>{children}</div>
    </section>
  )
}

/** Filter row above a list: fields wrap, the action buttons stay at the end. */
export function FilterBar({ children, onSubmit }: { children: ReactNode; onSubmit: (e: FormEvent) => void }) {
  return (
    <form onSubmit={onSubmit} className="mb-4 flex flex-wrap items-end gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-card">
      {children}
    </form>
  )
}

export function Field({ label: text, htmlFor, children, className = '' }: { label: string; htmlFor: string; children: ReactNode; className?: string }) {
  return (
    <div className={className}>
      <label className="field-label" htmlFor={htmlFor}>{text}</label>
      {children}
    </div>
  )
}

export function StatCard({ label: text, value, hint, icon, tone = 'brand' }: {
  label: string; value: ReactNode; hint?: ReactNode; icon: ReactNode; tone?: 'brand' | 'green' | 'red' | 'sky' | 'amber'
}) {
  const iconTone = {
    brand: 'bg-brand-50 text-brand-600', green: 'bg-emerald-50 text-emerald-600', red: 'bg-rose-50 text-rose-600',
    sky: 'bg-sky-50 text-sky-600', amber: 'bg-amber-50 text-amber-600',
  }[tone]
  return (
    <section className="rounded-xl border border-slate-200 bg-white p-5 shadow-card">
      <div className="flex items-start justify-between gap-3">
        <p className="text-sm font-medium text-slate-500">{text}</p>
        <span className={`grid size-9 shrink-0 place-items-center rounded-lg ${iconTone}`}>{icon}</span>
      </div>
      <p className="mt-2 text-2xl font-semibold tracking-tight text-slate-900">{value}</p>
      {hint && <div className="mt-1 text-xs text-slate-500">{hint}</div>}
    </section>
  )
}

/** Label / value pairs of a detail page: <DetailList><DetailRow label="…">value</DetailRow></DetailList>. */
export function DetailList({ children }: { children: ReactNode }) {
  return <dl className="divide-y divide-slate-100">{children}</dl>
}

export function DetailRow({ label: text, children }: { label: string; children: ReactNode }) {
  return (
    <div className="grid grid-cols-3 gap-3 py-2.5 text-sm">
      <dt className="text-slate-500">{text}</dt>
      <dd className="col-span-2 min-w-0 break-words text-slate-900">{children}</dd>
    </div>
  )
}

export function Avatar({ name }: { name: string }) {
  const initials = name.trim().split(/\s+/).slice(-2).map(w => w[0]?.toUpperCase() ?? '').join('') || '?'
  return <span className="grid size-8 shrink-0 place-items-center rounded-full bg-brand-100 text-xs font-semibold text-brand-700">{initials}</span>
}

/** First 8 chars of a UUID (full id on hover) with a copy button; optionally a link. */
export function IdChip({ id, to }: { id: string | null | undefined; to?: string }) {
  const [copied, setCopied] = useState(false)
  if (!id) return <span className="text-slate-400">—</span>
  const text = <span className="font-mono text-xs" title={id}>{shortId(id)}</span>
  return (
    <span className="inline-flex items-center gap-1">
      {to ? <Link className="link" to={to} onClick={e => e.stopPropagation()}>{text}</Link> : <span className="text-slate-600">{text}</span>}
      <button type="button" aria-label={`Sao chép ${id}`} title="Sao chép"
        className="rounded p-0.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
        onClick={e => {
          e.stopPropagation()
          void navigator.clipboard?.writeText(id).then(() => { setCopied(true); setTimeout(() => setCopied(false), 1200) })
        }}>
        {copied ? <IconCheck className="size-3.5 text-emerald-600" /> : <IconCopy className="size-3.5" />}
      </button>
    </span>
  )
}

export function Pagination({ page, totalPages, totalElements, onChange }: {
  page: number; totalPages: number; totalElements: number; onChange: (page: number) => void
}) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 px-4 py-3 text-sm text-slate-600">
      <span><b className="font-semibold text-slate-900">{totalElements.toLocaleString('vi-VN')}</b> kết quả</span>
      <div className="flex items-center gap-2">
        <span className="text-xs text-slate-500">Trang {totalPages === 0 ? 0 : page + 1} / {totalPages}</span>
        <button className="btn btn-sm" aria-label="Trang trước" disabled={page <= 0} onClick={() => onChange(page - 1)}><IconChevronLeft /></button>
        <button className="btn btn-sm" aria-label="Trang sau" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}><IconChevronRight /></button>
      </div>
    </div>
  )
}

// ------------------------------------------------------------------ dialogs

/** Modal confirmation. The caller generates the idempotency key when opening it. Esc closes it (unless busy). */
export function ConfirmDialog({ open, title, children, confirmLabel, danger, pending, error, confirmDisabled, onConfirm, onCancel }: {
  open: boolean; title: string; children?: ReactNode; confirmLabel: string; danger?: boolean; pending?: boolean
  error?: unknown; confirmDisabled?: boolean; onConfirm: () => void; onCancel: () => void
}) {
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !pending) onCancel() }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [open, pending, onCancel])

  if (!open) return null
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4" role="dialog" aria-modal="true" aria-label={title}>
      <div className="absolute inset-0 bg-slate-900/40 backdrop-blur-[2px]" onClick={() => !pending && onCancel()} />
      <div className="relative max-h-[90vh] w-full max-w-lg overflow-y-auto rounded-2xl bg-white shadow-2xl">
        <div className="flex items-start gap-3 px-6 pt-6">
          {danger && <span className="grid size-10 shrink-0 place-items-center rounded-full bg-rose-50 text-rose-600"><IconAlert /></span>}
          <h3 className="flex-1 pt-1.5 text-lg font-semibold text-slate-900">{title}</h3>
          <button type="button" className="rounded-lg p-1 text-slate-400 hover:bg-slate-100 hover:text-slate-700" aria-label="Đóng"
            onClick={onCancel} disabled={pending}><IconX /></button>
        </div>
        <div className="px-6 pb-2 pt-3 text-sm text-slate-700">{children}<ErrorBox error={error} /></div>
        <div className="mt-2 flex justify-end gap-2 border-t border-slate-100 bg-slate-50 px-6 py-4">
          <button className="btn" onClick={onCancel} disabled={pending}>Hủy</button>
          <button className={danger ? 'btn btn-danger' : 'btn btn-primary'} onClick={onConfirm} disabled={pending || confirmDisabled}>
            {pending && <span className="size-4 animate-spin rounded-full border-2 border-white/40 border-t-white" />}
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
    <div className="mt-4">
      <label className="field-label" htmlFor={id}>Lý do (không bắt buộc, lưu vào nhật ký admin)</label>
      <textarea id={id} className="input" rows={2} maxLength={255} value={value}
        disabled={locked} onChange={e => onChange(e.target.value)} placeholder="vd: Khách hàng yêu cầu qua hotline" />
      {locked && <p className="mt-1 text-xs text-slate-500">Đã gửi một lần nên lý do được giữ nguyên khi thử lại. Muốn sửa: đóng và mở lại hộp thoại.</p>}
    </div>
  )
}
