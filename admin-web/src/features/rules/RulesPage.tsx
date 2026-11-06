import { useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { Badge, Card, ErrorBox, Spinner } from '../../components/ui'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, isUuid, label } from '../../lib/format'
import { formatMoney, formatRate } from '../../lib/money'
import type { FeeRuleView, LimitRuleView } from '../../lib/types'
import { useFeeRules, useLimitRules } from './api'
import { FeeRuleDialog } from './FeeRuleDialog'
import { LimitRuleDialog } from './LimitRuleDialog'

/** The idempotency key is created when a dialog opens and reused by every retry from that dialog. */
type Editing<T> = { rule: T | null; key: string } | null

export function RulesPage() {
  const [params, setParams] = useSearchParams()
  const userId = params.get('userId') ?? ''
  const [userInput, setUserInput] = useState(userId)
  const fees = useFeeRules()
  const limits = useLimitRules(userId)
  const [editFee, setEditFee] = useState<Editing<FeeRuleView>>(null)
  const [editLimit, setEditLimit] = useState<Editing<LimitRuleView>>(null)

  function showUser(e: FormEvent) {
    e.preventDefault()
    setParams(userInput.trim() ? { userId: userInput.trim() } : {})
  }

  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Phí & hạn mức</h1>

      <Card title="Rule phí">
        <div className="mb-2 flex justify-end">
          <button className="btn btn-primary" onClick={() => setEditFee({ rule: null, key: newIdempotencyKey() })}>Thêm rule phí</button>
        </div>
        <ErrorBox error={fees.error} />
        {fees.isPending ? <Spinner /> : fees.data && (
          <div className="overflow-x-auto">
            <table className="table">
              <thead><tr><th>Loại</th><th>Khoảng số tiền</th><th>Cách tính</th><th>Tối thiểu / tối đa</th><th>Hiệu lực</th><th>Trạng thái</th><th /></tr></thead>
              <tbody>
                {fees.data.map(r => (
                  <tr key={r.id}>
                    <td>{label(r.transactionType)}</td>
                    <td>{formatMoney(r.minAmount)} → {r.maxAmount ? formatMoney(r.maxAmount) : '∞'}</td>
                    <td>
                      {r.feeType !== 'PERCENT' && formatMoney(r.flatAmount)}
                      {r.feeType === 'FLAT_PLUS_PERCENT' && ' + '}
                      {r.feeType !== 'FLAT' && formatRate(r.percentRate)}
                    </td>
                    <td>{formatMoney(r.minFee)} / {r.maxFee ? formatMoney(r.maxFee) : '∞'}</td>
                    <td className="text-xs text-slate-500">{formatDateTime(r.effectiveFrom)}<br />→ {r.effectiveTo ? formatDateTime(r.effectiveTo) : 'không hạn'}</td>
                    <td><Badge value={r.active ? 'ON' : 'OFF'} /></td>
                    <td className="text-right"><button className="btn" onClick={() => setEditFee({ rule: r, key: newIdempotencyKey() })}>Sửa</button></td>
                  </tr>
                ))}
                {fees.data.length === 0 && <tr><td colSpan={7} className="text-slate-500">Chưa có rule: mọi giao dịch miễn phí.</td></tr>}
              </tbody>
            </table>
          </div>
        )}
        <p className="mt-2 text-xs text-slate-500">Nhiều rule cùng khớp: rule có “số tiền từ” lớn nhất thắng. Không rule nào khớp: miễn phí.</p>
      </Card>

      <Card title={userId ? 'Hạn mức riêng của user' : 'Hạn mức mặc định'}>
        <form onSubmit={showUser} className="mb-3 flex flex-wrap items-end gap-2">
          <div className="min-w-80">
            <label className="field-label" htmlFor="lim-user">User ID (trống = hạn mức mặc định)</label>
            <input id="lim-user" className="input font-mono" value={userInput} onChange={e => setUserInput(e.target.value)} placeholder="xxxxxxxx-xxxx-…" />
          </div>
          <button className="btn" type="submit" disabled={userInput.trim() !== '' && !isUuid(userInput)}>Xem</button>
          <span className="flex-1" />
          <button className="btn btn-primary" type="button" onClick={() => setEditLimit({ rule: null, key: newIdempotencyKey() })}>Thêm hạn mức</button>
        </form>
        <ErrorBox error={limits.error} />
        {limits.isPending ? <Spinner /> : limits.data && (
          <table className="table">
            <thead><tr><th>Loại</th><th>Kiểu</th><th className="text-right">Tối đa</th><th className="text-right">Số lần</th><th>Trạng thái</th><th>Cập nhật</th><th /></tr></thead>
            <tbody>
              {limits.data.map(r => (
                <tr key={r.id}>
                  <td>{label(r.transactionType)}</td><td>{label(r.limitType)}</td>
                  <td className="text-right">{formatMoney(r.maxAmount, r.currency)}</td>
                  <td className="text-right">{r.maxCount ?? '—'}</td>
                  <td><Badge value={r.active ? 'ON' : 'OFF'} /></td>
                  <td className="text-xs text-slate-500">{formatDateTime(r.updatedAt)}</td>
                  <td className="text-right"><button className="btn" onClick={() => setEditLimit({ rule: r, key: newIdempotencyKey() })}>Sửa</button></td>
                </tr>
              ))}
              {limits.data.length === 0 && <tr><td colSpan={7} className="text-slate-500">{userId ? 'User này dùng hạn mức mặc định.' : 'Không có hạn mức mặc định.'}</td></tr>}
            </tbody>
          </table>
        )}
        <p className="mt-2 text-xs text-slate-500">Hạn mức tính trên số tiền (không gồm phí), theo ngày/tháng giờ Việt Nam. Vượt hạn mức: 422 LIMIT_EXCEEDED.</p>
      </Card>

      {editFee && <FeeRuleDialog rule={editFee.rule} idempotencyKey={editFee.key} onClose={() => setEditFee(null)} />}
      {editLimit && <LimitRuleDialog rule={editLimit.rule} userId={userId || null} idempotencyKey={editLimit.key} onClose={() => setEditLimit(null)} />}
    </div>
  )
}
