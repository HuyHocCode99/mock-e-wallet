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

/**
 * <input type="datetime-local"> values are read and written in Vietnam time, like every time shown on screen
 * (formatDateTime), whatever the admin's computer is set to. Vietnam has had no daylight saving time since
 * 1975, so the fixed offset is exact.
 */
const VN_OFFSET = '+07:00'
const LOCAL_INPUT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/

/** "2026-11-26T08:00" (Vietnam time) -> ISO instant for the API. */
export function localInputToIso(value: string): string | undefined {
  if (!LOCAL_INPUT.test(value)) return undefined
  const d = new Date(`${value.length === 16 ? `${value}:00` : value}${VN_OFFSET}`)
  return Number.isNaN(d.getTime()) ? undefined : d.toISOString()
}

export const LABELS: Record<string, string> = {
  ACTIVE: 'Hoạt động', LOCKED: 'Đã khóa', CLOSED: 'Đã đóng', FROZEN: 'Đóng băng',
  PENDING: 'Đang xử lý', COMPLETED: 'Hoàn tất', FAILED: 'Thất bại', REVERSED: 'Đã hoàn',
  CASH_IN: 'Nạp tiền', CASH_OUT: 'Rút tiền', TRANSFER: 'Chuyển tiền', REVERSAL: 'Hoàn tiền',
  USER: 'Người dùng', MERCHANT: 'Merchant', ADMIN: 'Quản trị', DEBIT: 'Nợ (DEBIT)', CREDIT: 'Có (CREDIT)',
  PROCESSING: 'Đang gửi', PUBLISHED: 'Đã gửi', SYSTEM: 'Ví hệ thống', RABBITMQ: 'RabbitMQ', WEBHOOK: 'Webhook',
  PAUSED: 'Tạm dừng', CANCELLED: 'Đã hủy', ON: 'Đang bật', OFF: 'Đã tắt', ONCE: 'Một lần', RECURRING: 'Định kỳ', ALL: 'Mọi loại',
  FLAT: 'Cố định', PERCENT: 'Phần trăm', FLAT_PLUS_PERCENT: 'Cố định + %',
  PER_TRANSACTION: 'Mỗi giao dịch', DAILY: 'Theo ngày', MONTHLY: 'Theo tháng',
  USER_LOCK: 'Khóa người dùng', USER_UNLOCK: 'Mở khóa người dùng', USER_ROLE_CHANGE: 'Đổi vai trò',
  WALLET_FREEZE: 'Đóng băng ví', WALLET_UNFREEZE: 'Mở đóng băng ví', TRANSACTION_REVERSE: 'Hoàn tiền',
  FEE_RULE_CREATE: 'Tạo rule phí', FEE_RULE_UPDATE: 'Sửa rule phí',
  LIMIT_RULE_CREATE: 'Tạo hạn mức', LIMIT_RULE_UPDATE: 'Sửa hạn mức',
  OUTBOX_REQUEUE: 'Gửi lại sự kiện', OUTBOX_REQUEUE_ALL: 'Gửi lại mọi sự kiện lỗi', SCHEDULE_CANCEL: 'Hủy lịch chuyển',
}

/** All audit actions, for the filter of the audit log page. */
export const AUDIT_ACTIONS = [
  'USER_LOCK', 'USER_UNLOCK', 'USER_ROLE_CHANGE', 'WALLET_FREEZE', 'WALLET_UNFREEZE', 'TRANSACTION_REVERSE',
  'FEE_RULE_CREATE', 'FEE_RULE_UPDATE', 'LIMIT_RULE_CREATE', 'LIMIT_RULE_UPDATE',
  'OUTBOX_REQUEUE', 'OUTBOX_REQUEUE_ALL', 'SCHEDULE_CANCEL',
] as const

const UUID_PATTERN = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

export function isUuid(value: string): boolean {
  return UUID_PATTERN.test(value.trim())
}

const inputParts = new Intl.DateTimeFormat('en-GB', {
  timeZone: 'Asia/Ho_Chi_Minh', year: 'numeric', month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
})

/** ISO instant -> value for <input type="datetime-local">, in Vietnam time. */
export function isoToLocalInput(iso: string | null | undefined): string {
  if (!iso) return ''
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return ''
  const p = Object.fromEntries(inputParts.formatToParts(d).map(x => [x.type, x.value]))
  return `${p.year}-${p.month}-${p.day}T${p.hour}:${p.minute}`
}

export function label(value: string): string {
  return LABELS[value] ?? value
}
