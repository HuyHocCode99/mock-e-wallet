import { useState } from 'react'
import { Link, useParams } from 'react-router'
import {
  IconArrowRight, IconCalendar, IconClipboard, IconLock, IconSliders, IconSnowflake, IconSwap, IconTransfer, IconUnlock, IconWallet,
} from '../../components/icons'
import {
  Avatar, Badge, Card, ConfirmDialog, DetailList, DetailRow, ErrorBox, IdChip, PageHeader, ReasonField, Skeleton, Spinner, TxType,
} from '../../components/ui'
import { toast } from '../../components/toast'
import { newIdempotencyKey } from '../../lib/apiClient'
import { currentClaims } from '../../lib/auth'
import { formatDateTime, label } from '../../lib/format'
import { formatMoney } from '../../lib/money'
import { useTransactions, walletChange } from '../transactions/api'
import { useChangeRole, useSetUserStatus, useSetWalletStatus, useUser } from './api'

type Action =
  | { kind: 'lock' | 'unlock'; key: string }
  | { kind: 'freeze' | 'unfreeze'; key: string }
  | { kind: 'role'; key: string; to: 'USER' | 'MERCHANT' }

export function UserDetailPage() {
  const { id = '' } = useParams()
  const user = useUser(id)
  const walletId = user.data?.wallet?.walletId
  const recent = useTransactions({ walletId, page: 0 }, walletId !== undefined)
  const setUserStatus = useSetUserStatus()
  const setWalletStatus = useSetWalletStatus()
  const changeRole = useChangeRole()
  const [action, setAction] = useState<Action | null>(null)
  const [reason, setReason] = useState('')
  const me = currentClaims()?.sub

  if (user.isPending) return <Spinner />
  if (user.error) return <ErrorBox error={user.error} />
  const { user: u, wallet, pinSet } = user.data
  const isAdmin = u.role === 'ADMIN'

  function open(a: Action) {
    setUserStatus.reset(); setWalletStatus.reset(); changeRole.reset(); setReason('')
    setAction(a) // one idempotency key per opened dialog, reused if the request is retried
  }

  const mutation = action?.kind === 'role' ? changeRole : action?.kind === 'freeze' || action?.kind === 'unfreeze' ? setWalletStatus : setUserStatus
  const done = (msg: string) => () => { toast('success', msg); setAction(null) }

  function confirm() {
    if (!action) return
    if (action.kind === 'role') {
      changeRole.mutate({ userId: u.userId, role: action.to, reason, idempotencyKey: action.key }, { onSuccess: done(`Đã đổi vai trò thành ${label(action.to)}`) })
    } else if (action.kind === 'freeze' || action.kind === 'unfreeze') {
      if (!wallet) return
      setWalletStatus.mutate({ walletId: wallet.walletId, action: action.kind, reason, idempotencyKey: action.key },
        { onSuccess: done(action.kind === 'freeze' ? 'Đã đóng băng ví' : 'Đã mở đóng băng ví') })
    } else {
      setUserStatus.mutate({ userId: u.userId, action: action.kind, reason, idempotencyKey: action.key },
        { onSuccess: done(action.kind === 'lock' ? 'Đã khóa tài khoản' : 'Đã mở khóa tài khoản') })
    }
  }

  const dialog = !action ? null : {
    lock: { title: 'Khóa tài khoản này?', confirm: 'Khóa tài khoản', danger: true, icon: <IconLock />,
      body: <p className="text-fg"><b>{u.fullName}</b> (<span className="figures">{u.phone}</span>) bị đăng xuất khỏi mọi thiết bị và mọi thao tác chuyển tiền bị từ chối ngay. Phiên đang mở chỉ còn xem được tối đa 15 phút. Mở khóa lại được bất cứ lúc nào.</p> },
    unlock: { title: 'Mở khóa tài khoản này?', confirm: 'Mở khóa tài khoản', danger: false, icon: <IconUnlock />,
      body: <p className="text-fg"><b>{u.fullName}</b> (<span className="figures">{u.phone}</span>) sẽ đăng nhập và giao dịch lại được.</p> },
    freeze: { title: 'Đóng băng ví này?', confirm: 'Đóng băng ví', danger: true, icon: <IconSnowflake />,
      body: <p className="text-fg">Ví sẽ không gửi và không nhận tiền được cho tới khi mở đóng băng. Quản trị viên vẫn hoàn tiền ra khỏi ví này được.</p> },
    unfreeze: { title: 'Mở đóng băng ví này?', confirm: 'Mở đóng băng ví', danger: false, icon: <IconUnlock />,
      body: <p className="text-fg">Ví sẽ gửi và nhận tiền lại được.</p> },
    role: { title: 'Đổi vai trò người dùng?', confirm: 'Đổi vai trò', danger: false, icon: <IconSwap />,
      body: action.kind === 'role' && (action.to === 'MERCHANT'
        ? <p>Cấp vai trò <b>Merchant</b> cho {u.fullName}: người này được đăng ký webhook để nhận sự kiện giao dịch có chữ ký.</p>
        : <p>Đưa {u.fullName} về <b>Người dùng</b>: endpoint webhook vẫn còn nhưng không nhận sự kiện mới; sự kiện đang xếp hàng bị bỏ.</p>) },
  }[action.kind]

  return (
    <div className="space-y-6">
      <PageHeader
        back={{ to: '/users', label: 'Danh sách người dùng' }}
        title={<span className="flex flex-wrap items-center gap-3"><Avatar name={u.fullName} size="lg" />{u.fullName}<Badge value={u.status} /></span>}
        description={<span className="figures">{u.phone}</span>}
        actions={!isAdmin && u.userId !== me && <>
          {u.status === 'ACTIVE' && <button className="btn btn-danger-outline" onClick={() => open({ kind: 'lock', key: newIdempotencyKey() })}><IconLock />Khóa tài khoản</button>}
          {u.status === 'LOCKED' && <button className="btn" onClick={() => open({ kind: 'unlock', key: newIdempotencyKey() })}><IconUnlock />Mở khóa</button>}
          <button className="btn" onClick={() => open({ kind: 'role', key: newIdempotencyKey(), to: u.role === 'MERCHANT' ? 'USER' : 'MERCHANT' })}>
            <IconSwap />{u.role === 'MERCHANT' ? 'Đưa về Người dùng' : 'Cấp vai trò Merchant'}
          </button>
        </>}
      />
      {isAdmin && (
        <p className="rounded-sm border border-accent/40 bg-accent-soft p-4 text-body text-fg">
          Tài khoản quản trị: không khóa và không đổi vai trò được qua API. ADMIN chỉ được tạo từ cấu hình khởi động (docs/admin-bootstrap.md).
        </p>
      )}

      <div className="grid gap-6 lg:grid-cols-5">
        <section className="rounded-md border border-line bg-surface p-6 lg:col-span-2">
          <div className="flex items-center justify-between">
            <p className="text-small text-fg-3">Ví {wallet?.currency ?? 'VND'}</p>
            {wallet && <Badge value={wallet.status} />}
          </div>
          {!wallet ? <p className="mt-4 text-body text-fg-2">Tài khoản không có ví.</p> : (
            <>
              <p className="figures mt-4 text-figure-xl font-semibold">{formatMoney(wallet.balance, wallet.currency)}</p>
              <p className="mt-2 text-small text-fg-3">Cập nhật {formatDateTime(wallet.updatedAt)}</p>
              <div className="mt-6 flex flex-wrap gap-2">
                <Link className="btn btn-sm" to={`/wallets/${wallet.walletId}`}><IconWallet />Chi tiết ví</Link>
                {wallet.status === 'ACTIVE' && <button className="btn btn-sm" onClick={() => open({ kind: 'freeze', key: newIdempotencyKey() })}><IconSnowflake />Đóng băng</button>}
                {wallet.status === 'FROZEN' && <button className="btn btn-sm" onClick={() => open({ kind: 'unfreeze', key: newIdempotencyKey() })}><IconUnlock />Mở đóng băng</button>}
              </div>
              <p className="mt-5 border-t border-line pt-4 text-small text-fg-2">
                Không có chức năng sửa số dư: mọi thay đổi phải đi qua bút toán (giao dịch hoặc hoàn tiền).
              </p>
            </>
          )}
        </section>

        <Card title="Tài khoản" className="lg:col-span-3">
          <DetailList>
            <DetailRow label="Vai trò"><Badge value={u.role} /></DetailRow>
            <DetailRow label="Email">{u.email ?? <span className="text-fg-3">—</span>}</DetailRow>
            <DetailRow label="PIN giao dịch">{pinSet ? 'Đã đặt' : <span className="font-medium text-warn">Chưa đặt: chưa giao dịch được</span>}</DetailRow>
            <DetailRow label="Ngày tạo">{formatDateTime(u.createdAt)}</DetailRow>
            <DetailRow label="User ID"><IdChip id={u.userId} /></DetailRow>
            {wallet && <DetailRow label="Mã ví"><IdChip id={wallet.walletId} to={`/wallets/${wallet.walletId}`} /></DetailRow>}
          </DetailList>
          <div className="mt-4 flex flex-wrap gap-2 border-t border-line pt-4">
            <Link className="btn btn-sm" to={`/schedules?userId=${u.userId}`}><IconCalendar />Lịch chuyển tiền</Link>
            <Link className="btn btn-sm" to={`/rules?userId=${u.userId}`}><IconSliders />Hạn mức riêng</Link>
            <Link className="btn btn-sm" to={`/audit?targetId=${u.userId}`}><IconClipboard />Nhật ký admin</Link>
          </div>
        </Card>
      </div>

      {wallet && (
        <Card title="Giao dịch gần đây của ví" flush
          actions={<Link className="btn btn-sm" to={`/transactions?walletId=${wallet.walletId}`}><IconTransfer />Tất cả giao dịch</Link>}>
          <ErrorBox error={recent.error} />
          <ul className="divide-y divide-line">
            {recent.data?.items.slice(0, 6).map(t => {
              const { out, amount, fee } = walletChange(t, wallet.walletId)
              return (
                <li key={t.transactionId}>
                  <Link to={`/transactions/${t.transactionId}`} className="flex items-center gap-3 px-5 py-3 hover:bg-raised/60">
                    <TxType type={t.type} compact />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-body font-medium text-fg">{t.description || label(t.type)}</span>
                      <span className="figures block text-small text-fg-3">{formatDateTime(t.createdAt)}, {label(t.status).toLowerCase()}</span>
                    </span>
                    <span className="text-right">
                      <span className={`figures block text-body font-semibold ${out ? 'text-danger' : 'text-ok'}`}>{out ? '−' : '+'}{formatMoney(amount, t.currency)}</span>
                      {fee && <span className="figures block text-small text-fg-3">{out ? 'gồm phí' : 'gồm hoàn phí'} {formatMoney(fee, t.currency)}</span>}
                    </span>
                    <IconArrowRight className="size-4 text-fg-3" />
                  </Link>
                </li>
              )
            })}
            {recent.isPending && Array.from({ length: 3 }, (_, i) => <li key={i} className="px-5 py-3.5"><Skeleton /></li>)}
            {recent.data?.items.length === 0 && <li className="px-5 py-10 text-center text-body text-fg-3">Ví chưa có giao dịch nào.</li>}
          </ul>
        </Card>
      )}

      <ConfirmDialog open={dialog !== null} title={dialog?.title ?? ''} confirmLabel={dialog?.confirm ?? ''} danger={dialog?.danger}
        icon={dialog?.icon} pending={mutation.isPending} error={mutation.error} onCancel={() => setAction(null)} onConfirm={confirm}>
        {dialog?.body}
        <ReasonField value={reason} onChange={setReason} locked={mutation.isPending || mutation.isError} />
      </ConfirmDialog>
    </div>
  )
}
