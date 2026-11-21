import { useState, type FormEvent } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { IconSearch, IconX } from '../../components/icons'
import { Badge, Card, EmptyRow, ErrorBox, IdChip, PageHeader, Pagination, TableSkeleton, TxType } from '../../components/ui'
import { formatDateTime, label, localInputToIso } from '../../lib/format'
import { compareMoney, formatMoney, isValidMoneyInput } from '../../lib/money'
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
  const active = KEYS.filter(k => initial[k]).length
  return (
    <div>
      <PageHeader eyebrow="Vận hành" title="Giao dịch" description="Mọi giao dịch của hệ thống, mới nhất ở trên. Bấm một dòng để xem bút toán kép và hoàn tiền." />
      <form onSubmit={apply} className="mb-4 rounded-xl border border-stone-200 bg-white p-4 shadow-card">
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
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
          <div className="sm:col-span-2"><label className="field-label" htmlFor="f-wallet">Wallet ID (nguồn hoặc đích)</label><input id="f-wallet" className="input font-mono" value={form.walletId} onChange={set('walletId')} placeholder="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx" /></div>
          <div><label className="field-label" htmlFor="f-min">Số tiền từ (₫)</label><input id="f-min" inputMode="decimal" className="input" value={form.minAmount} onChange={set('minAmount')} placeholder="0" /></div>
          <div><label className="field-label" htmlFor="f-max">Số tiền đến (₫)</label><input id="f-max" inputMode="decimal" className="input" value={form.maxAmount} onChange={set('maxAmount')} placeholder="không giới hạn" /></div>
        </div>
        <div className="mt-4 flex flex-wrap items-center gap-2 border-t border-stone-100 pt-4">
          <button className="btn btn-primary" type="submit"><IconSearch />Lọc</button>
          {active > 0 && (
            <button className="btn btn-ghost" type="button" onClick={() => { setForm(Object.fromEntries(KEYS.map(k => [k, ''])) as FormState); setParams({}) }}>
              <IconX />Xóa {active} điều kiện
            </button>
          )}
          {formError && <span className="text-sm text-rose-700">{formError}</span>}
        </div>
      </form>

      <ErrorBox error={tx.error} />
      <Card flush>
        {tx.isPending ? <TableSkeleton cols={6} /> : tx.data && (
          <>
            <div className="table-wrap">
              <table className="table table-hover">
                <thead><tr><th>Thời điểm</th><th>Loại</th><th>Trạng thái</th><th className="num">Số tiền</th><th>Nguồn → Đích</th><th>Mô tả</th></tr></thead>
                <tbody>
                  {tx.data.items.map(t => (
                    <tr key={t.transactionId} className="cursor-pointer" onClick={() => navigate(`/transactions/${t.transactionId}`)}>
                      <td className="whitespace-nowrap text-stone-500">{formatDateTime(t.createdAt)}</td>
                      <td><TxType type={t.type} /></td>
                      <td><Badge value={t.status} /></td>
                      <td className="num font-semibold text-ink-900">{formatMoney(t.amount, t.currency)}{compareMoney(t.feeAmount, '0') > 0 && <span className="block text-[11px] font-normal text-stone-500">phí {formatMoney(t.feeAmount, t.currency)}</span>}</td>
                      <td className="whitespace-nowrap"><IdChip id={t.sourceWalletId} to={t.sourceWalletId ? `/wallets/${t.sourceWalletId}` : undefined} /><span className="mx-1 text-stone-300">→</span><IdChip id={t.destinationWalletId} to={t.destinationWalletId ? `/wallets/${t.destinationWalletId}` : undefined} /></td>
                      <td className="max-w-48 truncate text-stone-500">{t.description ?? ''}</td>
                    </tr>
                  ))}
                  {tx.data.items.length === 0 && <EmptyRow colSpan={6} title="Không có giao dịch phù hợp" hint="Thử nới khoảng thời gian hoặc bỏ bớt điều kiện." />}
                </tbody>
              </table>
            </div>
            <Pagination page={tx.data.page} totalPages={tx.data.totalPages} totalElements={tx.data.totalElements}
              onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
          </>
        )}
      </Card>
    </div>
  )
}
