import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { Badge, ConfirmDialog, ErrorBox, Pagination, ReasonField, Spinner } from '../../components/ui'
import { newIdempotencyKey } from '../../lib/apiClient'
import { currentClaims } from '../../lib/auth'
import { formatDateTime, label } from '../../lib/format'
import type { AdminUserView, UserStatus } from '../../lib/types'
import { useSetUserStatus, useUsers } from './api'

interface Pending { user: AdminUserView; action: 'lock' | 'unlock'; key: string }

export function UsersPage() {
  // Filters live in the URL: shareable, survive F5, Back button works.
  const [params, setParams] = useSearchParams()
  const filters = { phone: params.get('phone') ?? '', status: (params.get('status') ?? '') as UserStatus | '', page: Number(params.get('page') ?? 0) }
  const [phone, setPhone] = useState(filters.phone)
  const [status, setStatus] = useState(filters.status)
  const users = useUsers(filters)
  const setUserStatus = useSetUserStatus()
  const [pending, setPending] = useState<Pending | null>(null)
  const [reason, setReason] = useState('')
  const me = currentClaims()?.sub

  function search(e: FormEvent) {
    e.preventDefault()
    setParams(Object.fromEntries(Object.entries({ phone: phone.trim(), status }).filter(([, v]) => v)))
  }

  function open(user: AdminUserView, action: 'lock' | 'unlock') {
    setUserStatus.reset()
    setReason('')
    setPending({ user, action, key: newIdempotencyKey() }) // one key per user action, reused if retried
  }


  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Người dùng</h1>
      <form onSubmit={search} className="flex flex-wrap items-end gap-2">
        <div><label className="field-label" htmlFor="q-phone">Số điện thoại (tiền tố)</label><input id="q-phone" className="input" value={phone} onChange={e => setPhone(e.target.value)} placeholder="09…" /></div>
        <div>
          <label className="field-label" htmlFor="q-status">Trạng thái</label>
          <select id="q-status" className="input" value={status} onChange={e => setStatus(e.target.value as UserStatus | '')}>
            <option value="">Tất cả</option><option value="ACTIVE">Hoạt động</option><option value="LOCKED">Đã khóa</option><option value="CLOSED">Đã đóng</option>
          </select>
        </div>
        <button className="btn btn-primary" type="submit">Tìm</button>
      </form>

      <ErrorBox error={users.error} />
      {users.isPending ? <Spinner /> : users.data && (
        <div className="rounded-lg border border-slate-200 bg-white p-3">
          <table className="table">
            <thead><tr><th>Số điện thoại</th><th>Họ tên</th><th>Vai trò</th><th>Trạng thái</th><th>Ngày tạo</th><th /></tr></thead>
            <tbody>
              {users.data.items.map(u => (
                <tr key={u.userId}>
                  <td><Link className="font-mono text-indigo-700 hover:underline" to={`/users/${u.userId}`}>{u.phone}</Link></td>
                  <td>{u.fullName}</td><td>{label(u.role)}</td><td><Badge value={u.status} /></td>
                  <td className="text-slate-500">{formatDateTime(u.createdAt)}</td>
                  <td className="text-right">
                    {u.status === 'ACTIVE' && u.userId !== me && u.role !== 'ADMIN' && <button className="btn" onClick={() => open(u, 'lock')}>Khóa</button>}
                    {u.status === 'LOCKED' && <button className="btn" onClick={() => open(u, 'unlock')}>Mở khóa</button>}
                  </td>
                </tr>
              ))}
              {users.data.items.length === 0 && <tr><td colSpan={6} className="text-slate-500">Không có kết quả.</td></tr>}
            </tbody>
          </table>
          <Pagination page={users.data.page} totalPages={users.data.totalPages} totalElements={users.data.totalElements}
            onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
        </div>
      )}

      <ConfirmDialog
        open={pending !== null}
        title={pending?.action === 'lock' ? 'Khóa tài khoản' : 'Mở khóa tài khoản'}
        confirmLabel={pending?.action === 'lock' ? 'Khóa' : 'Mở khóa'}
        danger={pending?.action === 'lock'}
        pending={setUserStatus.isPending}
        error={setUserStatus.error}
        onCancel={() => setPending(null)}
        onConfirm={() => pending && setUserStatus.mutate(
          { userId: pending.user.userId, action: pending.action, reason, idempotencyKey: pending.key },
          { onSuccess: () => setPending(null) })}>
        {pending && (pending.action === 'lock'
          ? <p>Khóa <b>{pending.user.phone}</b> ({pending.user.fullName})? Người này không đăng nhập được nữa; mọi giao dịch ghi bị từ chối ngay (token cũ chỉ còn xem được tối đa 15 phút).</p>
          : <p>Mở khóa <b>{pending.user.phone}</b> ({pending.user.fullName})?</p>)}
        <ReasonField value={reason} onChange={setReason} locked={setUserStatus.isPending || setUserStatus.isError} />
      </ConfirmDialog>
    </div>
  )
}
