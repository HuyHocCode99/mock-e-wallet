import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { IconCalendar, IconClipboard, IconSnowflake, IconTransfer, IconUnlock } from '../../components/icons'
import { Avatar, Badge, Card, ConfirmDialog, DetailList, DetailRow, ErrorBox, IdChip, PageHeader, ReasonField, Spinner } from '../../components/ui'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime } from '../../lib/format'
import { formatMoney } from '../../lib/money'
import { useSetWalletStatus, useUser } from './api'

export function UserDetailPage() {
  const { id = '' } = useParams()
  const user = useUser(id)
  const setWalletStatus = useSetWalletStatus()
  const [pending, setPending] = useState<{ action: 'freeze' | 'unfreeze'; key: string } | null>(null)
  const [reason, setReason] = useState('')

  if (user.isPending) return <Spinner />
  if (user.error) return <ErrorBox error={user.error} />
  const { user: u, wallet, pinSet } = user.data

  const openWallet = (action: 'freeze' | 'unfreeze') => { setWalletStatus.reset(); setReason(''); setPending({ action, key: newIdempotencyKey() }) }

  return (
    <div>
      <PageHeader
        back={{ to: '/users', label: 'Danh sách người dùng' }}
        title={<span className="flex flex-wrap items-center gap-3"><Avatar name={u.fullName} />{u.fullName}<Badge value={u.status} /></span>}
        description={<span className="font-mono">{u.phone}</span>}
        actions={<>
          <Link className="btn" to={`/audit?targetId=${u.userId}`}><IconClipboard />Nhật ký</Link>
          <Link className="btn" to={`/schedules?userId=${u.userId}`}><IconCalendar />Lịch chuyển</Link>
        </>}
      />
      <div className="grid gap-6 lg:grid-cols-2">
        <Card title="Tài khoản" description="Khóa / mở khóa ở trang danh sách người dùng.">
          <DetailList>
            <DetailRow label="Vai trò"><Badge value={u.role} /></DetailRow>
            <DetailRow label="Email">{u.email ?? <span className="text-slate-400">—</span>}</DetailRow>
            <DetailRow label="PIN giao dịch">{pinSet ? 'Đã đặt' : <span className="text-amber-700">Chưa đặt</span>}</DetailRow>
            <DetailRow label="Ngày tạo">{formatDateTime(u.createdAt)}</DetailRow>
            <DetailRow label="User ID"><IdChip id={u.userId} /></DetailRow>
          </DetailList>
        </Card>
        <Card title="Ví VND" actions={wallet && <Badge value={wallet.status} />}>
          {!wallet ? <p className="text-sm text-slate-500">Tài khoản không có ví.</p> : (
            <>
              <p className="text-xs font-medium uppercase tracking-wide text-slate-500">Số dư</p>
              <p className="mt-1 text-4xl font-semibold tracking-tight text-slate-900">{formatMoney(wallet.balance, wallet.currency)}</p>
              <p className="mt-2 text-xs text-slate-500">Mã ví <IdChip id={wallet.walletId} /></p>
              <div className="mt-5 flex flex-wrap gap-2">
                {wallet.status === 'ACTIVE' && <button className="btn btn-danger" onClick={() => openWallet('freeze')}><IconSnowflake />Đóng băng ví</button>}
                {wallet.status === 'FROZEN' && <button className="btn" onClick={() => openWallet('unfreeze')}><IconUnlock />Mở đóng băng</button>}
                <Link className="btn" to={`/transactions?walletId=${wallet.walletId}`}><IconTransfer />Giao dịch của ví</Link>
              </div>
              <p className="mt-4 rounded-lg bg-slate-50 p-3 text-xs text-slate-500">
                Admin không có chức năng sửa số dư: mọi thay đổi số dư phải đi qua bút toán (giao dịch hoặc hoàn tiền).
              </p>
            </>
          )}
        </Card>
      </div>

      <ConfirmDialog
        open={pending !== null && wallet !== null}
        title={pending?.action === 'freeze' ? 'Đóng băng ví' : 'Mở đóng băng ví'}
        confirmLabel={pending?.action === 'freeze' ? 'Đóng băng' : 'Mở đóng băng'}
        danger={pending?.action === 'freeze'}
        pending={setWalletStatus.isPending}
        error={setWalletStatus.error}
        onCancel={() => setPending(null)}
        onConfirm={() => pending && wallet && setWalletStatus.mutate(
          { walletId: wallet.walletId, action: pending.action, reason, idempotencyKey: pending.key },
          { onSuccess: () => setPending(null) })}>
        {pending?.action === 'freeze'
          ? <p>Ví đóng băng sẽ không gửi và không nhận tiền được (kể cả giao dịch đang chờ ngay sau đó). Admin vẫn có thể hoàn tiền ra khỏi ví này.</p>
          : <p>Cho phép ví giao dịch trở lại?</p>}
        <ReasonField value={reason} onChange={setReason} locked={setWalletStatus.isPending || setWalletStatus.isError} />
      </ConfirmDialog>
    </div>
  )
}
