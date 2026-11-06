/**
 * BigDecimal-safe money for the UI. The backend sends NUMERIC(19,4) as strings ("1234.5000").
 * Arithmetic uses BigInt in units of 1/10 000, never JavaScript numbers (0.1 + 0.2 !== 0.3).
 */
const FACTOR = 10_000n
const PATTERN = /^-?\d+(\.\d{1,4})?$/

/** "12.5" -> 125000n */
export function toMinor(value: string): bigint {
  const v = value.trim()
  if (!PATTERN.test(v)) throw new Error(`Not a money value: ${value}`)
  const negative = v.startsWith('-')
  const [intPart, frac = ''] = (negative ? v.slice(1) : v).split('.')
  const minor = BigInt(intPart) * FACTOR + BigInt(frac.padEnd(4, '0'))
  return negative ? -minor : minor
}

/** 125000n -> "12.5000" */
export function fromMinor(minor: bigint): string {
  const negative = minor < 0n
  const abs = negative ? -minor : minor
  return `${negative ? '-' : ''}${abs / FACTOR}.${(abs % FACTOR).toString().padStart(4, '0')}`
}

export function isValidMoneyInput(value: string): boolean {
  return PATTERN.test(value.trim()) && !value.trim().startsWith('-')
}

export function sumMoney(values: string[]): string {
  return fromMinor(values.reduce((acc, v) => acc + toMinor(v), 0n))
}

export function compareMoney(a: string, b: string): number {
  const d = toMinor(a) - toMinor(b)
  return d === 0n ? 0 : d > 0n ? 1 : -1
}

/** Vietnamese display: "1.234.567,5 ₫" (thousands ".", decimals ",", trailing zeros dropped). */
export function formatMoney(value: string | null | undefined, currency = 'VND'): string {
  if (value === null || value === undefined || value === '') return '—'
  const minor = toMinor(value)
  const negative = minor < 0n
  const abs = negative ? -minor : minor
  const intStr = (abs / FACTOR).toString().replace(/\B(?=(\d{3})+(?!\d))/g, '.')
  const fracStr = (abs % FACTOR).toString().padStart(4, '0').replace(/0+$/, '')
  const unit = currency === 'VND' ? '₫' : currency
  return `${negative ? '-' : ''}${intStr}${fracStr ? `,${fracStr}` : ''} ${unit}`
}

/**
 * part/whole as a percentage 0..100 for chart bar heights. Computed with BigInt; the result is
 * converted to a number only for rendering, never fed back into money arithmetic.
 */
export function percentOf(part: string, whole: string): number {
  const w = toMinor(whole)
  if (w <= 0n) return 0
  return Number((toMinor(part) * 10_000n) / w) / 100
}

/**
 * Fee rate (a fraction with up to 6 decimals, "0.001000") shown as a percentage ("0,1 %").
 * String/BigInt only: 0.001 * 100 in floating point is 0.09999999999999999.
 */
export function formatRate(rate: string | null | undefined): string {
  if (!rate) return '—'
  const m = /^(\d+)(?:\.(\d{1,6}))?$/.exec(rate.trim())
  if (!m) return rate
  const millionths = BigInt(m[1]) * 1_000_000n + BigInt((m[2] ?? '').padEnd(6, '0'))
  // percent with 4 decimals = millionths / 100
  const intPart = millionths / 10_000n
  const frac = (millionths % 10_000n).toString().padStart(4, '0').replace(/0+$/, '')
  return `${intPart}${frac ? `,${frac}` : ''} %`
}

/** A fee rate typed by the admin: a fraction 0..1 with at most 6 decimals. */
export function isValidRateInput(value: string): boolean {
  const m = /^(\d+)(?:\.(\d{1,6}))?$/.exec(value.trim())
  if (!m) return false
  return BigInt(m[1]) < 1n || (BigInt(m[1]) === 1n && /^0*$/.test(m[2] ?? ''))
}
