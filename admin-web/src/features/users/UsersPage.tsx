import { useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { IconLock, IconSearch, IconUnlock } from '../../components/icons'
import { Avatar, Badge, Card, ConfirmDialog, EmptyRow, ErrorBox, Field, FilterBar, PageHeader, Pagination, ReasonField, TableSkeleton } from '../../components/ui'
import { toast } from '../../components/toast'
import { newIdempotencyKey } from '../../lib/apiClient'
import { currentClaims } from '../../lib/auth'
import { formatDateTime } from '../../lib/format'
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
    <div>
      <PageHeader eyebrow="Vận hành" title="Người dùng" description="Tìm theo số điện thoại (tiền tố), mở hồ sơ để xem ví, đổi vai trò, đóng băng ví. Tài khoản ADMIN không khóa được qua API." />
      <FilterBar onSubmit={search}>
        <Field label="Số điện thoại (tiền tố)" htmlFor="q-phone" className="w-full sm:w-64">
          <div className="relative">
            <IconSearch className="pointer-events-none absolute left-2.5 top-1/2 size-4 -translate-y-1/2 text-stone-400" />
            <input id="q-phone" className="input pl-8" value={phone} onChange={e => setPhone(e.target.value)} placeholder="09…" />
          </div>
        </Field>
        <Field label="Trạng thái" htmlFor="q-status">
          <select id="q-status" className="input" value={status} onChange={e => setStatus(e.target.value as UserStatus | '')}>
            <option value="">Tất cả</option><option value="ACTIVE">Hoạt động</option><option value="LOCKED">Đã khóa</option><option value="CLOSED">Đã đóng</option>
          </select>
        </Field>
        <button className="btn btn-primary" type="submit"><IconSearch />Tìm</button>
      </FilterBar>

      <ErrorBox error={users.error} />
      <Card flush>
        {users.isPending ? <TableSkeleton cols={5} /> : users.data && (
          <>
            <div className="table-wrap">
              <table className="table table-hover">
                <thead><tr><th>Người dùng</th><th>Vai trò</th><th>Trạng thái</th><th>Ngày tạo</th><th className="text-right">Thao tác</th></tr></thead>
                <tbody>
                  {users.data.items.map(u => (
                    <tr key={u.userId}>
                      <td>
                        <Link to={`/users/${u.userId}`} className="group flex items-center gap-3">
                          <Avatar name={u.fullName} />
                          <span className="min-w-0">
                            <span className="block truncate font-medium text-stone-900 group-hover:text-brand-700">{u.fullName}</span>
                            <span className="block font-mono text-xs text-stone-500">{u.phone}</span>
                          </span>
                        </Link>
                      </td>
                      <td><Badge value={u.role} /></td>
                      <td><Badge value={u.status} /></td>
                      <td className="whitespace-nowrap text-stone-500">{formatDateTime(u.createdAt)}</td>
                      <td className="text-right">
                        {u.status === 'ACTIVE' && u.userId !== me && u.role !== 'ADMIN' &&
                          <button className="btn btn-sm" onClick={() => open(u, 'lock')}><IconLock />Khóa</button>}
                        {u.status === 'LOCKED' && <button className="btn btn-sm" onClick={() => open(u, 'unlock')}><IconUnlock />Mở khóa</button>}
                      </td>
                    </tr>
                  ))}
                  {users.data.items.length === 0 && <EmptyRow colSpan={5} title="Không có người dùng phù hợp" hint="Thử bỏ bớt điều kiện lọc." />}
                </tbody>
              </table>
            </div>
            <Pagination page={users.data.page} totalPages={users.data.totalPages} totalElements={users.data.totalElements}
              onChange={p => { const next = new URLSearchParams(params); next.set('page', String(p)); setParams(next) }} />
          </>
        )}
      </Card>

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
          { onSuccess: () => { toast('success', pending.action === 'lock' ? 'Đã khóa tài khoản' : 'Đã mở khóa tài khoản', pending.user.phone); setPending(null) } })}>
        {pending && (pending.action === 'lock'
          ? <p>Khóa <b>{pending.user.phone}</b> ({pending.user.fullName})? Người này không đăng nhập được nữa; mọi giao dịch ghi bị từ chối ngay (token cũ chỉ còn xem được tối đa 15 phút).</p>
          : <p>Mở khóa <b>{pending.user.phone}</b> ({pending.user.fullName})?</p>)}
        <ReasonField value={reason} onChange={setReason} locked={setUserStatus.isPending || setUserStatus.isError} />
      </ConfirmDialog>
    </div>
  )
}
