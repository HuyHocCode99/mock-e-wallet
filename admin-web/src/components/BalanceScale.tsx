import type { ReactNode } from 'react'
import { formatMoney, fromMinor, percentOf, toMinor } from '../lib/money'
import { IconAlert, IconCheck } from './icons'

/**
 * The ledger balance as a beam on a fulcrum: DEBIT grows to the left, CREDIT to the right, on one scale.
 * Equal totals give two arms of exactly the same length, which the eye judges before reading 13 digits.
 *
 * - Balanced: muted arms, a small check, "Chênh lệch 0 ₫". Calm on purpose.
 * - Off: red line around the panel, the shorter arm shows the missing part hatched with a MINIMUM width
 *   (1 ₫ out of 4.7 billion would otherwise be invisible), and the difference is the largest figure.
 *
 * Lengths come from BigInt ratios (percentOf); amounts are shown with formatMoney. No float math on money.
 * `settle` plays the one entry sequence of the dashboard (arms grow, then the verdict appears).
 */
export function BalanceScale({ debit, credit, settle, aside, action }: {
  debit: string; credit: string; settle?: boolean; aside?: ReactNode; action?: ReactNode
}) {
  const diff = toMinor(debit) - toMinor(credit)
  const balanced = diff === 0n
  const max = diff >= 0n ? debit : credit
  const debitPct = percentOf(debit, max)
  const creditPct = percentOf(credit, max)
  const gap = fromMinor(diff < 0n ? -diff : diff)

  return (
    <section aria-labelledby="balance-title"
      className={`rounded-md border bg-surface ${balanced ? 'border-line' : 'border-danger'}`}>
      <div className="flex flex-wrap items-center justify-between gap-3 border-b border-line px-5 py-3.5">
        <h2 id="balance-title" className="text-heading font-semibold">Cân bằng sổ cái</h2>
        {action}
      </div>

      <div className="px-5 pb-6 pt-5">
        {/* Labels and totals, one per side; on phones the two sides stack and share the right edge. */}
        <div className="grid grid-cols-1 gap-x-6 gap-y-4 sm:grid-cols-[1fr_auto_1fr]">
          <Side name="Nợ" hint="Tổng mọi dòng DEBIT" amount={debit} pct={debitPct} short={!balanced && diff < 0n} dir="left" settle={settle} />
          <Fulcrum balanced={balanced} />
          <Side name="Có" hint="Tổng mọi dòng CREDIT" amount={credit} pct={creditPct} short={!balanced && diff > 0n} dir="right" settle={settle} />
        </div>

        <div role="status" className={`mt-5 flex flex-col items-center text-center ${settle ? 'animate-verdict' : ''}`}>
          {balanced ? (
            <>
              <p className="inline-flex items-center gap-1.5 font-medium text-fg">
                <IconCheck className="size-4 text-ok" />Cân bằng
              </p>
              <p className="rule-total figures mt-1 text-fg-2">Chênh lệch {formatMoney('0')}</p>
            </>
          ) : (
            <>
              <p className="inline-flex items-center gap-1.5 font-medium text-danger">
                <IconAlert className="size-4" />{diff > 0n ? 'Nợ lớn hơn Có' : 'Có lớn hơn Nợ'}
              </p>
              <p className="rule-total figures mt-1 text-figure-xl font-semibold text-danger">{formatMoney(gap)}</p>
              <p className="mt-2 max-w-[56ch] text-label text-fg-2">
                Sổ cái kế toán kép phải luôn có tổng Nợ bằng tổng Có. Chạy đối soát để biết giao dịch hoặc ví nào gây lệch.
              </p>
            </>
          )}
        </div>
      </div>

      {aside && <div className="border-t border-line px-5 py-3.5">{aside}</div>}
    </section>
  )
}

function Fulcrum({ balanced }: { balanced: boolean }) {
  return (
    <div aria-hidden="true" className="hidden flex-col items-center sm:flex">
      <span className={`h-full min-h-14 w-0.5 rounded-full ${balanced ? 'bg-line-strong' : 'bg-danger'}`} />
      <span className={`mt-1 size-0 border-x-[7px] border-b-[9px] border-x-transparent ${balanced ? 'border-b-line-strong' : 'border-b-danger'}`} />
    </div>
  )
}

function Side({ name, hint, amount, pct, short, dir, settle }: {
  name: string; hint: string; amount: string; pct: number; short: boolean; dir: 'left' | 'right'; settle?: boolean
}) {
  const left = dir === 'left'
  const color = left ? 'bg-debit' : 'bg-credit'
  // The shorter arm keeps at least 8px for the hatched gap, whatever the ratio.
  const fill = short ? `min(${pct}%, calc(100% - 8px))` : `${pct}%`
  return (
    <div className={`min-w-0 ${left ? 'sm:text-right' : ''}`}>
      <p className="text-label text-fg-2" title={hint}>{name}</p>
      <p className="figures mt-0.5 text-figure font-semibold">{formatMoney(amount)}</p>
      <div aria-hidden="true" className={`mt-3 flex h-2 overflow-clip rounded-xs bg-raised ${left ? 'sm:flex-row-reverse' : ''}`}>
        <span style={{ width: fill }}
          className={`${color} h-full ${short ? '' : 'opacity-75'} ${settle ? (left ? 'animate-arm origin-left sm:origin-right' : 'animate-arm origin-left') : ''}`} />
        {short && <span className="hatch-gap h-full flex-1" />}
      </div>
    </div>
  )
}
