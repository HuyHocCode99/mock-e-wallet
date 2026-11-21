import { useEffect, useState, useSyncExternalStore, type FormEvent, type ReactNode } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../lib/apiClient'
import { label, shortId } from '../lib/format'
import { dismissToast, getToasts, subscribeToasts } from './toast'
import {
  IconAlert, IconArrowDownLeft, IconArrowUpRight, IconCheck, IconCheckCircle, IconChevronLeft, IconChevronRight, IconCopy,
  IconInbox, IconTransfer, IconUndo, IconX, IconXCircle,
} from './icons'

// ------------------------------------------------------------------ feedback

export function Spinner({ text = 'Đang tải…' }: { text?: string }) {
  return (
    <div role="status" className="flex items-center justify-center gap-3 py-16 text-sm text-stone-500">
      <span className="size-5 animate-spin rounded-full border-2 border-stone-200 border-t-ink-900" />
      {text}
    </div>
  )
}

export function Skeleton({ className = 'h-4 w-full' }: { className?: string }) {
  return <span className={`block animate-pulse rounded bg-stone-200/80 ${className}`} />
}

/** Placeholder rows while a table loads: same frame as the real table, no layout jump. */
export function TableSkeleton({ rows = 6, cols = 5 }: { rows?: number; cols?: number }) {
  return (
    <div role="status" aria-label="Đang tải" className="divide-y divide-stone-100">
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
  const title = api?.status === 403 ? 'Không có quyền thực hiện thao tác này'
    : api?.status === 404 ? 'Không tìm thấy'
      : api?.status === 0 ? 'Mất kết nối tới máy chủ' : 'Có lỗi xảy ra'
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
      <td colSpan={colSpan} className="py-14 text-center">
        <IconInbox className="mx-auto size-8 text-stone-300" />
        <p className="mt-2 text-sm font-medium text-stone-600">{title}</p>
        {hint && <p className="mt-0.5 text-xs text-stone-500">{hint}</p>}
      </td>
    </tr>
  )
}

// ------------------------------------------------------------------ toasts

export function Toaster() {
  const list = useSyncExternalStore(subscribeToasts, getToasts)
  return (
    <div className="pointer-events-none fixed bottom-4 right-4 z-[60] flex w-[min(24rem,calc(100vw-2rem))] flex-col gap-2" aria-live="polite">
      {list.map(t => (
        <div key={t.id} className="pointer-events-auto flex animate-rise gap-3 rounded-xl bg-ink-900 p-4 text-sm text-white shadow-pop">
          {t.tone === 'error' ? <IconXCircle className="size-5 shrink-0 text-rose-400" />
            : <IconCheckCircle className={`size-5 shrink-0 ${t.tone === 'success' ? 'text-emerald-400' : 'text-brass-300'}`} />}
          <div className="min-w-0 flex-1">
            <p className="font-medium">{t.title}</p>
            {t.text && <div className="mt-0.5 text-white/70">{t.text}</div>}
          </div>
          <button className="-m-1 rounded p-1 text-white/50 hover:bg-white/10 hover:text-white" aria-label="Đóng thông báo"
            onClick={() => dismissToast(t.id)}><IconX className="size-4" /></button>
        </div>
      ))}
    </div>
  )
}

// ------------------------------------------------------------------ status

type Tone = 'green' | 'red' | 'amber' | 'sky' | 'violet' | 'stone' | 'brand' | 'brass'

const TONE: Record<Tone, { badge: string; dot: string }> = {
  green: { badge: 'bg-emerald-50 text-emerald-800 ring-emerald-600/20', dot: 'bg-emerald-500' },
  red: { badge: 'bg-rose-50 text-rose-800 ring-rose-600/20', dot: 'bg-rose-500' },
  amber: { badge: 'bg-amber-50 text-amber-900 ring-amber-600/25', dot: 'bg-amber-500' },
  sky: { badge: 'bg-sky-50 text-sky-800 ring-sky-600/20', dot: 'bg-sky-500' },
  violet: { badge: 'bg-violet-50 text-violet-800 ring-violet-600/20', dot: 'bg-violet-500' },
  brand: { badge: 'bg-brand-50 text-brand-700 ring-brand-600/20', dot: 'bg-brand-500' },
  brass: { badge: 'bg-brass-50 text-brass-700 ring-brass-500/30', dot: 'bg-brass-500' },
  stone: { badge: 'bg-stone-100 text-stone-700 ring-stone-500/20', dot: 'bg-stone-400' },
}

const STATUS_TONE: Record<string, Tone> = {
  ACTIVE: 'green', COMPLETED: 'green', ON: 'green', PUBLISHED: 'green',
  LOCKED: 'red', FAILED: 'red',
  REVERSED: 'amber', PAUSED: 'amber', PENDING: 'amber', PROCESSING: 'sky',
  FROZEN: 'sky', ADMIN: 'violet', MERCHANT: 'brass', SYSTEM: 'brand',
  CLOSED: 'stone', CANCELLED: 'stone', OFF: 'stone', USER: 'stone',
}

/** Status pill: colored dot + Vietnamese label, so the state never relies on color alone. */
export function Badge({ value, text }: { value: string; text?: string }) {
  const tone = TONE[STATUS_TONE[value] ?? 'stone']
  return (
    <span className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-full px-2 py-0.5 font-sans text-xs font-medium tracking-normal ring-1 ring-inset ${tone.badge}`}>
      <span className={`size-1.5 rounded-full ${tone.dot}`} />
      {text ?? label(value)}
    </span>
  )
}

const TX_TYPE: Record<string, { icon: (p: { className?: string }) => ReactNode; className: string }> = {
  CASH_IN: { icon: IconArrowDownLeft, className: 'bg-emerald-50 text-emerald-700 ring-emerald-600/15' },
  CASH_OUT: { icon: IconArrowUpRight, className: 'bg-amber-50 text-amber-700 ring-amber-600/20' },
  TRANSFER: { icon: IconTransfer, className: 'bg-brand-50 text-brand-700 ring-brand-600/15' },
  REVERSAL: { icon: IconUndo, className: 'bg-rose-50 text-rose-700 ring-rose-600/15' },
}

/** Transaction type with its icon (direction of money), e.g. "Nạp tiền". */
export function TxType({ type, compact }: { type: string; compact?: boolean }) {
  const t = TX_TYPE[type]
  const Icon = t?.icon
  return (
    <span className="inline-flex items-center gap-2 whitespace-nowrap">
      {Icon && <span className={`grid size-7 place-items-center rounded-lg ring-1 ring-inset ${t.className}`}><Icon className="size-4" /></span>}
      {!compact && <span className="font-medium text-stone-800">{label(type)}</span>}
    </span>
  )
}

// ------------------------------------------------------------------ layout pieces

/** Page title in the book serif, with a short brass rule: the "ledger heading" of every page. */
export function PageHeader({ title, description, actions, back, eyebrow }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; back?: { to: string; label: string }; eyebrow?: ReactNode
}) {
  return (
    <header className="mb-7">
      {back && (
        <Link to={back.to} className="mb-3 inline-flex items-center gap-1 text-sm font-medium text-stone-500 hover:text-ink-900">
          <IconChevronLeft className="size-4" />{back.label}
        </Link>
      )}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          {eyebrow && <p className="eyebrow mb-1.5">{eyebrow}</p>}
          <h1 className="display text-[1.75rem] leading-tight text-ink-900 sm:text-3xl">{title}</h1>
          <span aria-hidden="true" className="mt-3 block h-0.5 w-12 rounded-full bg-brass-500" />
          {description && <div className="mt-3 max-w-3xl text-sm leading-relaxed text-stone-600">{description}</div>}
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
    <section className={`overflow-hidden rounded-xl border border-stone-200 bg-white shadow-card ${className}`}>
      {hasHeader && (
        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-stone-100 px-5 py-4">
          <div className="min-w-0">
            {title && <h2 className="text-[15px] font-semibold text-ink-900">{title}</h2>}
            {description && <div className="mt-0.5 text-xs leading-relaxed text-stone-500">{description}</div>}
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
    <form onSubmit={onSubmit} className="mb-4 flex flex-wrap items-end gap-3 rounded-xl border border-stone-200 bg-white p-4 shadow-card">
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

const STAT_TONE = {
  brand: 'text-brand-600', green: 'text-emerald-600', red: 'text-rose-600', sky: 'text-sky-600', amber: 'text-amber-600', brass: 'text-brass-600',
} as const

/** A key figure: small caps label, large tabular number, one line of context. */
export function StatCard({ label: text, value, hint, icon, tone = 'brand', to }: {
  label: string; value: ReactNode; hint?: ReactNode; icon: ReactNode; tone?: keyof typeof STAT_TONE; to?: string
}) {
  const body = (
    <>
      <div className="flex items-center justify-between gap-3">
        <p className="eyebrow">{text}</p>
        <span className={`[&>svg]:size-5 ${STAT_TONE[tone]}`}>{icon}</span>
      </div>
      <p className="figures mt-3 truncate pb-0.5 text-[1.65rem] font-semibold leading-tight tracking-tight text-ink-900">{value}</p>
      {hint && <div className="mt-2 text-xs text-stone-500">{hint}</div>}
    </>
  )
  const cls = 'block rounded-xl border border-stone-200 bg-white p-5 shadow-card'
  return to ? <Link to={to} className={`${cls} transition-colors hover:border-stone-300 hover:bg-stone-50/60`}>{body}</Link> : <section className={cls}>{body}</section>
}

/** Label / value pairs of a detail page: <DetailList><DetailRow label="…">value</DetailRow></DetailList>. */
export function DetailList({ children }: { children: ReactNode }) {
  return <dl className="divide-y divide-stone-100">{children}</dl>
}

export function DetailRow({ label: text, children }: { label: string; children: ReactNode }) {
  return (
    <div className="grid grid-cols-3 gap-3 py-2.5 text-sm">
      <dt className="text-stone-500">{text}</dt>
      <dd className="col-span-2 min-w-0 break-words text-stone-900">{children}</dd>
    </div>
  )
}

export function Avatar({ name, size = 'md' }: { name: string; size?: 'md' | 'lg' }) {
  const initials = name.trim().split(/\s+/).slice(-2).map(w => w[0]?.toUpperCase() ?? '').join('') || '?'
  const cls = size === 'lg' ? 'size-12 text-base' : 'size-8 text-xs'
  return <span className={`grid shrink-0 place-items-center rounded-full bg-ink-900 font-semibold text-brass-100 ${cls}`}>{initials}</span>
}

/** First 8 chars of a UUID (full id on hover) with a copy button; optionally a link. */
export function IdChip({ id, to }: { id: string | null | undefined; to?: string }) {
  const [copied, setCopied] = useState(false)
  if (!id) return <span className="text-stone-400">—</span>
  const text = <span className="font-mono text-xs" title={id}>{shortId(id)}</span>
  return (
    <span className="inline-flex items-center gap-1">
      {to ? <Link className="link" to={to} onClick={e => e.stopPropagation()}>{text}</Link> : <span className="text-stone-600">{text}</span>}
      <button type="button" aria-label={`Sao chép ${id}`} title="Sao chép"
        className="rounded p-0.5 text-stone-400 hover:bg-stone-100 hover:text-stone-700"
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
    <div className="flex flex-wrap items-center justify-between gap-3 border-t border-stone-100 bg-stone-50/50 px-4 py-3 text-sm text-stone-600">
      <span><b className="figures font-semibold text-ink-900">{totalElements.toLocaleString('vi-VN')}</b> kết quả</span>
      <div className="flex items-center gap-2">
        <span className="figures text-xs text-stone-500">Trang {totalPages === 0 ? 0 : page + 1} / {totalPages}</span>
        <button className="btn btn-sm" aria-label="Trang trước" disabled={page <= 0} onClick={() => onChange(page - 1)}><IconChevronLeft /></button>
        <button className="btn btn-sm" aria-label="Trang sau" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}><IconChevronRight /></button>
      </div>
    </div>
  )
}

/** Segmented tabs that drive a list filter. `value` '' means "all". */
export function Segmented<T extends string>({ value, options, onChange, ariaLabel }: {
  value: T; options: { value: T; label: string; count?: number }[]; onChange: (v: T) => void; ariaLabel: string
}) {
  return (
    <div className="segmented" role="group" aria-label={ariaLabel}>
      {options.map(o => (
        <button key={o.value} type="button" aria-pressed={value === o.value} onClick={() => onChange(o.value)}>
          {o.label}
          {o.count !== undefined && <span className={`count ${value === o.value ? 'bg-white/15 text-white' : 'bg-stone-100 text-stone-600'}`}>{o.count.toLocaleString('vi-VN')}</span>}
        </button>
      ))}
    </div>
  )
}

// ------------------------------------------------------------------ dialogs

/** Modal confirmation. The caller generates the idempotency key when opening it. Esc closes it (unless busy). */
export function ConfirmDialog({ open, title, children, confirmLabel, danger, pending, error, confirmDisabled, onConfirm, onCancel, icon }: {
  open: boolean; title: string; children?: ReactNode; confirmLabel: string; danger?: boolean; pending?: boolean
  error?: unknown; confirmDisabled?: boolean; onConfirm: () => void; onCancel: () => void; icon?: ReactNode
}) {
  useEffect(() => {
    if (!open) return
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !pending) onCancel() }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [open, pending, onCancel])

  if (!open) return null
  const badge = icon ?? (danger ? <IconAlert /> : null)
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4" role="dialog" aria-modal="true" aria-label={title}>
      <div className="absolute inset-0 bg-ink-950/50 backdrop-blur-[2px]" onClick={() => !pending && onCancel()} />
      <div className="relative max-h-[90vh] w-full max-w-lg animate-rise overflow-y-auto rounded-2xl bg-white shadow-pop">
        <div className="flex items-start gap-3 px-6 pt-6">
          {badge && <span className={`grid size-10 shrink-0 place-items-center rounded-full ${danger ? 'bg-rose-50 text-rose-700' : 'bg-brass-50 text-brass-700'}`}>{badge}</span>}
          <h3 className="display flex-1 pt-1.5 text-xl text-ink-900">{title}</h3>
          <button type="button" className="rounded-lg p-1 text-stone-400 hover:bg-stone-100 hover:text-stone-700" aria-label="Đóng"
            onClick={onCancel} disabled={pending}><IconX /></button>
        </div>
        <div className="px-6 pb-2 pt-3 text-sm leading-relaxed text-stone-700">{children}<ErrorBox error={error} /></div>
        <div className="mt-2 flex justify-end gap-2 border-t border-stone-100 bg-stone-50 px-6 py-4">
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
export function ReasonField({ value, onChange, locked, id = 'reason', required }: {
  value: string; onChange: (v: string) => void; locked?: boolean; id?: string; required?: boolean
}) {
  return (
    <div className="mt-4">
      <label className="field-label" htmlFor={id}>
        {required ? 'Lý do (bắt buộc)' : 'Lý do (không bắt buộc, lưu vào nhật ký admin)'}
      </label>
      <textarea id={id} className="input" rows={2} maxLength={255} value={value}
        disabled={locked} onChange={e => onChange(e.target.value)} placeholder="vd: Khách hàng yêu cầu qua hotline" />
      <div className="mt-1 flex justify-between gap-3 text-xs text-stone-500">
        <span>{locked ? 'Đã gửi một lần nên lý do được giữ nguyên khi thử lại. Muốn sửa: đóng và mở lại hộp thoại.' : ''}</span>
        <span className="figures shrink-0">{value.length}/255</span>
      </div>
    </div>
  )
}
