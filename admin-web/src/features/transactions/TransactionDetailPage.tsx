import { useState, type ReactNode } from 'react'
import { Link, useParams } from 'react-router'
import { IconCheckCircle, IconClock, IconUndo, IconXCircle } from '../../components/icons'
import { Badge, Card, ConfirmDialog, DetailList, DetailRow, ErrorBox, IdChip, PageHeader, Spinner, TxType } from '../../components/ui'
import { toast } from '../../components/toast'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
import { compareMoney, formatMoney, sumMoney } from '../../lib/money'
import type { LedgerLineView } from '../../lib/types'
import { useReverse, useTransaction } from './api'

/** One side of the T-account: every line of that direction, then its total. */
function Side({ title, term, lines, currency, total, tone }: {
  title: string; term: string; lines: LedgerLineView[]; currency: string; total: string; tone: 'debit' | 'credit'
}) {
  const color = tone === 'debit' ? 'text-debit' : 'text-credit'
  return (
    <div className="flex flex-col">
      <p className="flex items-baseline justify-between border-b border-line-strong pb-2">
        <span className={`font-semibold ${color}`} title={term}>{title}</span>
        <span className="text-small text-fg-3">{term}</span>
      </p>
      <ul className="flex-1 divide-y divide-line">
        {lines.map((l, i) => (
          <li key={i} className="flex items-start justify-between gap-3 py-3">
            <span className="min-w-0">
              <IdChip id={l.walletId} to={`/wallets/${l.walletId}`} />
              <span className="figures block text-small text-fg-3">số dư sau {formatMoney(l.balanceAfter, currency)}</span>
            </span>
            <span className="figures shrink-0 whitespace-nowrap font-semibold">{formatMoney(l.amount, currency)}</span>
          </li>
        ))}
        {lines.length === 0 && <li className="py-3 text-fg-3">Không có dòng nào</li>}
      </ul>
      <p className="rule-sum figures flex justify-between font-semibold">
        <span>Tổng</span><span className="rule-total">{formatMoney(total, currency)}</span>
      </p>
    </div>
  )
}

function Step({ done, title, time, children }: { done: boolean; title: string; time?: string | null; children?: ReactNode }) {
  return (
    <li className="relative flex gap-3 pb-5 last:pb-0">
      <span className={`relative z-10 mt-0.5 grid size-5 shrink-0 place-items-center rounded-full ring-4 ring-surface ${done ? 'bg-accent-soft text-accent' : 'bg-raised text-fg-3'}`}>
        <span className="size-1.5 rounded-full bg-current" />
      </span>
      <div className="min-w-0">
        <p className="text-body font-medium text-fg">{title}</p>
        {time && <p className="text-small text-fg-3">{formatDateTime(time)}</p>}
        {children}
      </div>
    </li>
  )
}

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

  const debits = ledger.filter(l => l.direction === 'DEBIT')
  const credits = ledger.filter(l => l.direction === 'CREDIT')
  const debit = sumMoney(debits.map(l => l.amount))
  const credit = sumMoney(credits.map(l => l.amount))
  const balanced = compareMoney(debit, credit) === 0
  const hasFee = compareMoney(t.feeAmount, '0') > 0

  return (
    <div className="space-y-6">
      <PageHeader
        back={{ to: '/transactions', label: 'Danh sách giao dịch' }}
        title={<span className="flex flex-wrap items-center gap-3"><TxType type={t.type} compact /><span className="figures">{formatMoney(t.amount, t.currency)}</span><Badge value={t.status} /></span>}
        description={<>{label(t.type)}{hasFee && <>, phí <span className="figures">{formatMoney(t.feeAmount, t.currency)}</span></>}.{t.description && <> Mô tả: “{t.description}”.</>}</>}
        actions={reversible && <button className="btn btn-danger-outline" onClick={openDialog}><IconUndo />Hoàn tiền…</button>}
      />

      <div className="grid items-start gap-6 lg:grid-cols-5">
        <Card className="lg:col-span-3" title="Bút toán kép"
          description="Bên Nợ là tiền rời khỏi ví, bên Có là tiền vào ví. Hoàn tiền thêm các dòng ngược chiều; dòng gốc không bao giờ bị sửa hay xóa.">
          <div className="grid grid-cols-2 gap-x-6">
            <Side title="Nợ" term="DEBIT" lines={debits} currency={t.currency} total={debit} tone="debit" />
            <div className="border-l border-line-strong pl-6">
              <Side title="Có" term="CREDIT" lines={credits} currency={t.currency} total={credit} tone="credit" />
            </div>
          </div>
          <p className={`mt-5 flex items-center gap-2 rounded-sm px-3 py-2.5 ${balanced ? 'bg-raised text-fg-2' : 'bg-danger-soft font-medium text-danger'}`}>
            {balanced ? <IconCheckCircle className="size-5 text-ok" /> : <IconXCircle className="size-5" />}
            <span className="figures">Tổng Nợ {formatMoney(debit, t.currency)} {balanced ? '=' : '≠'} Tổng Có {formatMoney(credit, t.currency)}</span>
          </p>
        </Card>

        <div className="space-y-6 lg:col-span-2">
          <Card title="Diễn biến">
            <ol className="relative before:absolute before:bottom-2 before:left-[9px] before:top-2 before:w-px before:bg-line">
              <Step done title="Tạo giao dịch" time={t.createdAt} />
              <Step done={t.completedAt !== null} title={t.completedAt ? 'Ghi sổ, hoàn tất' : 'Chưa hoàn tất'} time={t.completedAt} />
              {reversedByTransactionId && (
                <Step done title="Đã được hoàn tiền">
                  <Link className="link text-small" to={`/transactions/${reversedByTransactionId}`}>Xem giao dịch hoàn</Link>
                </Step>
              )}
              {t.reversalOfId && (
                <Step done title="Là giao dịch hoàn cho">
                  <IdChip id={t.reversalOfId} to={`/transactions/${t.reversalOfId}`} />
                </Step>
              )}
            </ol>
          </Card>
          <Card title="Thông tin">
            <DetailList>
              <DetailRow label="Số tiền"><span className="figures font-semibold">{formatMoney(t.amount, t.currency)}</span></DetailRow>
              <DetailRow label="Phí"><span className="figures">{formatMoney(t.feeAmount, t.currency)}</span></DetailRow>
              <DetailRow label="Ví nguồn"><IdChip id={t.sourceWalletId} to={t.sourceWalletId ? `/wallets/${t.sourceWalletId}` : undefined} /></DetailRow>
              <DetailRow label="Ví đích"><IdChip id={t.destinationWalletId} to={t.destinationWalletId ? `/wallets/${t.destinationWalletId}` : undefined} /></DetailRow>
              <DetailRow label="Người thực hiện"><IdChip id={t.initiatedBy} to={`/users/${t.initiatedBy}`} /></DetailRow>
              <DetailRow label="Mô tả / lý do">{t.description ?? <span className="text-fg-3">—</span>}</DetailRow>
            </DetailList>
            {!reversible && t.type !== 'REVERSAL' && (
              <p className="mt-3 flex gap-2 rounded-sm bg-raised p-3 text-small text-fg-2">
                <IconClock className="size-4 shrink-0" />Chỉ hoàn được giao dịch đang ở trạng thái Hoàn tất.
              </p>
            )}
          </Card>
        </div>
      </div>

      <ConfirmDialog
        open={dialog !== null}
        title="Hoàn tiền giao dịch này?"
        confirmLabel="Hoàn tiền"
        danger icon={<IconUndo />}
        pending={reverse.isPending}
        error={reverse.error}
        confirmDisabled={reason.trim().length === 0 || reason.length > 255}
        onCancel={() => setDialog(null)}
        onConfirm={() => dialog && reverse.mutate(
          { transactionId: t.transactionId, reason: reason.trim(), idempotencyKey: dialog.key },
          { onSuccess: r => { toast('success', `Đã hoàn tiền giao dịch ${t.transactionId.slice(0, 8)}`, <>Giao dịch hoàn có mã <span className="figures">{r.reversalTransactionId.slice(0, 8)}</span>.</>); setDialog(null) } })}>
        <p className="mb-3 text-fg">
          Hoàn tiền tạo {ledger.length} bút toán đảo cho <b className="figures">{formatMoney(t.amount, t.currency)}</b>
          {hasFee && <> và phí <span className="figures">{formatMoney(t.feeAmount, t.currency)}</span></>}. Tiền quay về ví nguồn ngay.
          {' '}<b>Không thể thu hồi</b>: muốn đảo lại phải tạo một giao dịch mới.
        </p>
        <label className="field-label" htmlFor="reason">Lý do (bắt buộc, lưu vào giao dịch hoàn và nhật ký)</label>
        <textarea id="reason" className="input" rows={3} maxLength={255} value={reason} onChange={e => setReason(e.target.value)}
          disabled={reverse.isPending || reverse.isError} placeholder="Ví dụ: khiếu nại #123, chuyển nhầm người nhận" />
        <div className="mt-1 flex justify-between gap-3 text-small text-fg-3">
          <span>{reverse.isError ? 'Đã gửi một lần nên lý do được giữ nguyên khi thử lại.' : ''}</span>
          <span className="figures">{reason.length}/255</span>
        </div>
      </ConfirmDialog>
    </div>
  )
}
