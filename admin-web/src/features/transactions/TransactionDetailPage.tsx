import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { IconCheckCircle, IconUndo, IconXCircle } from '../../components/icons'
import { Badge, Card, ConfirmDialog, DetailList, DetailRow, ErrorBox, IdChip, PageHeader, Spinner, TxType } from '../../components/ui'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import { compareMoney, formatMoney, sumMoney } from '../../lib/money'
import { useReverse, useTransaction } from './api'

export function TransactionDetailPage() {
  const { id = '' } = useParams()
  const detail = useTransaction(id)
  const reverse = useReverse()
  const [dialog, setDialog] = useState<{ key: string } | null>(null)
  const [reason, setReason] = useState('')

  if (detail.isPending) return <Spinner />
  if (detail.error) return <ErrorBox error={detail.error} />
  const { transaction: t, ledger, reversedByTransactionId } = detail.data
  const reversible = t.status === 'COMPLETED' && t.type !== 'REVERSAL'

  function openDialog() {
    reverse.reset()
    setReason('')
    setDialog({ key: newIdempotencyKey() }) // generated once: a retry after a timeout reuses it
  }

  const debit = sumMoney(ledger.filter(l => l.direction === 'DEBIT').map(l => l.amount))
  const credit = sumMoney(ledger.filter(l => l.direction === 'CREDIT').map(l => l.amount))
  const balanced = compareMoney(debit, credit) === 0

  return (
    <div>
      <PageHeader
        back={{ to: '/transactions', label: 'Danh sách giao dịch' }}
        title={<span className="flex flex-wrap items-center gap-3"><TxType type={t.type} /><span className="tabular-nums">{formatMoney(t.amount, t.currency)}</span><Badge value={t.status} /></span>}
        description={<>Tạo lúc {formatDateTime(t.createdAt)} · mã <IdChip id={t.transactionId} /></>}
        actions={reversible && <button className="btn btn-danger" onClick={openDialog}><IconUndo />Hoàn tiền…</button>}
      />
      {reverse.data && (
        <div className="mb-4 flex items-center gap-2 rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-900">
          <IconCheckCircle className="size-5 shrink-0 text-emerald-600" />
          <span>Đã hoàn tiền. Giao dịch đảo: <Link className="font-mono font-medium underline" to={`/transactions/${reverse.data.reversalTransactionId}`}>{reverse.data.reversalTransactionId}</Link></span>
        </div>
      )}

      <div className="grid gap-6 lg:grid-cols-5">
        <Card title="Thông tin giao dịch" className="lg:col-span-2">
          <DetailList>
            <DetailRow label="Số tiền"><span className="font-semibold tabular-nums">{formatMoney(t.amount, t.currency)}</span></DetailRow>
            <DetailRow label="Phí"><span className="tabular-nums">{formatMoney(t.feeAmount, t.currency)}</span></DetailRow>
            <DetailRow label="Hoàn tất lúc">{formatDateTime(t.completedAt)}</DetailRow>
            <DetailRow label="Ví nguồn"><IdChip id={t.sourceWalletId} to={t.sourceWalletId ? `/transactions?walletId=${t.sourceWalletId}` : undefined} /></DetailRow>
            <DetailRow label="Ví đích"><IdChip id={t.destinationWalletId} to={t.destinationWalletId ? `/transactions?walletId=${t.destinationWalletId}` : undefined} /></DetailRow>
            <DetailRow label="Người thực hiện"><IdChip id={t.initiatedBy} to={`/users/${t.initiatedBy}`} /></DetailRow>
            <DetailRow label="Mô tả / lý do">{t.description ?? <span className="text-slate-400">—</span>}</DetailRow>
            {t.reversalOfId && <DetailRow label="Hoàn cho"><IdChip id={t.reversalOfId} to={`/transactions/${t.reversalOfId}`} /></DetailRow>}
            {reversedByTransactionId && <DetailRow label="Bị hoàn bởi"><IdChip id={reversedByTransactionId} to={`/transactions/${reversedByTransactionId}`} /></DetailRow>}
          </DetailList>
        </Card>

        <Card title="Bút toán kép (ledger)" className="lg:col-span-3" flush
          description="Hoàn tiền tạo các dòng ngược chiều với từng dòng dưới đây; dòng gốc không bao giờ bị sửa hay xóa.">
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Ví</th><th>Chiều</th><th className="num">Số tiền</th><th className="num">Số dư sau</th></tr></thead>
              <tbody>
                {ledger.map((l, i) => (
                  <tr key={i}>
                    <td><IdChip id={l.walletId} /></td>
                    <td>
                      <span className={`inline-flex items-center rounded-md px-2 py-0.5 text-xs font-semibold ${l.direction === 'DEBIT' ? 'bg-rose-50 text-rose-700' : 'bg-emerald-50 text-emerald-700'}`}>
                        {l.direction === 'DEBIT' ? 'Nợ · DEBIT' : 'Có · CREDIT'}
                      </span>
                    </td>
                    <td className={`num font-semibold ${l.direction === 'DEBIT' ? 'text-rose-700' : 'text-emerald-700'}`}>
                      {l.direction === 'DEBIT' ? '−' : '+'}{formatMoney(l.amount, t.currency)}
                    </td>
                    <td className="num text-slate-500">{formatMoney(l.balanceAfter, t.currency)}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <div className={`flex items-center gap-2 border-t border-slate-100 px-4 py-3 text-sm ${balanced ? 'text-emerald-700' : 'text-rose-700'}`}>
            {balanced ? <IconCheckCircle className="size-4" /> : <IconXCircle className="size-4" />}
            Tổng Nợ {formatMoney(debit, t.currency)} {balanced ? '=' : '≠'} Tổng Có {formatMoney(credit, t.currency)}
          </div>
        </Card>
      </div>

      <ConfirmDialog
        open={dialog !== null}
        title="Xác nhận hoàn tiền"
        confirmLabel="Hoàn tiền"
        danger
        pending={reverse.isPending}
        error={reverse.error}
        confirmDisabled={reason.trim().length === 0 || reason.length > 255}
        onCancel={() => setDialog(null)}
        onConfirm={() => dialog && reverse.mutate(
          { transactionId: t.transactionId, reason: reason.trim(), idempotencyKey: dialog.key },
          { onSuccess: () => setDialog(null) })}>
        <p className="mb-3">Hoàn <b>{formatMoney(t.amount, t.currency)}</b> của giao dịch {label(t.type).toLowerCase()} này? Thao tác ghi bút toán đảo và không thể tự hủy.</p>
        <label className="field-label" htmlFor="reason">Lý do (bắt buộc, lưu vào giao dịch hoàn)</label>
        <textarea id="reason" className="input" rows={3} maxLength={255} value={reason} onChange={e => setReason(e.target.value)} placeholder="vd: Khiếu nại #123, chuyển nhầm" />
        <p className="mt-1 text-right text-xs text-slate-400">{reason.length}/255</p>
      </ConfirmDialog>
    </div>
  )
}
