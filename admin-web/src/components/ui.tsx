import { useEffect, useId, useRef, useState, useSyncExternalStore, type FormEvent, type ReactNode } from 'react'
import { Link } from 'react-router'
import { ApiError } from '../lib/apiClient'
import { label, shortId } from '../lib/format'
import { dismissToast, getToasts, subscribeToasts } from './toast'
import {
  IconAlert, IconArrowDownLeft, IconArrowUpRight, IconCheck, IconCheckCircle, IconChevronLeft, IconChevronRight, IconClock, IconCopy,
  IconInbox, IconLock, IconMinusCircle, IconPause, IconSnowflake, IconTransfer, IconUndo, IconX, IconXCircle,
} from './icons'

// ------------------------------------------------------------------ feedback

export function Spinner({ text = 'Đang tải…' }: { text?: string }) {
  return (
    <div role="status" className="flex items-center justify-center gap-3 py-16 text-fg-2">
      <span className="size-5 animate-spin rounded-full border-2 border-line border-t-accent" />
      {text}
    </div>
  )
}

export function Skeleton({ className = 'h-4 w-full' }: { className?: string }) {
  return <span className={`block animate-breathe rounded-xs bg-raised ${className}`} />
}

/** Placeholder rows while a table loads: same frame as the real table, no layout jump. */
export function TableSkeleton({ rows = 6, cols = 5 }: { rows?: number; cols?: number }) {
  return (
    <div role="status" aria-label="Đang tải" className="divide-y divide-line">
      {Array.from({ length: rows }, (_, r) => (
        <div key={r} className="flex h-12 items-center gap-4 px-4">
          {Array.from({ length: cols }, (_, c) => <Skeleton key={c} className={`h-3.5 ${c === 0 ? 'w-1/4' : 'flex-1'}`} />)}
        </div>
      ))}
    </div>
  )
}

/** What the admin can do about an error, by HTTP status: an error always says what happened and what next. */
function nextStep(api: ApiError | null): string | null {
  if (!api) return null
  if (api.status === 0) return api.code === 'TIMEOUT'
    ? 'Thử lại: thao tác ghi dùng lại cùng khóa nên không bị thực hiện hai lần.'
    : 'Kiểm tra backend đang chạy và mạng còn kết nối, rồi thử lại.'
  if (api.status === 403) return 'Tài khoản này không được phép làm thao tác này.'
  if (api.status === 404) return 'Mã có thể sai hoặc dữ liệu đã bị xóa. Tra cứu lại bằng ô tìm kiếm phía trên.'
  if (api.status === 409) return 'Dữ liệu vừa thay đổi hoặc đang bận. Tải lại trang rồi thử lại.'
  if (api.status === 429) return api.retryAfter ? `Thử lại sau ${api.retryAfter} giây.` : 'Đợi một lúc rồi thử lại.'
  if (api.status >= 500) return 'Máy chủ gặp lỗi. Thử lại sau; nếu còn lỗi, xem log backend.'
  return null
}

/** Error state: the backend ProblemDetail (detail, field errors) plus the next step. Never a stack trace. */
export function ErrorBox({ error }: { error: unknown }) {
  if (!error) return null
  const api = error instanceof ApiError ? error : null
  const title = api?.status === 403 ? 'Không có quyền thực hiện thao tác này'
    : api?.status === 404 ? 'Không tìm thấy dữ liệu'
      : api?.status === 0 ? (api.code === 'TIMEOUT' ? 'Máy chủ không phản hồi kịp' : 'Không kết nối được máy chủ API')
        : api?.problem.title ?? 'Thao tác không thành công'
  const step = nextStep(api)
  return (
    <div role="alert" className="my-3 flex gap-3 rounded-md border border-danger/50 bg-danger-soft p-4">
      <IconAlert className="mt-0.5 size-5 shrink-0 text-danger" />
      <div className="min-w-0 space-y-1">
        <p className="font-semibold text-fg">{title}</p>
        <p className="text-fg-2">{api?.problem.detail ?? (error instanceof Error ? error.message : String(error))}</p>
        {api?.problem.errors && (
          <ul className="list-inside list-disc text-fg-2">
            {Object.entries(api.problem.errors).map(([field, msg]) => <li key={field}>{field}: {msg}</li>)}
          </ul>
        )}
        {step && <p className="text-fg">{step}</p>}
        {api && <p className="text-small text-fg-3">Mã lỗi {api.code}</p>}
      </div>
    </div>
  )
}

/** Empty state outside a table: what is empty, and the next action. */
export function EmptyState({ title, hint, action }: { title: string; hint?: ReactNode; action?: ReactNode }) {
  return (
    <div className="px-6 py-14 text-center">
      <IconInbox className="mx-auto size-7 text-fg-3" />
      <p className="mt-3 font-medium text-fg">{title}</p>
      {hint && <p className="mx-auto mt-1 max-w-[52ch] text-label text-fg-2">{hint}</p>}
      {action && <div className="mt-4 flex justify-center">{action}</div>}
    </div>
  )
}

/** Inside a table body: one full-width row holding an EmptyState. */
export function EmptyRow({ colSpan, title, hint, action }: { colSpan: number; title: string; hint?: string; action?: ReactNode }) {
  return (
    <tr>
      <td colSpan={colSpan} className="h-auto! border-b-0!"><EmptyState title={title} hint={hint} action={action} /></td>
    </tr>
  )
}

// ------------------------------------------------------------------ toasts

export function Toaster() {
  const list = useSyncExternalStore(subscribeToasts, getToasts)
  return (
    <div className="pointer-events-none fixed bottom-4 right-4 z-[60] flex w-[min(24rem,calc(100vw-2rem))] flex-col gap-2" aria-live="polite">
      {list.map(t => (
        <div key={t.id} role={t.tone === 'error' ? 'alert' : 'status'}
          className="pointer-events-auto flex animate-toast gap-3 rounded-md bg-raised p-4 shadow-overlay">
          {t.tone === 'error' ? <IconXCircle className="size-5 shrink-0 text-danger" />
            : <IconCheckCircle className={`size-5 shrink-0 ${t.tone === 'success' ? 'text-ok' : 'text-accent'}`} />}
          <div className="min-w-0 flex-1">
            <p className="font-medium text-fg">{t.title}</p>
            {t.text && <div className="mt-0.5 text-label text-fg-2">{t.text}</div>}
          </div>
          <button className="-m-1 grid size-7 place-items-center rounded-xs text-fg-3 hover:bg-surface hover:text-fg" aria-label="Đóng thông báo"
            onClick={() => dismissToast(t.id)}><IconX className="size-4" /></button>
        </div>
      ))}
    </div>
  )
}

// ------------------------------------------------------------------ status

type Tone = 'ok' | 'danger' | 'warn' | 'accent' | 'neutral'
type IconC = (p: { className?: string }) => ReactNode

const TONE: Record<Tone, string> = {
  ok: 'bg-ok-soft text-ok',
  danger: 'bg-danger-soft text-danger',
  warn: 'bg-warn-soft text-warn',
  accent: 'bg-accent-soft text-accent',
  neutral: 'bg-raised text-fg-2',
}

/** Each state gets its own SHAPE as well as a color and a word, so it never relies on color alone. */
const STATUS: Record<string, { tone: Tone; icon?: IconC }> = {
  ACTIVE: { tone: 'ok', icon: IconCheckCircle }, COMPLETED: { tone: 'ok', icon: IconCheckCircle },
  PUBLISHED: { tone: 'ok', icon: IconCheckCircle }, ON: { tone: 'ok', icon: IconCheckCircle },
  FAILED: { tone: 'danger', icon: IconXCircle }, LOCKED: { tone: 'danger', icon: IconLock },
  PENDING: { tone: 'warn', icon: IconClock }, PROCESSING: { tone: 'accent', icon: IconClock },
  REVERSED: { tone: 'warn', icon: IconUndo }, PAUSED: { tone: 'warn', icon: IconPause },
  FROZEN: { tone: 'accent', icon: IconSnowflake },
  CLOSED: { tone: 'neutral', icon: IconMinusCircle }, CANCELLED: { tone: 'neutral', icon: IconMinusCircle },
  OFF: { tone: 'neutral', icon: IconMinusCircle },
  // Roles and wallet kinds are categories, not states: plain text badges.
  ADMIN: { tone: 'accent' }, MERCHANT: { tone: 'neutral' }, USER: { tone: 'neutral' }, SYSTEM: { tone: 'neutral' },
}

/** Status badge: shape + Vietnamese word + tint. */
export function Badge({ value, text }: { value: string; text?: string }) {
  const s = STATUS[value] ?? { tone: 'neutral' as const }
  const Icon = s.icon
  return (
    <span className={`inline-flex items-center gap-1 whitespace-nowrap rounded-xs py-0.5 text-label font-medium ${Icon ? 'pl-1 pr-1.5' : 'px-1.5'} ${TONE[s.tone]}`}>
      {Icon && <Icon className="size-3.5" />}
      {text ?? label(value)}
    </span>
  )
}

const TX_TYPE: Record<string, IconC> = {
  CASH_IN: IconArrowDownLeft, CASH_OUT: IconArrowUpRight, TRANSFER: IconTransfer, REVERSAL: IconUndo,
}

/** Transaction type with the direction of money as its icon, e.g. "Nạp tiền". Neutral color: a type is not a state. */
export function TxType({ type, compact }: { type: string; compact?: boolean }) {
  const Icon = TX_TYPE[type]
  return (
    <span className="inline-flex items-center gap-2 whitespace-nowrap">
      {Icon && <span className="grid size-7 place-items-center rounded-sm border border-line text-fg-2"><Icon className="size-4" /></span>}
      {compact ? <span className="sr-only">{label(type)}</span> : <span className="text-fg">{label(type)}</span>}
    </span>
  )
}

// ------------------------------------------------------------------ layout pieces

/** Page title. Detail pages get a back link (a real path), list pages nothing above the title. */
export function PageHeader({ title, description, actions, back }: {
  title: ReactNode; description?: ReactNode; actions?: ReactNode; back?: { to: string; label: string }
}) {
  return (
    <header className="mb-6">
      {back && (
        <Link to={back.to} className="mb-3 inline-flex items-center gap-1 text-label font-medium text-fg-2 hover:text-fg">
          <IconChevronLeft className="size-4" />{back.label}
        </Link>
      )}
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          <h1 className="text-title font-semibold text-fg">{title}</h1>
          {description && <div className="mt-1.5 max-w-[72ch] text-fg-2">{description}</div>}
        </div>
        {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
      </div>
    </header>
  )
}

/**
 * A panel: surface one step above the canvas, 1px line, no shadow. `overflow-clip` (not hidden) keeps the
 * rounded corners without becoming a scroll container, so sticky table headers inside still stick.
 */
export function Card({ title, description, actions, children, flush, className = '', tone }: {
  title?: ReactNode; description?: ReactNode; actions?: ReactNode; children: ReactNode
  /** No body padding: for tables that run edge to edge. */
  flush?: boolean; className?: string
  /** danger: the panel needs attention (red line). */
  tone?: 'danger'
}) {
  const hasHeader = title || description || actions
  return (
    <section className={`rounded-md border bg-surface ${tone === 'danger' ? 'border-danger' : 'border-line'} ${flush ? 'overflow-clip' : ''} ${className}`}>
      {hasHeader && (
        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-line px-5 py-3.5">
          <div className="min-w-0">
            {title && <h2 className="text-heading font-semibold text-fg">{title}</h2>}
            {description && <div className="mt-0.5 text-label text-fg-2">{description}</div>}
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
    <form onSubmit={onSubmit} className="mb-4 flex flex-wrap items-end gap-3 rounded-md border border-line bg-surface p-4">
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

/**
 * Figures in one flat strip separated by thin rules (not a grid of identical cards). Each item may link to
 * the list it counts; `attention` marks a count that needs someone (word + color, not color alone).
 */
export function StatStrip({ items }: {
  items: { label: string; value: ReactNode; hint?: ReactNode; to?: string; attention?: boolean }[]
}) {
  return (
    <dl className="grid grid-cols-2 gap-px overflow-clip rounded-md border border-line bg-line sm:grid-cols-3 xl:grid-cols-6">
      {items.map(it => {
        const body = (
          <>
            <dt className="text-label text-fg-2">{it.label}</dt>
            <dd className={`figures mt-1 text-figure font-semibold ${it.attention ? 'text-danger' : 'text-fg'}`}>{it.value}</dd>
            {it.hint && <dd className="mt-0.5 text-small text-fg-3">{it.hint}</dd>}
          </>
        )
        return it.to
          ? <Link key={it.label} to={it.to} className="block bg-surface px-4 py-3.5 transition-colors hover:bg-raised">{body}</Link>
          : <div key={it.label} className="bg-surface px-4 py-3.5">{body}</div>
      })}
    </dl>
  )
}

/** Label / value pairs of a detail page: <DetailList><DetailRow label="…">value</DetailRow></DetailList>. */
export function DetailList({ children }: { children: ReactNode }) {
  return <dl className="divide-y divide-line">{children}</dl>
}

export function DetailRow({ label: text, children }: { label: string; children: ReactNode }) {
  return (
    <div className="grid grid-cols-3 gap-3 py-2.5">
      <dt className="text-fg-2">{text}</dt>
      <dd className="col-span-2 min-w-0 break-words text-fg">{children}</dd>
    </div>
  )
}

export function Avatar({ name, size = 'md' }: { name: string; size?: 'md' | 'lg' }) {
  const initials = name.trim().split(/\s+/).slice(-2).map(w => w[0]?.toUpperCase() ?? '').join('') || '?'
  const cls = size === 'lg' ? 'size-12 text-heading' : 'size-8 text-small'
  return <span aria-hidden="true" className={`grid shrink-0 place-items-center rounded-full border border-line bg-raised font-semibold text-fg-2 ${cls}`}>{initials}</span>
}

/** First 8 chars of a UUID (full id on hover) with a copy button; optionally a link. */
export function IdChip({ id, to }: { id: string | null | undefined; to?: string }) {
  const [copied, setCopied] = useState(false)
  if (!id) return <span className="text-fg-3">—</span>
  const text = <span className="figures" title={id}>{shortId(id)}</span>
  return (
    <span className="inline-flex items-center gap-0.5">
      {to ? <Link className="link" to={to} onClick={e => e.stopPropagation()}>{text}</Link> : <span className="text-fg-2">{text}</span>}
      <button type="button" aria-label={`Sao chép mã ${id}`} title="Sao chép mã đầy đủ"
        className="grid size-6 place-items-center rounded-xs text-fg-3 hover:bg-raised hover:text-fg"
        onClick={e => {
          e.stopPropagation()
          void navigator.clipboard?.writeText(id).then(() => { setCopied(true); setTimeout(() => setCopied(false), 1200) })
        }}>
        {copied ? <IconCheck className="size-3.5 text-ok" /> : <IconCopy className="size-3.5" />}
      </button>
    </span>
  )
}

export function Pagination({ page, totalPages, totalElements, onChange }: {
  page: number; totalPages: number; totalElements: number; onChange: (page: number) => void
}) {
  return (
    <div className="flex flex-wrap items-center justify-between gap-3 border-t border-line px-4 py-2.5 text-label text-fg-2">
      <span><b className="figures font-semibold text-fg">{totalElements.toLocaleString('vi-VN')}</b> kết quả</span>
      <div className="flex items-center gap-2">
        <span className="figures">Trang {totalPages === 0 ? 0 : page + 1} / {totalPages}</span>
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
          {o.count !== undefined && <span className="count bg-surface text-fg-2">{o.count.toLocaleString('vi-VN')}</span>}
        </button>
      ))}
    </div>
  )
}

// ------------------------------------------------------------------ dialogs

/**
 * Modal confirmation on the native <dialog>: showModal() traps focus, makes the page inert, closes on Esc
 * and gives focus back to the button that opened it. Esc and the backdrop are ignored while the request
 * runs. The caller generates the idempotency key when opening it. `confirmLabel` is the action's own verb
 * ("Hoàn tiền", "Khóa tài khoản"), never "OK".
 */
export function ConfirmDialog({ open, title, children, confirmLabel, danger, pending, error, confirmDisabled, onConfirm, onCancel, icon }: {
  open: boolean; title: string; children?: ReactNode; confirmLabel: string; danger?: boolean; pending?: boolean
  error?: unknown; confirmDisabled?: boolean; onConfirm: () => void; onCancel: () => void; icon?: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  useEffect(() => {
    const d = ref.current
    if (!d) return
    if (open && !d.open) d.showModal()
    if (!open && d.open) d.close()
  }, [open])

  const badge = icon ?? (danger ? <IconAlert /> : null)
  return (
    <dialog ref={ref} aria-labelledby={titleId}
      onCancel={e => { e.preventDefault(); if (!pending) onCancel() }}
      onClick={e => { if (e.target === e.currentTarget && !pending) onCancel() }}
      className="m-auto max-h-[90vh] w-[min(32rem,calc(100vw-2rem))] overflow-y-auto rounded-lg bg-surface p-0 text-fg shadow-overlay backdrop:bg-scrim open:animate-pop">
      {open && (
        <>
          <div className="flex items-start gap-3 px-6 pt-5">
            {badge && <span className={`mt-0.5 grid size-9 shrink-0 place-items-center rounded-sm [&>svg]:size-5 ${danger ? 'bg-danger-soft text-danger' : 'bg-accent-soft text-accent'}`}>{badge}</span>}
            <h2 id={titleId} className="flex-1 pt-1 text-heading font-semibold">{title}</h2>
            <button type="button" className="grid size-8 place-items-center rounded-sm text-fg-3 hover:bg-raised hover:text-fg" aria-label="Đóng"
              onClick={onCancel} disabled={pending}><IconX className="size-4" /></button>
          </div>
          <div className="px-6 pb-2 pt-3 text-fg-2">{children}<ErrorBox error={error} /></div>
          <div className="mt-3 flex flex-wrap justify-end gap-2 border-t border-line px-6 py-4">
            <button className="btn" onClick={onCancel} disabled={pending}>Hủy</button>
            <button className={danger ? 'btn btn-danger' : 'btn btn-primary'} onClick={onConfirm} disabled={pending || confirmDisabled}>
              {pending && <span className="size-4 animate-spin rounded-full border-2 border-current/30 border-t-current" />}
              {pending ? 'Đang xử lý…' : confirmLabel}
            </button>
          </div>
        </>
      )}
    </dialog>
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
        disabled={locked} onChange={e => onChange(e.target.value)} placeholder="Ví dụ: khách hàng yêu cầu qua hotline" />
      <div className="mt-1 flex justify-between gap-3 text-small text-fg-3">
        <span>{locked ? 'Đã gửi một lần nên lý do được giữ nguyên khi thử lại. Muốn sửa: đóng và mở lại hộp thoại.' : ''}</span>
        <span className="figures shrink-0">{value.length}/255</span>
      </div>
    </div>
  )
}
