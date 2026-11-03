import { useState, type FormEvent } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { Badge, ErrorBox, Pagination, Spinner } from '../../components/ui'
import { formatDateTime, label, localInputToIso, shortId } from '../../lib/format'
import { formatMoney, isValidMoneyInput } from '../../lib/money'
import { useTransactions } from './api'

const KEYS = ['fromLocal', 'toLocal', 'type', 'status', 'walletId', 'minAmount', 'maxAmount'] as const
type FormState = Record<(typeof KEYS)[number], string>

export function TransactionsPage() {
  const navigate = useNavigate()
  const [params, setParams] = useSearchParams()
  const initial = Object.fromEntries(KEYS.map(k => [k, params.get(k) ?? ''])) as FormState
  const [form, setForm] = useState<FormState>(initial)
  const [formError, setFormError] = useState<string | null>(null)

  const page = Number(params.get('page') ?? 0)
  const tx = useTransactions({
    from: localInputToIso(initial.fromLocal), to: localInputToIso(initial.toLocal),
    type: initial.type || undefined, status: initial.status || undefined, walletId: initial.walletId || undefined,
    minAmount: initial.minAmount || undefined, maxAmount: initial.maxAmount || undefined, page,
  })

  function apply(e: FormEvent) {
    e.preventDefault()
    for (const k of ['minAmount', 'maxAmount'] as const) {
      if (form[k] && !isValidMoneyInput(form[k])) {
        setFormError('Số tiền phải là số dương, tối đa 4 chữ số thập phân (vd 150000 hoặc 42.5)')
        return
      }
    }
    setFormError(null)
    setParams(Object.fromEntries(Object.entries(form).filter(([, v]) => v.trim()).map(([k, v]) => [k, v.trim()])))
  }

  const set = (k: keyof FormState) => (e: { target: { value: string } }) => setForm({ ...form, [k]: e.target.value })
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Giao dịch</h1>
      <form onSubmit={apply} className="grid grid-cols-2 gap-2 rounded-lg border border-slate-200 bg-white p-3 md:grid-cols-4">
        <div><label className="field-label" htmlFor="f-from">Từ (giờ máy)</label><input id="f-from" type="datetime-local" className="input" value={form.fromLocal} onChange={set('fromLocal')} /></div>
        <div><label className="field-label" htmlFor="f-to">Đến (giờ máy)</label><input id="f-to" type="datetime-local" className="input" value={form.toLocal} onChange={set('toLocal')} /></div>
        <div>
          <label className="field-label" htmlFor="f-type">Loại</label>
          <select id="f-type" className="input" value={form.type} onChange={set('type')}>
            <option value="">Tất cả</option>{['TRANSFER', 'CASH_IN', 'CASH_OUT', 'REVERSAL'].map(t => <option key={t} value={t}>{label(t)}</option>)}
          </select>
        </div>
        <div>
          <label className="field-label" htmlFor="f-status">Trạng thái</label>
          <select id="f-status" className="input" value={form.status} onChange={set('status')}>
            <option value="">Tất cả</option>{['COMPLETED', 'REVERSED', 'PENDING', 'FAILED'].map(t => <option key={t} value={t}>{label(t)}</option>)}
          </select>
        </div>
        <div className="col-span-2"><label className="field-label" htmlFor="f-wallet">Wallet ID (nguồn hoặc đích)</label><input id="f-wallet" className="input font-mono" value={form.walletId} onChange={set('walletId')} placeholder="uuid" /></div>
        <div><label className="field-label" htmlFor="f-min">Số tiền từ</label><input id="f-min" inputMode="decimal" className="input" value={form.minAmount} onChange={set('minAmount')} /></div>
        <div><label className="field-label" htmlFor="f-max">Số tiền đến</label><input id="f-max" inputMode="decimal" className="input" value={form.maxAmount} onChange={set('maxAmount')} /></div>
        <div className="col-span-2 flex items-end gap-2 md:col-span-4">
          <button className="btn btn-primary" type="submit">Lọc</button>
          <button className="btn" type="button" onClick={() => { setForm(Object.fromEntries(KEYS.map(k => [k, ''])) as FormState); setParams({}) }}>Xóa lọc</button>
          {formError && <span className="text-sm text-red-700">{formError}</span>}
        </div>
      </form>

      <ErrorBox error={tx.error} />
      {tx.isPending ? <Spinner /> : tx.data && (
        <div className="rounded-lg border border-slate-200 bg-white p-3">
          <table className="table">
            <thead><tr><th>Thời điểm</th><th>Loại</th><th>Trạng thái</th><th className="text-right">Số tiền</th><th>Nguồn → Đích</th><th>Mô tả</th></tr></thead>
            <tbody>
              {tx.data.items.map(t => (
                <tr key={t.transactionId} className="cursor-pointer hover:bg-slate-50" onClick={() => navigate(`/transactions/${t.transactionId}`)}>
                  <td className="whitespace-nowrap text-slate-600">{formatDateTime(t.createdAt)}</td>
                  <td>{label(t.type)}</td><td><Badge value={t.status} /></td>
                  <td className="whitespace-nowrap text-right font-medium">{formatMoney(t.amount, t.currency)}</td>
                  <td className="font-mono text-xs text-slate-500">{shortId(t.sourceWalletId)} → {shortId(t.destinationWalletId)}</td>
                  <td className="max-w-48 truncate text-slate-600">{t.description ?? ''}</td>
                </tr>
              ))}
              {tx.data.items.length === 0 && <tr><td colSpan={6} className="text-slate-500">Không có giao dịch phù hợp.</td></tr>}
            </tbody>
          </table>
          <Pagination page={tx.data.page} totalPages={tx.data.totalPages} totalElements={tx.data.totalElements}
            onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
        </div>
      )}
    </div>
  )
}
