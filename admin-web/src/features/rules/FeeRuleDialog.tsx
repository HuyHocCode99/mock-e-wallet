import { useState } from 'react'
import { ConfirmDialog } from '../../components/ui'
import { toast } from '../../components/toast'
import { isoToLocalInput, localInputToIso } from '../../lib/format'
import { compareMoney, formatRate, isValidMoneyInput, isValidRateInput } from '../../lib/money'
import type { FeeRuleRequest, FeeRuleView, FeeType } from '../../lib/types'
import { useSaveFeeRule } from './api'

/** Form state: every field is the text of its input (money stays a string end to end). */
interface Form {
  transactionType: string; feeType: FeeType; flatAmount: string; percentRate: string
  minAmount: string; maxAmount: string; minFee: string; maxFee: string
  active: boolean; effectiveFrom: string; effectiveTo: string
}

function toForm(r: FeeRuleView | null): Form {
  return {
    transactionType: r?.transactionType ?? 'TRANSFER', feeType: r?.feeType ?? 'PERCENT',
    flatAmount: r?.flatAmount ?? '0', percentRate: r?.percentRate ?? '0',
    minAmount: r?.minAmount ?? '0', maxAmount: r?.maxAmount ?? '', minFee: r?.minFee ?? '0', maxFee: r?.maxFee ?? '',
    active: r?.active ?? true, effectiveFrom: isoToLocalInput(r?.effectiveFrom), effectiveTo: isoToLocalInput(r?.effectiveTo),
  }
}

/**
 * Client-side checks for a quick message, same rules as AdminRuleService.apply and the DB CHECKs (the backend
 * validates everything again). Catching them here matters: after the first send the form is locked.
 */
function problems(f: Form, rule: FeeRuleView | null): string[] {
  const out: string[] = []
  for (const [name, value, optional] of [
    ['Phí cố định', f.flatAmount, false], ['Số tiền từ', f.minAmount, false], ['Số tiền đến', f.maxAmount, true],
    ['Phí tối thiểu', f.minFee, false], ['Phí tối đa', f.maxFee, true],
  ] as const) {
    if (!(optional && value.trim() === '') && !isValidMoneyInput(value)) out.push(`${name}: số không âm, tối đa 4 chữ số thập phân`)
  }
  if (!isValidRateInput(f.percentRate)) out.push('Tỉ lệ: số từ 0 đến 1, tối đa 6 chữ số thập phân (0.001 = 0,1 %)')
  const both = (a: string, b: string) => isValidMoneyInput(a) && b.trim() !== '' && isValidMoneyInput(b)
  if (both(f.minAmount, f.maxAmount) && compareMoney(f.maxAmount, f.minAmount) <= 0) out.push('Số tiền đến phải lớn hơn số tiền từ')
  if (both(f.minFee, f.maxFee) && compareMoney(f.maxFee, f.minFee) < 0) out.push('Phí tối đa phải lớn hơn hoặc bằng phí tối thiểu')
  // An empty "from" keeps the stored one when editing, or means "now" for a new rule (as on the server).
  const to = localInputToIso(f.effectiveTo)
  const from = localInputToIso(f.effectiveFrom) ?? rule?.effectiveFrom ?? new Date().toISOString()
  if (to && Date.parse(to) <= Date.parse(from)) out.push('Hiệu lực đến phải sau hiệu lực từ')
  return out
}

/** The input only has minutes: an untouched field sends the exact stored instant back, not a rounded one. */
function instant(input: string, original: string | null | undefined): string | null {
  if (original && input === isoToLocalInput(original)) return original
  return localInputToIso(input) ?? null
}

export function FeeRuleDialog({ rule, idempotencyKey, onClose }: { rule: FeeRuleView | null; idempotencyKey: string; onClose: () => void }) {
  const [f, setF] = useState<Form>(() => toForm(rule))
  const save = useSaveFeeRule()
  const errors = problems(f, rule)
  const locked = save.isPending || save.isError   // the body is part of the request hash: frozen once sent
  const set = <K extends keyof Form>(k: K, v: Form[K]) => setF(prev => ({ ...prev, [k]: v }))

  function submit() {
    const body: FeeRuleRequest = {
      transactionType: f.transactionType, currency: 'VND', feeType: f.feeType,
      flatAmount: f.flatAmount.trim(), percentRate: f.percentRate.trim(),
      minAmount: f.minAmount.trim(), maxAmount: f.maxAmount.trim() || null,
      minFee: f.minFee.trim(), maxFee: f.maxFee.trim() || null,
      active: f.active, effectiveFrom: instant(f.effectiveFrom, rule?.effectiveFrom), effectiveTo: instant(f.effectiveTo, rule?.effectiveTo),
    }
    save.mutate({ id: rule?.id, body, idempotencyKey }, {
      onSuccess: () => { toast('success', rule ? 'Đã lưu rule phí' : 'Đã tạo rule phí', 'Thay đổi đã ghi vào nhật ký admin.'); onClose() },
    })
  }

  const text = (k: keyof Form, labelText: string, hint?: string) => (
    <div>
      <label className="field-label" htmlFor={`fee-${k}`}>{labelText}</label>
      <input id={`fee-${k}`} className="input" inputMode="decimal" disabled={locked} value={String(f[k])}
        onChange={e => set(k, e.target.value as never)} />
      {hint && <p className="mt-0.5 text-small text-fg-3">{hint}</p>}
    </div>
  )

  return (
    <ConfirmDialog open title={rule ? 'Sửa rule phí' : 'Thêm rule phí'} confirmLabel={rule ? 'Lưu' : 'Tạo'}
      pending={save.isPending} error={save.error} confirmDisabled={errors.length > 0}
      onCancel={onClose} onConfirm={submit}>
      <div className="grid grid-cols-2 gap-3">
        <div>
          <label className="field-label" htmlFor="fee-type">Loại giao dịch</label>
          <select id="fee-type" className="input" disabled={locked || rule !== null} value={f.transactionType} onChange={e => set('transactionType', e.target.value)}>
            <option value="TRANSFER">Chuyển tiền</option><option value="CASH_OUT">Rút tiền</option><option value="CASH_IN">Nạp tiền</option>
          </select>
        </div>
        <div>
          <label className="field-label" htmlFor="fee-kind">Cách tính</label>
          <select id="fee-kind" className="input" disabled={locked} value={f.feeType} onChange={e => set('feeType', e.target.value as FeeType)}>
            <option value="FLAT">Cố định</option><option value="PERCENT">Phần trăm</option><option value="FLAT_PLUS_PERCENT">Cố định + %</option>
          </select>
        </div>
        {text('flatAmount', 'Phí cố định (₫)')}
        {text('percentRate', 'Tỉ lệ (phân số)', isValidRateInput(f.percentRate) ? `= ${formatRate(f.percentRate)}` : undefined)}
        {text('minAmount', 'Áp dụng từ số tiền (₫, tính cả)')}
        {text('maxAmount', 'Đến dưới số tiền (₫, trống = không giới hạn)')}
        {text('minFee', 'Phí tối thiểu (₫)')}
        {text('maxFee', 'Phí tối đa (₫, trống = không giới hạn)')}
        <div>
          <label className="field-label" htmlFor="fee-from">Hiệu lực từ (giờ VN, trống = ngay)</label>
          <input id="fee-from" type="datetime-local" className="input" disabled={locked} value={f.effectiveFrom} onChange={e => set('effectiveFrom', e.target.value)} />
        </div>
        <div>
          <label className="field-label" htmlFor="fee-to">Hiệu lực đến (giờ VN, trống = mãi mãi)</label>
          <input id="fee-to" type="datetime-local" className="input" disabled={locked} value={f.effectiveTo} onChange={e => set('effectiveTo', e.target.value)} />
        </div>
      </div>
      <label className="mt-3 flex items-center gap-2"><input type="checkbox" aria-label="Đang bật" disabled={locked} checked={f.active} onChange={e => set('active', e.target.checked)} /> Đang bật</label>
      {errors.length > 0 && <ul className="mt-2 list-inside list-disc text-small text-danger">{errors.map(e => <li key={e}>{e}</li>)}</ul>}
      <p className="mt-2 text-small text-fg-3">Phí áp cho giao dịch đọc rule sau khi lưu. Rule không bao giờ bị xóa: muốn ngừng thì bỏ chọn “Đang bật”.</p>
    </ConfirmDialog>
  )
}
