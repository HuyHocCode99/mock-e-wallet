import { useState } from 'react'
import { ConfirmDialog } from '../../components/ui'
import { toast } from '../../components/toast'
import { isValidMoneyInput } from '../../lib/money'
import type { LimitRuleRequest, LimitRuleView, LimitType } from '../../lib/types'
import { useSaveLimitRule } from './api'

export function LimitRuleDialog({ rule, userId, idempotencyKey, onClose }: {
  rule: LimitRuleView | null; userId: string | null; idempotencyKey: string; onClose: () => void
}) {
  const [transactionType, setTransactionType] = useState<string>(rule?.transactionType ?? 'TRANSFER')
  const [limitType, setLimitType] = useState<LimitType>(rule?.limitType ?? 'DAILY')
  const [maxAmount, setMaxAmount] = useState(rule?.maxAmount ?? '')
  const [maxCount, setMaxCount] = useState(rule?.maxCount?.toString() ?? '')
  const [active, setActive] = useState(rule?.active ?? true)
  const save = useSaveLimitRule()
  const locked = save.isPending || save.isError
  const owner = rule ? rule.userId : userId

  const amountOk = isValidMoneyInput(maxAmount) && /[1-9]/.test(maxAmount)
  const countOk = maxCount.trim() === '' || /^[1-9]\d{0,8}$/.test(maxCount.trim())

  function submit() {
    const body: LimitRuleRequest = {
      userId: owner, transactionType, limitType, currency: 'VND', maxAmount: maxAmount.trim(),
      maxCount: maxCount.trim() === '' ? null : Number.parseInt(maxCount.trim(), 10), active,
    }
    save.mutate({ id: rule?.id, body, idempotencyKey }, {
      onSuccess: () => { toast('success', rule ? 'Đã lưu hạn mức' : 'Đã tạo hạn mức', 'Thay đổi đã ghi vào nhật ký admin.'); onClose() },
    })
  }

  return (
    <ConfirmDialog open title={rule ? 'Sửa hạn mức' : 'Thêm hạn mức'} confirmLabel={rule ? 'Lưu' : 'Tạo'}
      pending={save.isPending} error={save.error} confirmDisabled={!amountOk || !countOk}
      onCancel={onClose} onConfirm={submit}>
      <p className="mb-3 text-xs text-stone-500">
        {owner ? <>Riêng cho user <span className="font-mono">{owner}</span>: thay thế rule mặc định cùng loại.</> : 'Rule mặc định cho mọi người dùng.'}
      </p>
      <div className="grid grid-cols-2 gap-3">
        <div>
          <label className="field-label" htmlFor="lim-type">Loại giao dịch</label>
          <select id="lim-type" className="input" disabled={locked || rule !== null} value={transactionType} onChange={e => setTransactionType(e.target.value)}>
            <option value="TRANSFER">Chuyển tiền</option><option value="CASH_OUT">Rút tiền</option>
            <option value="CASH_IN">Nạp tiền</option><option value="ALL">Mọi loại (cộng dồn)</option>
          </select>
        </div>
        <div>
          <label className="field-label" htmlFor="lim-kind">Kiểu</label>
          <select id="lim-kind" className="input" disabled={locked || rule !== null} value={limitType} onChange={e => setLimitType(e.target.value as LimitType)}>
            <option value="PER_TRANSACTION">Mỗi giao dịch</option><option value="DAILY">Theo ngày</option><option value="MONTHLY">Theo tháng</option>
          </select>
        </div>
        <div>
          <label className="field-label" htmlFor="lim-amount">Số tiền tối đa (₫)</label>
          <input id="lim-amount" className="input" inputMode="decimal" disabled={locked} value={maxAmount} onChange={e => setMaxAmount(e.target.value)} />
        </div>
        <div>
          <label className="field-label" htmlFor="lim-count">Số lần tối đa (trống = không giới hạn)</label>
          <input id="lim-count" className="input" inputMode="numeric" disabled={locked || limitType === 'PER_TRANSACTION'} value={maxCount} onChange={e => setMaxCount(e.target.value)} />
        </div>
      </div>
      <label className="mt-3 flex items-center gap-2"><input type="checkbox" aria-label="Đang bật" disabled={locked} checked={active} onChange={e => setActive(e.target.checked)} /> Đang bật</label>
      {!amountOk && maxAmount !== '' && <p className="mt-2 text-xs text-red-700">Số tiền phải lớn hơn 0, tối đa 4 chữ số thập phân.</p>}
      {!countOk && <p className="mt-2 text-xs text-red-700">Số lần phải là số nguyên dương.</p>}
      <p className="mt-2 text-xs text-stone-500">Mỗi chỗ (user hoặc mặc định + loại + kiểu) chỉ có một rule đang bật; trùng thì máy chủ trả 409.</p>
    </ConfirmDialog>
  )
}
