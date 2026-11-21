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
import { useTransactions } from '../transactions/api'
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
    lock: { title: 'Khóa tài khoản', confirm: 'Khóa', danger: true, icon: <IconLock />,
      body: <p>Khóa <b>{u.phone}</b> ({u.fullName})? Mọi refresh token bị thu hồi ngay; mọi thao tác ghi bị từ chối. Access token cũ chỉ còn xem được tối đa 15 phút.</p> },
    unlock: { title: 'Mở khóa tài khoản', confirm: 'Mở khóa', danger: false, icon: <IconUnlock />,
      body: <p>Cho phép <b>{u.phone}</b> ({u.fullName}) đăng nhập và giao dịch trở lại?</p> },
    freeze: { title: 'Đóng băng ví', confirm: 'Đóng băng', danger: true, icon: <IconSnowflake />,
      body: <p>Ví đóng băng không gửi và không nhận tiền được. Admin vẫn có thể hoàn tiền ra khỏi ví này.</p> },
    unfreeze: { title: 'Mở đóng băng ví', confirm: 'Mở đóng băng', danger: false, icon: <IconUnlock />,
      body: <p>Cho phép ví giao dịch trở lại?</p> },
    role: { title: 'Đổi vai trò', confirm: 'Đổi vai trò', danger: false, icon: <IconSwap />,
      body: action.kind === 'role' && (action.to === 'MERCHANT'
        ? <p>Cấp vai trò <b>Merchant</b> cho {u.fullName}: người này được đăng ký webhook để nhận sự kiện giao dịch có chữ ký.</p>
        : <p>Đưa {u.fullName} về <b>Người dùng</b>: endpoint webhook vẫn còn nhưng không nhận sự kiện mới; sự kiện đang xếp hàng bị bỏ.</p>) },
  }[action.kind]

  return (
    <div className="space-y-6">
      <PageHeader
        back={{ to: '/users', label: 'Danh sách người dùng' }}
        eyebrow={label(u.role)}
        title={<span className="flex flex-wrap items-center gap-3"><Avatar name={u.fullName} size="lg" />{u.fullName}<Badge value={u.status} /></span>}
        description={<span className="font-mono">{u.phone}</span>}
        actions={!isAdmin && u.userId !== me && <>
          {u.status === 'ACTIVE' && <button className="btn btn-danger" onClick={() => open({ kind: 'lock', key: newIdempotencyKey() })}><IconLock />Khóa tài khoản</button>}
          {u.status === 'LOCKED' && <button className="btn" onClick={() => open({ kind: 'unlock', key: newIdempotencyKey() })}><IconUnlock />Mở khóa</button>}
          <button className="btn" onClick={() => open({ kind: 'role', key: newIdempotencyKey(), to: u.role === 'MERCHANT' ? 'USER' : 'MERCHANT' })}>
            <IconSwap />{u.role === 'MERCHANT' ? 'Đưa về Người dùng' : 'Cấp vai trò Merchant'}
          </button>
        </>}
      />
      {isAdmin && (
        <p className="rounded-xl border border-violet-200 bg-violet-50 p-4 text-sm text-violet-900">
          Tài khoản quản trị: không khóa và không đổi vai trò được qua API. ADMIN chỉ được tạo từ cấu hình khởi động (docs/admin-bootstrap.md).
        </p>
      )}

      <div className="grid gap-6 lg:grid-cols-5">
        <section className="rounded-xl bg-ink-950 p-6 text-white shadow-card lg:col-span-2">
          <div className="flex items-center justify-between">
            <p className="text-[11px] uppercase tracking-[0.14em] text-white/50">Ví {wallet?.currency ?? 'VND'}</p>
            {wallet && <Badge value={wallet.status} />}
          </div>
          {!wallet ? <p className="mt-4 text-sm text-white/60">Tài khoản không có ví.</p> : (
            <>
              <p className="figures mt-4 text-4xl font-semibold tracking-tight">{formatMoney(wallet.balance, wallet.currency)}</p>
              <p className="mt-2 text-xs text-white/50">Cập nhật {formatDateTime(wallet.updatedAt)}</p>
              <div className="mt-6 flex flex-wrap gap-2">
                <Link className="btn btn-sm border-white/15 bg-white/10 text-white hover:border-white/25 hover:bg-white/15 hover:text-white" to={`/wallets/${wallet.walletId}`}><IconWallet />Chi tiết ví</Link>
                {wallet.status === 'ACTIVE' && <button className="btn btn-sm border-white/15 bg-white/10 text-white hover:border-white/25 hover:bg-white/15 hover:text-white" onClick={() => open({ kind: 'freeze', key: newIdempotencyKey() })}><IconSnowflake />Đóng băng</button>}
                {wallet.status === 'FROZEN' && <button className="btn btn-sm border-white/15 bg-white/10 text-white hover:border-white/25 hover:bg-white/15 hover:text-white" onClick={() => open({ kind: 'unfreeze', key: newIdempotencyKey() })}><IconUnlock />Mở đóng băng</button>}
              </div>
              <p className="mt-5 border-t border-white/10 pt-4 text-xs leading-relaxed text-white/55">
                Không có chức năng sửa số dư: mọi thay đổi phải đi qua bút toán (giao dịch hoặc hoàn tiền).
              </p>
            </>
          )}
        </section>

        <Card title="Tài khoản" className="lg:col-span-3">
          <DetailList>
            <DetailRow label="Vai trò"><Badge value={u.role} /></DetailRow>
            <DetailRow label="Email">{u.email ?? <span className="text-stone-400">—</span>}</DetailRow>
            <DetailRow label="PIN giao dịch">{pinSet ? 'Đã đặt' : <span className="font-medium text-amber-700">Chưa đặt: chưa giao dịch được</span>}</DetailRow>
            <DetailRow label="Ngày tạo">{formatDateTime(u.createdAt)}</DetailRow>
            <DetailRow label="User ID"><IdChip id={u.userId} /></DetailRow>
            {wallet && <DetailRow label="Mã ví"><IdChip id={wallet.walletId} to={`/wallets/${wallet.walletId}`} /></DetailRow>}
          </DetailList>
          <div className="mt-4 flex flex-wrap gap-2 border-t border-stone-100 pt-4">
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
          <ul className="divide-y divide-stone-100">
            {recent.data?.items.slice(0, 6).map(t => {
              const out = t.sourceWalletId === wallet.walletId
              return (
                <li key={t.transactionId}>
                  <Link to={`/transactions/${t.transactionId}`} className="flex items-center gap-3 px-5 py-3 hover:bg-brass-50/60">
                    <TxType type={t.type} compact />
                    <span className="min-w-0 flex-1">
                      <span className="block truncate text-sm font-medium text-stone-800">{t.description || label(t.type)}</span>
                      <span className="block text-xs text-stone-500">{formatDateTime(t.createdAt)} · {label(t.status)}</span>
                    </span>
                    <span className={`figures text-sm font-semibold ${out ? 'text-rose-700' : 'text-emerald-700'}`}>{out ? '−' : '+'}{formatMoney(t.amount, t.currency)}</span>
                    <IconArrowRight className="size-4 text-stone-300" />
                  </Link>
                </li>
              )
            })}
            {recent.isPending && Array.from({ length: 3 }, (_, i) => <li key={i} className="px-5 py-3.5"><Skeleton /></li>)}
            {recent.data?.items.length === 0 && <li className="px-5 py-10 text-center text-sm text-stone-500">Ví chưa có giao dịch nào.</li>}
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
