import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { Badge, Card, ConfirmDialog, ErrorBox, Spinner } from '../../components/ui'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import { formatMoney } from '../../lib/money'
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

  return (
    <div className="space-y-4">
      <Link to="/transactions" className="text-sm text-indigo-700 hover:underline">← Danh sách giao dịch</Link>
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">{label(t.type)} {formatMoney(t.amount, t.currency)} <Badge value={t.status} /></h1>
        {reversible && <button className="btn btn-danger" onClick={openDialog}>Hoàn tiền (Reversal)…</button>}
      </div>
      {reverse.data && (
        <p className="rounded bg-emerald-50 p-2 text-sm text-emerald-800">
          Đã hoàn tiền. Giao dịch đảo: <Link className="font-mono underline" to={`/transactions/${reverse.data.reversalTransactionId}`}>{reverse.data.reversalTransactionId}</Link>
        </p>
      )}

      <div className="grid gap-4 md:grid-cols-2">
        <Card title="Thông tin">
          <dl className="grid grid-cols-3 gap-y-1 text-sm">
            <dt className="text-slate-500">ID</dt><dd className="col-span-2 font-mono text-xs">{t.transactionId}</dd>
            <dt className="text-slate-500">Tạo lúc</dt><dd className="col-span-2">{formatDateTime(t.createdAt)}</dd>
            <dt className="text-slate-500">Hoàn tất</dt><dd className="col-span-2">{formatDateTime(t.completedAt)}</dd>
            <dt className="text-slate-500">Phí</dt><dd className="col-span-2">{formatMoney(t.feeAmount, t.currency)}</dd>
            <dt className="text-slate-500">Ví nguồn</dt><dd className="col-span-2 font-mono text-xs">{t.sourceWalletId ?? '—'}</dd>
            <dt className="text-slate-500">Ví đích</dt><dd className="col-span-2 font-mono text-xs">{t.destinationWalletId ?? '—'}</dd>
            <dt className="text-slate-500">Người thực hiện</dt><dd className="col-span-2 font-mono text-xs">{t.initiatedBy}</dd>
            <dt className="text-slate-500">Mô tả / lý do</dt><dd className="col-span-2">{t.description ?? '—'}</dd>
            {t.reversalOfId && <><dt className="text-slate-500">Hoàn cho</dt><dd className="col-span-2"><Link className="font-mono text-xs text-indigo-700 underline" to={`/transactions/${t.reversalOfId}`}>{t.reversalOfId}</Link></dd></>}
            {reversedByTransactionId && <><dt className="text-slate-500">Bị hoàn bởi</dt><dd className="col-span-2"><Link className="font-mono text-xs text-indigo-700 underline" to={`/transactions/${reversedByTransactionId}`}>{reversedByTransactionId}</Link></dd></>}
          </dl>
        </Card>
        <Card title="Bút toán kép (ledger)">
          <table className="table">
            <thead><tr><th>Ví</th><th>Chiều</th><th className="text-right">Số tiền</th><th className="text-right">Số dư sau</th></tr></thead>
            <tbody>
              {ledger.map((l, i) => (
                <tr key={i}>
                  <td className="font-mono text-xs">{l.walletId.slice(0, 8)}</td>
                  <td>{label(l.direction)}</td>
                  <td className="text-right">{formatMoney(l.amount, t.currency)}</td>
                  <td className="text-right text-slate-600">{formatMoney(l.balanceAfter, t.currency)}</td>
                </tr>
              ))}
            </tbody>
          </table>
          <p className="mt-2 text-xs text-slate-500">Hoàn tiền tạo các dòng ngược chiều với từng dòng trên; dòng gốc không bao giờ bị sửa hay xóa.</p>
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
        <p className="mb-2">Hoàn <b>{formatMoney(t.amount, t.currency)}</b> của giao dịch {label(t.type).toLowerCase()} này? Thao tác ghi bút toán đảo và không thể tự hủy.</p>
        <label className="field-label" htmlFor="reason">Lý do (bắt buộc, lưu vào giao dịch hoàn)</label>
        <textarea id="reason" className="input" rows={3} maxLength={255} value={reason} onChange={e => setReason(e.target.value)} placeholder="vd: Khiếu nại #123, chuyển nhầm" />
        <p className="mt-1 text-right text-xs text-slate-400">{reason.length}/255</p>
      </ConfirmDialog>
    </div>
  )
}
