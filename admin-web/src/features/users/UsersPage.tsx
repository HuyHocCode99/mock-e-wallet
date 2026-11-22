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
      <PageHeader title="Người dùng" description="Tìm theo đầu số điện thoại. Mở hồ sơ để xem ví, đổi vai trò hoặc đóng băng ví. Tài khoản quản trị không khóa được qua API." />
      <FilterBar onSubmit={search}>
        <Field label="Số điện thoại (tiền tố)" htmlFor="q-phone" className="w-full sm:w-64">
          <div className="relative">
            <IconSearch className="pointer-events-none absolute left-2.5 top-1/2 size-4 -translate-y-1/2 text-fg-3" />
            <input id="q-phone" className="input pl-8" value={phone} onChange={e => setPhone(e.target.value)} placeholder="Ví dụ 0912" />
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
                <thead><tr><th>Người dùng</th><th>Vai trò</th><th>Trạng thái</th><th className="hidden md:table-cell">Ngày tạo</th><th className="text-right">Thao tác</th></tr></thead>
                <tbody>
                  {users.data.items.map(u => (
                    <tr key={u.userId}>
                      <td>
                        <Link to={`/users/${u.userId}`} className="group flex items-center gap-3">
                          <Avatar name={u.fullName} />
                          <span className="min-w-0">
                            <span className="block truncate font-medium text-fg group-hover:text-accent">{u.fullName}</span>
                            <span className="figures block text-small text-fg-3">{u.phone}</span>
                          </span>
                        </Link>
                      </td>
                      <td><Badge value={u.role} /></td>
                      <td><Badge value={u.status} /></td>
                      <td className="figures hidden whitespace-nowrap text-fg-2 md:table-cell">{formatDateTime(u.createdAt)}</td>
                      <td className="text-right">
                        {u.status === 'ACTIVE' && u.userId !== me && u.role !== 'ADMIN' &&
                          <button className="btn btn-sm btn-danger-outline" onClick={() => open(u, 'lock')} aria-label={`Khóa tài khoản ${u.phone}`}><IconLock />Khóa</button>}
                        {u.status === 'LOCKED' && <button className="btn btn-sm" onClick={() => open(u, 'unlock')} aria-label={`Mở khóa tài khoản ${u.phone}`}><IconUnlock />Mở khóa</button>}
                      </td>
                    </tr>
                  ))}
                  {users.data.items.length === 0 && <EmptyRow colSpan={5} title="Không có người dùng khớp bộ lọc" hint="Kiểm tra lại đầu số hoặc chọn trạng thái Tất cả rồi tìm lại." />}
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
        title={pending?.action === 'lock' ? 'Khóa tài khoản này?' : 'Mở khóa tài khoản này?'}
        confirmLabel={pending?.action === 'lock' ? 'Khóa tài khoản' : 'Mở khóa tài khoản'}
        danger={pending?.action === 'lock'}
        pending={setUserStatus.isPending}
        error={setUserStatus.error}
        onCancel={() => setPending(null)}
        onConfirm={() => pending && setUserStatus.mutate(
          { userId: pending.user.userId, action: pending.action, reason, idempotencyKey: pending.key },
          { onSuccess: () => { toast('success', pending.action === 'lock' ? 'Đã khóa tài khoản' : 'Đã mở khóa tài khoản', pending.user.phone); setPending(null) } })}>
        {pending && (pending.action === 'lock'
          ? <p className="text-fg"><b>{pending.user.fullName}</b> (<span className="figures">{pending.user.phone}</span>) sẽ không đăng nhập được nữa và mọi thao tác chuyển tiền bị từ chối ngay. Phiên đang mở chỉ còn xem được tối đa 15 phút. Mở khóa lại được bất cứ lúc nào.</p>
          : <p className="text-fg"><b>{pending.user.fullName}</b> (<span className="figures">{pending.user.phone}</span>) sẽ đăng nhập và giao dịch lại được.</p>)}
        <ReasonField value={reason} onChange={setReason} locked={setUserStatus.isPending || setUserStatus.isError} />
      </ConfirmDialog>
    </div>
  )
}
