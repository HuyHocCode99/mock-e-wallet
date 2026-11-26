import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { IconBuilding, IconSnowflake, IconTransfer, IconUnlock, IconUsers } from '../../components/icons'
import {
  Badge, Card, ConfirmDialog, DetailList, DetailRow, EmptyRow, ErrorBox, IdChip, PageHeader, Pagination, ReasonField, Spinner,
  TableSkeleton, TxType,
} from '../../components/ui'
import { toast } from '../../components/toast'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime } from '../../lib/format'
import { formatMoney, toMinor } from '../../lib/money'
import { useTransactions, walletChange } from '../transactions/api'
import { useSetWalletStatus } from '../users/api'
import { useWallet } from './api'

const SYSTEM_HELP: Record<string, string> = {
  SYSTEM_CASH: 'Đối ứng của nạp và rút tiền. Số dư âm là bình thường: trị tuyệt đối bằng tổng tiền đã nạp ròng vào hệ thống.',
  SYSTEM_FEE: 'Nhận phí của mọi giao dịch có phí (dòng CREDIT thứ ba của bút toán).',
}

export function WalletDetailPage() {
  const { id = '' } = useParams()
  const wallet = useWallet(id)
  const [page, setPage] = useState(0)
  const tx = useTransactions({ walletId: id, page })
  const setStatus = useSetWalletStatus()
  const [pending, setPending] = useState<{ action: 'freeze' | 'unfreeze'; key: string } | null>(null)
  const [reason, setReason] = useState('')

  if (wallet.isPending) return <Spinner />
  if (wallet.error) return <ErrorBox error={wallet.error} />
  const w = wallet.data
  const system = w.walletType === 'SYSTEM'
  const negative = toMinor(w.balance) < 0n
  const open = (action: 'freeze' | 'unfreeze') => { setStatus.reset(); setReason(''); setPending({ action, key: newIdempotencyKey() }) }

  return (
    <div className="space-y-6">
      <PageHeader
        back={w.userId ? { to: `/users/${w.userId}`, label: 'Chủ ví' } : { to: '/', label: 'Bảng điều khiển' }}
        title={<span className="flex flex-wrap items-center gap-3">{system ? w.systemCode : <>Ví <span className="figures">{id.slice(0, 8)}</span></>}<Badge value={w.status} /></span>}
        description={system ? SYSTEM_HELP[w.systemCode ?? ''] : 'Số dư chỉ thay đổi qua bút toán: giao dịch của người dùng hoặc hoàn tiền của admin.'}
        actions={!system && <>
          {w.status === 'ACTIVE' && <button className="btn btn-danger-outline" onClick={() => open('freeze')}><IconSnowflake />Đóng băng ví</button>}
          {w.status === 'FROZEN' && <button className="btn" onClick={() => open('unfreeze')}><IconUnlock />Mở đóng băng</button>}
        </>}
      />

      <div className="grid gap-6 lg:grid-cols-5">
        <section className="rounded-md border border-line bg-surface p-6 lg:col-span-2">
          <p className="text-small text-fg-3">Số dư hiện tại</p>
          <p className={`figures mt-3 text-figure-xl font-semibold ${negative ? 'text-fg-2' : ''}`}>{formatMoney(w.balance, w.currency)}</p>
          <p className="mt-2 text-small text-fg-3">Cập nhật {formatDateTime(w.updatedAt)}</p>
          <div className="mt-6 flex items-center gap-2 text-body text-fg-2">
            {system ? <IconBuilding className="size-5 text-fg-2" /> : <IconUsers className="size-5 text-fg-2" />}
            {system ? 'Ví hệ thống được phép âm và không đóng băng được.' : 'Ví người dùng không bao giờ âm (CHECK trong cơ sở dữ liệu).'}
          </div>
        </section>
        <Card title="Thông tin ví" className="lg:col-span-3">
          <DetailList>
            <DetailRow label="Mã ví"><IdChip id={w.walletId} /></DetailRow>
            <DetailRow label="Loại">{system ? <Badge value="SYSTEM" /> : <Badge value="USER" />}</DetailRow>
            {w.systemCode && <DetailRow label="Mã hệ thống"><span>{w.systemCode}</span></DetailRow>}
            <DetailRow label="Chủ ví">{w.userId ? <IdChip id={w.userId} to={`/users/${w.userId}`} /> : <span className="text-fg-3">Hệ thống</span>}</DetailRow>
            <DetailRow label="Loại tiền">{w.currency}</DetailRow>
            <DetailRow label="Trạng thái"><Badge value={w.status} /></DetailRow>
          </DetailList>
        </Card>
      </div>

      <Card title="Giao dịch của ví" flush
        description={w.systemCode === 'SYSTEM_FEE'
          ? 'Ví phí chỉ xuất hiện trong bút toán (dòng CREDIT thứ ba), không phải nguồn hay đích của giao dịch, nên danh sách này thường trống.'
          : 'Ví xuất hiện ở nguồn (bị ghi nợ) hoặc đích (được ghi có). Mới nhất ở trên.'}
        actions={<Link className="btn btn-sm" to={`/transactions?walletId=${w.walletId}`}><IconTransfer />Mở với bộ lọc</Link>}>
        <ErrorBox error={tx.error} />
        {tx.isPending ? <TableSkeleton cols={5} rows={5} /> : tx.data && (
          <>
            <div className="table-wrap">
              <table className="table table-hover">
                <thead><tr><th>Thời điểm</th><th>Loại</th><th>Chiều</th><th className="num">Số tiền</th><th>Trạng thái</th></tr></thead>
                <tbody>
                  {tx.data.items.map(t => {
                    const { out, amount, fee } = walletChange(t, w.walletId)
                    return (
                      <tr key={t.transactionId}>
                        <td className="figures whitespace-nowrap text-small text-fg-3"><Link className="link font-normal" to={`/transactions/${t.transactionId}`}>{formatDateTime(t.createdAt)}</Link></td>
                        <td><TxType type={t.type} /></td>
                        <td className={`text-label font-medium ${out ? 'text-debit' : 'text-credit'}`}>{out ? 'Nợ, tiền ra' : 'Có, tiền vào'}</td>
                        <td className="num">
                          <span className="font-semibold">{out ? '−' : '+'}{formatMoney(amount, t.currency)}</span>
                          {fee && <span className="block text-small text-fg-3">{out ? 'gồm phí' : 'gồm hoàn phí'} {formatMoney(fee, t.currency)}</span>}
                        </td>
                        <td><Badge value={t.status} /></td>
                      </tr>
                    )
                  })}
                  {tx.data.items.length === 0 && <EmptyRow colSpan={5} title="Ví chưa có giao dịch nào" />}
                </tbody>
              </table>
            </div>
            <Pagination page={tx.data.page} totalPages={tx.data.totalPages} totalElements={tx.data.totalElements} onChange={setPage} />
          </>
        )}
      </Card>

      <ConfirmDialog
        open={pending !== null}
        title={pending?.action === 'freeze' ? 'Đóng băng ví này?' : 'Mở đóng băng ví này?'}
        confirmLabel={pending?.action === 'freeze' ? 'Đóng băng ví' : 'Mở đóng băng ví'}
        danger={pending?.action === 'freeze'} icon={pending?.action === 'freeze' ? <IconSnowflake /> : <IconUnlock />}
        pending={setStatus.isPending} error={setStatus.error} onCancel={() => setPending(null)}
        onConfirm={() => pending && setStatus.mutate(
          { walletId: w.walletId, action: pending.action, reason, idempotencyKey: pending.key },
          { onSuccess: () => { toast('success', pending.action === 'freeze' ? 'Đã đóng băng ví' : 'Đã mở đóng băng ví'); setPending(null) } })}>
        {pending?.action === 'freeze'
          ? <p className="text-fg">Ví sẽ không gửi và không nhận tiền được cho tới khi mở đóng băng. Quản trị viên vẫn hoàn tiền ra khỏi ví này được.</p>
          : <p className="text-fg">Ví sẽ gửi và nhận tiền lại được.</p>}
        <ReasonField value={reason} onChange={setReason} locked={setStatus.isPending || setStatus.isError} />
      </ConfirmDialog>
    </div>
  )
}
