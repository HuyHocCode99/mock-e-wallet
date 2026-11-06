import { useState } from 'react'
import { Link, useParams } from 'react-router'
import { Badge, Card, ConfirmDialog, ErrorBox, ReasonField, Spinner } from '../../components/ui'
import { newIdempotencyKey } from '../../lib/apiClient'
import { formatDateTime, label } from '../../lib/format'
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

  return (
    <div className="space-y-4">
      <Link to="/users" className="text-sm text-indigo-700 hover:underline">← Danh sách người dùng</Link>
      <h1 className="text-2xl font-semibold">{u.fullName} <span className="font-mono text-lg text-slate-500">{u.phone}</span></h1>
      <div className="grid gap-4 md:grid-cols-2">
        <Card title="Tài khoản">
          <dl className="grid grid-cols-3 gap-y-1 text-sm">
            <dt className="text-slate-500">Trạng thái</dt><dd className="col-span-2"><Badge value={u.status} /></dd>
            <dt className="text-slate-500">Vai trò</dt><dd className="col-span-2">{label(u.role)}</dd>
            <dt className="text-slate-500">Email</dt><dd className="col-span-2">{u.email ?? '—'}</dd>
            <dt className="text-slate-500">Đã đặt PIN</dt><dd className="col-span-2">{pinSet ? 'Có' : 'Chưa'}</dd>
            <dt className="text-slate-500">Ngày tạo</dt><dd className="col-span-2">{formatDateTime(u.createdAt)}</dd>
            <dt className="text-slate-500">User ID</dt><dd className="col-span-2 font-mono text-xs">{u.userId}</dd>
          </dl>
          <p className="mt-2 text-xs text-slate-500">
            Khóa/mở khóa ở trang danh sách. <Link className="text-indigo-700 hover:underline" to={`/audit?targetId=${u.userId}`}>Nhật ký admin của tài khoản này</Link>
            {' · '}<Link className="text-indigo-700 hover:underline" to={`/schedules?userId=${u.userId}`}>Lịch chuyển tiền</Link>
          </p>
        </Card>
        <Card title="Ví VND">
          {!wallet ? <p className="text-sm text-slate-500">Tài khoản không có ví.</p> : (
            <>
              <p className="text-3xl font-semibold">{formatMoney(wallet.balance, wallet.currency)}</p>
              <p className="mt-1 text-sm"><Badge value={wallet.status} /> <span className="ml-2 font-mono text-xs text-slate-500">{wallet.walletId}</span></p>
              <div className="mt-3 flex gap-2">
                {wallet.status === 'ACTIVE' && <button className="btn btn-danger" onClick={() => { setWalletStatus.reset(); setReason(''); setPending({ action: 'freeze', key: newIdempotencyKey() }) }}>Đóng băng ví</button>}
                {wallet.status === 'FROZEN' && <button className="btn" onClick={() => { setWalletStatus.reset(); setReason(''); setPending({ action: 'unfreeze', key: newIdempotencyKey() }) }}>Mở đóng băng</button>}
                <Link className="btn" to={`/transactions?walletId=${wallet.walletId}`}>Xem giao dịch của ví</Link>
              </div>
              <p className="mt-2 text-xs text-slate-500">Admin không có chức năng sửa số dư: mọi thay đổi số dư phải đi qua bút toán (giao dịch hoặc hoàn tiền).</p>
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
