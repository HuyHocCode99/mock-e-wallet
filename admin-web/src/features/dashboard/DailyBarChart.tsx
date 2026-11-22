import { useLayoutEffect, useRef, useState } from 'react'
import { formatDay } from '../../lib/format'
import { compareMoney, formatMoney, formatMoneyCompact, niceAxis, percentOf } from '../../lib/money'
import type { AdminStats } from '../../lib/types'

type Day = AdminStats['daily'][number]

/** Width of the element, kept up to date (the chart draws at real pixels so text never scales). */
function useWidth<T extends HTMLElement>() {
  const ref = useRef<T>(null)
  const [width, setWidth] = useState(0)
  useLayoutEffect(() => {
    const el = ref.current
    if (!el) return
    const observer = new ResizeObserver(([entry]) => setWidth(Math.floor(entry.contentRect.width)))
    observer.observe(el)
    return () => observer.disconnect()
  }, [])
  return [ref, width] as const
}

const HEIGHT = 240
const PAD = { top: 24, right: 8, bottom: 28, left: 56 }
// Theme tokens, so the marks follow dark/light: accent is >= 5.7:1 on the panel in both (>= 3:1 for marks).
const BAR = 'var(--accent)'
const BAR_HOVER = 'var(--fg)'   // the hovered mark is picked out in the text color

/**
 * One series (completed volume per day): no legend, the card title names it.
 * Bars <= 24px with a 4px rounded-xs top; hairline grid; only the tallest bar is labeled; every value
 * is in the hover/focus tooltip and in the table view below. Heights use BigInt ratios (percentOf).
 */
export function DailyBarChart({ daily }: { daily: Day[] }) {
  const [ref, width] = useWidth<HTMLDivElement>()
  const [active, setActive] = useState<number | null>(null)

  if (daily.length === 0) return <p className="py-10 text-center text-fg-2">Không có giao dịch hoàn tất trong khoảng này. Chọn khoảng thời gian dài hơn ở góc trên.</p>

  const max = daily.reduce((m, d) => (compareMoney(d.completedVolume, m) > 0 ? d.completedVolume : m), '0')
  const axis = niceAxis(max)
  const plotW = Math.max(width - PAD.left - PAD.right, 0)
  const plotH = HEIGHT - PAD.top - PAD.bottom
  const slot = plotW / daily.length
  const barW = Math.max(Math.min(24, slot * 0.6), 2)
  const labelEvery = Math.max(1, Math.ceil(daily.length / Math.max(1, Math.floor(plotW / 48))))
  const maxIndex = daily.findIndex(d => d.completedVolume === max)
  const y = (v: string) => PAD.top + plotH - (percentOf(v, axis.top) / 100) * plotH

  /** Column with a 4px rounded-xs data end and a square base on the baseline. */
  function column(x: number, top: number) {
    const base = PAD.top + plotH
    const h = base - top
    if (h <= 0) return ''
    const r = Math.min(4, h, barW / 2)
    return `M${x},${base} V${top + r} Q${x},${top} ${x + r},${top} H${x + barW - r} Q${x + barW},${top} ${x + barW},${top + r} V${base} Z`
  }

  const tip = active !== null ? daily[active] : null
  const tipX = active !== null ? PAD.left + slot * active + slot / 2 : 0

  return (
    <div>
      <div ref={ref} className="relative w-full">
        {width > 0 && (
          <svg width={width} height={HEIGHT} role="img" aria-label="Giá trị giao dịch hoàn tất theo ngày" className="block">
            {axis.ticks.map(t => (
              <g key={t}>
                <line x1={PAD.left} x2={width - PAD.right} y1={y(t)} y2={y(t)} stroke="var(--line)" strokeWidth={1} />
                <text x={PAD.left - 8} y={y(t)} dy="0.32em" textAnchor="end" className="fill-fg-3 text-small tabular-nums">
                  {formatMoneyCompact(t)}
                </text>
              </g>
            ))}
            {daily.map((d, i) => {
              const x = PAD.left + slot * i + (slot - barW) / 2
              const top = y(d.completedVolume)
              const isActive = active === i
              return (
                <g key={d.day}>
                  <path d={column(x, Math.min(top, PAD.top + plotH - (d.transactionCount > 0 ? 2 : 0)))}
                    fill={isActive ? BAR_HOVER : BAR} />
                  {i === maxIndex && compareMoney(max, '0') > 0 && (
                    <text x={x + barW / 2} y={top - 8} textAnchor="middle" className="fill-fg-2 text-small font-semibold tabular-nums">
                      {formatMoneyCompact(d.completedVolume)}
                    </text>
                  )}
                  {i % labelEvery === 0 && (
                    <text x={PAD.left + slot * i + slot / 2} y={HEIGHT - 8} textAnchor="middle" className="fill-fg-3 text-small">
                      {formatDay(d.day)}
                    </text>
                  )}
                  {/* Hit target: the whole column slot, not just the painted bar. */}
                  <rect x={PAD.left + slot * i} y={PAD.top} width={slot} height={plotH} fill="transparent" tabIndex={0}
                    aria-label={`${d.day}: ${formatMoney(d.completedVolume)}, ${d.transactionCount} giao dịch`}
                    className="cursor-default outline-none"
                    onMouseEnter={() => setActive(i)} onMouseLeave={() => setActive(null)}
                    onFocus={() => setActive(i)} onBlur={() => setActive(null)} />
                </g>
              )
            })}
          </svg>
        )}
        {tip && (
          <div className="pointer-events-none absolute top-0 z-10 -translate-x-1/2 rounded-sm bg-raised px-3 py-2 text-small shadow-overlay"
            style={{ left: Math.min(Math.max(tipX, 80), width - 80) }}>
            <p className="text-body font-semibold tabular-nums text-fg">{formatMoney(tip.completedVolume)}</p>
            <p className="text-fg-3">Ngày {tip.day.split('-').reverse().join('/')}, {tip.transactionCount.toLocaleString('vi-VN')} giao dịch</p>
          </div>
        )}
      </div>

      <details className="mt-3 text-body">
        <summary className="cursor-pointer select-none text-small font-medium text-fg-3 hover:text-fg-2">Xem dạng bảng</summary>
        <div className="table-wrap mt-2 rounded-sm border border-line">
          <table className="table">
            <thead><tr><th>Ngày</th><th className="num">Số giao dịch</th><th className="num">Giá trị hoàn tất</th></tr></thead>
            <tbody>
              {daily.map(d => (
                <tr key={d.day}>
                  <td>{d.day.split('-').reverse().join('/')}</td>
                  <td className="num">{d.transactionCount.toLocaleString('vi-VN')}</td>
                  <td className="num">{formatMoney(d.completedVolume)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </details>
    </div>
  )
}
