const dateTime = new Intl.DateTimeFormat('vi-VN', {
  timeZone: 'Asia/Ho_Chi_Minh',
  year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
})

export function formatDateTime(iso: string | null | undefined): string {
  return iso ? dateTime.format(new Date(iso)) : '—'
}

/** "2026-11-03" -> "03/11" */
export function formatDay(day: string): string {
  const [, m, d] = day.split('-')
  return `${d}/${m}`
}

/** First 8 characters of a UUID, enough to recognize it on screen. */
export function shortId(id: string | null | undefined): string {
  return id ? id.slice(0, 8) : '—'
}

/** <input type="datetime-local"> value (browser local time) -> ISO instant for the API. */
export function localInputToIso(value: string): string | undefined {
  if (!value) return undefined
  const d = new Date(value)
  return Number.isNaN(d.getTime()) ? undefined : d.toISOString()
}

export const LABELS: Record<string, string> = {
  ACTIVE: 'Hoạt động', LOCKED: 'Đã khóa', CLOSED: 'Đã đóng', FROZEN: 'Đóng băng',
  PENDING: 'Đang xử lý', COMPLETED: 'Hoàn tất', FAILED: 'Thất bại', REVERSED: 'Đã hoàn',
  CASH_IN: 'Nạp tiền', CASH_OUT: 'Rút tiền', TRANSFER: 'Chuyển tiền', REVERSAL: 'Hoàn tiền',
  USER: 'Người dùng', MERCHANT: 'Merchant', ADMIN: 'Quản trị', DEBIT: 'Nợ (DEBIT)', CREDIT: 'Có (CREDIT)',
}

export function label(value: string): string {
  return LABELS[value] ?? value
}
