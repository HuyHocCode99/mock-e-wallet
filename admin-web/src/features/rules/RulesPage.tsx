import { useState, type FormEvent } from 'react'
import { useSearchParams } from 'react-router'
import { IconEdit, IconPlus, IconSearch } from '../../components/icons'
import { Badge, Card, EmptyRow, ErrorBox, PageHeader, TableSkeleton } from '../../components/ui'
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
  const [showOff, setShowOff] = useState(false)
  const offCount = fees.data?.filter(r => !r.active).length ?? 0
  const shownFees = fees.data?.filter(r => showOff || r.active) ?? []

  function showUser(e: FormEvent) {
    e.preventDefault()
    setParams(userInput.trim() ? { userId: userInput.trim() } : {})
  }

  return (
    <div className="space-y-6">
      <PageHeader eyebrow="Kiểm soát" title="Phí & hạn mức" description="Rule không bao giờ bị xóa: muốn ngừng thì tắt. Mọi thay đổi được ghi vào nhật ký admin và áp dụng cho giao dịch tiếp theo." />

      <Card title="Rule phí" flush
        description="Nhiều rule cùng khớp: rule có “số tiền từ” lớn nhất thắng. Không rule nào khớp: miễn phí. Người gửi trả phí, tính thêm vào số tiền."
        actions={<>
          {offCount > 0 && (
            <label className="inline-flex cursor-pointer items-center gap-2 text-xs text-stone-600">
              <input type="checkbox" className="size-4 accent-ink-900" checked={showOff} onChange={e => setShowOff(e.target.checked)} />
              Hiện {offCount} rule đã tắt
            </label>
          )}
          <button className="btn btn-primary btn-sm" onClick={() => setEditFee({ rule: null, key: newIdempotencyKey() })}><IconPlus />Thêm rule phí</button>
        </>}>
        <div className="px-5"><ErrorBox error={fees.error} /></div>
        {fees.isPending ? <TableSkeleton cols={6} rows={3} /> : fees.data && (
          <div className="table-wrap">
            <table className="table table-hover">
              <thead><tr><th>Loại</th><th>Khoảng số tiền</th><th>Cách tính</th><th>Phí tối thiểu / tối đa</th><th>Hiệu lực</th><th>Trạng thái</th><th /></tr></thead>
              <tbody>
                {shownFees.map(r => (
                  <tr key={r.id} className={r.active ? '' : 'opacity-60'}>
                    <td className="font-medium text-stone-900">{label(r.transactionType)}</td>
                    <td className="whitespace-nowrap tabular-nums">{formatMoney(r.minAmount)} → {r.maxAmount ? formatMoney(r.maxAmount) : '∞'}</td>
                    <td className="whitespace-nowrap">
                      <span className="text-xs text-stone-500">{label(r.feeType)}</span>
                      <span className="block font-medium tabular-nums text-stone-900">
                        {r.feeType !== 'PERCENT' && formatMoney(r.flatAmount)}
                        {r.feeType === 'FLAT_PLUS_PERCENT' && ' + '}
                        {r.feeType !== 'FLAT' && formatRate(r.percentRate)}
                      </span>
                    </td>
                    <td className="whitespace-nowrap tabular-nums">{formatMoney(r.minFee)} / {r.maxFee ? formatMoney(r.maxFee) : '∞'}</td>
                    <td className="whitespace-nowrap text-xs text-stone-500">{formatDateTime(r.effectiveFrom)}<br />→ {r.effectiveTo ? formatDateTime(r.effectiveTo) : 'không hạn'}</td>
                    <td><Badge value={r.active ? 'ON' : 'OFF'} /></td>
                    <td className="text-right"><button className="btn btn-sm" onClick={() => setEditFee({ rule: r, key: newIdempotencyKey() })}><IconEdit />Sửa</button></td>
                  </tr>
                ))}
                {shownFees.length === 0 && <EmptyRow colSpan={7} title="Không có rule phí đang bật" hint="Mọi giao dịch đang miễn phí." />}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      <Card title={userId ? 'Hạn mức riêng của user' : 'Hạn mức mặc định'} flush
        description="Tính trên số tiền (không gồm phí), theo ngày/tháng giờ Việt Nam. Rule riêng của user thay thế rule mặc định cùng loại. Vượt hạn mức: 422 LIMIT_EXCEEDED."
        actions={<button className="btn btn-primary btn-sm" type="button" onClick={() => setEditLimit({ rule: null, key: newIdempotencyKey() })}><IconPlus />Thêm hạn mức</button>}>
        <form onSubmit={showUser} className="flex flex-wrap items-end gap-2 border-b border-stone-100 px-5 py-4">
          <div className="w-full sm:w-96">
            <label className="field-label" htmlFor="lim-user">User ID (trống = hạn mức mặc định)</label>
            <input id="lim-user" className="input font-mono" value={userInput} onChange={e => setUserInput(e.target.value)} placeholder="xxxxxxxx-xxxx-…" />
          </div>
          <button className="btn" type="submit" disabled={userInput.trim() !== '' && !isUuid(userInput)}><IconSearch />Xem</button>
        </form>
        <div className="px-5"><ErrorBox error={limits.error} /></div>
        {limits.isPending ? <TableSkeleton cols={6} rows={3} /> : limits.data && (
          <div className="table-wrap">
            <table className="table table-hover">
              <thead><tr><th>Loại</th><th>Kiểu</th><th className="num">Tối đa</th><th className="num">Số lần</th><th>Trạng thái</th><th>Cập nhật</th><th /></tr></thead>
              <tbody>
                {limits.data.map(r => (
                  <tr key={r.id}>
                    <td className="font-medium text-stone-900">{label(r.transactionType)}</td><td>{label(r.limitType)}</td>
                    <td className="num font-medium">{formatMoney(r.maxAmount, r.currency)}</td>
                    <td className="num">{r.maxCount?.toLocaleString('vi-VN') ?? '—'}</td>
                    <td><Badge value={r.active ? 'ON' : 'OFF'} /></td>
                    <td className="whitespace-nowrap text-xs text-stone-500">{formatDateTime(r.updatedAt)}</td>
                    <td className="text-right"><button className="btn btn-sm" onClick={() => setEditLimit({ rule: r, key: newIdempotencyKey() })}><IconEdit />Sửa</button></td>
                  </tr>
                ))}
                {limits.data.length === 0 && <EmptyRow colSpan={7} title={userId ? 'User này dùng hạn mức mặc định' : 'Không có hạn mức mặc định'} />}
              </tbody>
            </table>
          </div>
        )}
      </Card>

      {editFee && <FeeRuleDialog rule={editFee.rule} idempotencyKey={editFee.key} onClose={() => setEditFee(null)} />}
      {editLimit && <LimitRuleDialog rule={editLimit.rule} userId={userId || null} idempotencyKey={editLimit.key} onClose={() => setEditLimit(null)} />}
    </div>
  )
}
