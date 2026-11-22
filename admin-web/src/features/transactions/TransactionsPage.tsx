import { useState, type FormEvent } from 'react'
import { useNavigate, useSearchParams } from 'react-router'
import { IconArrowRight, IconFilter, IconSearch, IconX } from '../../components/icons'
import { Badge, Card, EmptyState, ErrorBox, IdChip, PageHeader, Pagination, TableSkeleton, TxType } from '../../components/ui'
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
  const extraActive = (['walletId', 'minAmount', 'maxAmount'] as const).filter(k => initial[k]).length
  const [more, setMore] = useState(extraActive > 0)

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
  const clear = () => { setForm(Object.fromEntries(KEYS.map(k => [k, ''])) as FormState); setParams({}) }
  const open = (id: string) => navigate(`/transactions/${id}`)
  return (
    <div>
      <PageHeader title="Giao dịch" description="Mọi giao dịch của hệ thống, mới nhất ở trên. Mở một giao dịch để xem bút toán kép hoặc hoàn tiền." />
      <form onSubmit={apply} className="mb-4 rounded-md border border-line bg-surface p-4">
        <div className="grid grid-cols-2 gap-3 lg:grid-cols-[repeat(4,minmax(0,1fr))_auto]">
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
          <div><label className="field-label" htmlFor="f-from">Từ (giờ máy)</label><input id="f-from" type="datetime-local" className="input" value={form.fromLocal} onChange={set('fromLocal')} /></div>
          <div><label className="field-label" htmlFor="f-to">Đến (giờ máy)</label><input id="f-to" type="datetime-local" className="input" value={form.toLocal} onChange={set('toLocal')} /></div>
          <div className="col-span-2 flex items-end gap-2 lg:col-span-1">
            <button className="btn" type="button" aria-expanded={more} aria-controls="f-more" onClick={() => setMore(m => !m)}>
              <IconFilter />Bộ lọc khác{extraActive > 0 && <span className="count bg-accent-soft text-accent">{extraActive}</span>}
            </button>
            <button className="btn btn-primary" type="submit"><IconSearch />Lọc</button>
          </div>
        </div>
        {/* Expands with grid-template-rows 0fr -> 1fr: height animates without measuring. */}
        <div id="f-more" className={`grid transition-[grid-template-rows] duration-200 ease-out ${more ? 'grid-rows-[1fr]' : 'grid-rows-[0fr]'}`} inert={!more}>
          <div className="overflow-hidden">
            <div className="grid grid-cols-2 gap-3 pt-3 lg:grid-cols-4">
              <div className="col-span-2"><label className="field-label" htmlFor="f-wallet">Mã ví (nguồn hoặc đích)</label><input id="f-wallet" className="input" value={form.walletId} onChange={set('walletId')} placeholder="UUID đầy đủ của ví" /></div>
              <div><label className="field-label" htmlFor="f-min">Số tiền từ (₫)</label><input id="f-min" inputMode="decimal" className="input figures" value={form.minAmount} onChange={set('minAmount')} placeholder="0" /></div>
              <div><label className="field-label" htmlFor="f-max">Số tiền đến (₫)</label><input id="f-max" inputMode="decimal" className="input figures" value={form.maxAmount} onChange={set('maxAmount')} placeholder="Không giới hạn" /></div>
            </div>
          </div>
        </div>
        {(active > 0 || formError) && (
          <div className="mt-3 flex flex-wrap items-center gap-3 border-t border-line pt-3">
            {active > 0 && <span className="text-label text-fg-2">Đang lọc theo {active} điều kiện</span>}
            {active > 0 && <button className="btn btn-ghost btn-sm" type="button" onClick={clear}><IconX />Xóa bộ lọc</button>}
            {formError && <span role="alert" className="text-danger">{formError}</span>}
          </div>
        )}
      </form>

      <ErrorBox error={tx.error} />
      <Card flush>
        {tx.isPending ? <TableSkeleton cols={5} /> : tx.data && (
          <>
            {/* Phones: one card per transaction, no sideways scrolling. */}
            <ul className="divide-y divide-line sm:hidden">
              {tx.data.items.map(t => (
                <li key={t.transactionId}>
                  <button type="button" onClick={() => open(t.transactionId)} className="flex w-full items-start gap-3 px-4 py-3 text-left hover:bg-raised/60">
                    <TxType type={t.type} compact />
                    <span className="min-w-0 flex-1">
                      <span className="block text-fg">{label(t.type)}</span>
                      <span className="figures block text-small text-fg-3">{formatDateTime(t.createdAt)}</span>
                      <span className="mt-1 block"><Badge value={t.status} /></span>
                    </span>
                    <span className="figures text-right font-semibold">
                      {formatMoney(t.amount, t.currency)}
                      {compareMoney(t.feeAmount, '0') > 0 && <span className="block text-small font-normal text-fg-3">phí {formatMoney(t.feeAmount, t.currency)}</span>}
                    </span>
                  </button>
                </li>
              ))}
            </ul>
            <div className="table-wrap hidden sm:block">
              <table className="table table-hover">
                <thead><tr><th>Thời điểm</th><th>Loại</th><th>Trạng thái</th><th className="hidden lg:table-cell">Nguồn, đích</th><th className="hidden xl:table-cell">Mô tả</th><th className="num">Số tiền</th></tr></thead>
                <tbody>
                  {tx.data.items.map(t => (
                    <tr key={t.transactionId} className="cursor-pointer focus-visible:outline-offset-[-2px]" tabIndex={0}
                      aria-label={`${label(t.type)} ${formatMoney(t.amount, t.currency)}, ${formatDateTime(t.createdAt)}`}
                      onClick={() => open(t.transactionId)} onKeyDown={e => { if (e.key === 'Enter') open(t.transactionId) }}>
                      <td className="figures whitespace-nowrap text-fg-2">{formatDateTime(t.createdAt)}</td>
                      <td><TxType type={t.type} /></td>
                      <td><Badge value={t.status} /></td>
                      <td className="hidden whitespace-nowrap lg:table-cell">
                        <IdChip id={t.sourceWalletId} to={t.sourceWalletId ? `/wallets/${t.sourceWalletId}` : undefined} />
                        <IconArrowRight className="mx-1 inline size-3.5 text-fg-3" /><span className="sr-only">đến</span>
                        <IdChip id={t.destinationWalletId} to={t.destinationWalletId ? `/wallets/${t.destinationWalletId}` : undefined} />
                      </td>
                      <td className="hidden max-w-56 truncate text-fg-2 xl:table-cell" title={t.description ?? undefined}>{t.description ?? ''}</td>
                      <td className="num font-semibold">{formatMoney(t.amount, t.currency)}{compareMoney(t.feeAmount, '0') > 0 && <span className="block text-small font-normal text-fg-3">phí {formatMoney(t.feeAmount, t.currency)}</span>}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            {tx.data.items.length === 0 && (
              <EmptyState title="Không có giao dịch khớp bộ lọc" hint="Nới khoảng thời gian hoặc bỏ bớt điều kiện."
                action={active > 0 ? <button className="btn" onClick={clear}><IconX />Xóa bộ lọc</button> : undefined} />
            )}
            <Pagination page={tx.data.page} totalPages={tx.data.totalPages} totalElements={tx.data.totalElements}
              onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
          </>
        )}
      </Card>
    </div>
  )
}
