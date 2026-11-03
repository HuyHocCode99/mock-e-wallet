import { compareMoney, formatMoney, percentOf } from '../../lib/money'
import { formatDay } from '../../lib/format'
import type { AdminStats } from '../../lib/types'

/** Hand-made SVG bars (no chart library). Heights come from BigInt ratios (lib/money percentOf). */
export function DailyBarChart({ daily }: { daily: AdminStats['daily'] }) {
  if (daily.length === 0) return <p className="text-sm text-slate-500">Không có giao dịch trong khoảng này.</p>
  const max = daily.reduce((m, d) => (compareMoney(d.completedVolume, m) > 0 ? d.completedVolume : m), '0')
  const barW = 36, gap = 14, h = 160, top = 18
  const width = daily.length * (barW + gap) + gap
  return (
    <svg viewBox={`0 0 ${width} ${h + top + 30}`} className="h-56 w-full" role="img" aria-label="Giá trị giao dịch hoàn tất theo ngày">
      {daily.map((d, i) => {
        const pct = percentOf(d.completedVolume, max)
        const bh = Math.max((pct / 100) * h, d.transactionCount > 0 ? 2 : 0)
        const x = gap + i * (barW + gap)
        return (
          <g key={d.day}>
            <title>{`${d.day}: ${formatMoney(d.completedVolume)} · ${d.transactionCount} giao dịch`}</title>
            <rect x={x} y={top + h - bh} width={barW} height={bh} rx={3} className="fill-indigo-500" />
            <text x={x + barW / 2} y={top + h - bh - 4} textAnchor="middle" className="fill-slate-500 text-[10px]">{d.transactionCount}</text>
            <text x={x + barW / 2} y={top + h + 16} textAnchor="middle" className="fill-slate-600 text-[11px]">{formatDay(d.day)}</text>
          </g>
        )
      })}
    </svg>
  )
}
