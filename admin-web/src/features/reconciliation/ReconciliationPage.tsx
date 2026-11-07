import { useQuery } from '@tanstack/react-query'
import { IconCheckCircle, IconRefresh, IconShieldCheck, IconXCircle } from '../../components/icons'
import { Card, ErrorBox, IdChip, PageHeader, Spinner } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { formatDateTime } from '../../lib/format'
import { formatMoney } from '../../lib/money'
import type { ReconciliationCheck, ReconciliationReport } from '../../lib/types'

/** The 6 checks of ReconciliationService, in its order, with what each one proves. */
const CHECKS: { check: ReconciliationCheck; title: string; detail: string }[] = [
  { check: 'WALLET_BALANCE_MISMATCH', title: '(a) Số dư từng ví = tổng sổ cái', detail: 'balance = SUM(CREDIT) − SUM(DEBIT) của chính ví đó' },
  { check: 'SYSTEM_UNBALANCED', title: '(b) Toàn sổ cái cân bằng', detail: 'Tổng Nợ = tổng Có trên mọi bút toán' },
  { check: 'TRANSACTION_UNBALANCED', title: '(c) Từng giao dịch cân bằng', detail: 'Mỗi giao dịch hoàn tất có Nợ = Có, không thiếu dòng' },
  { check: 'NEGATIVE_USER_BALANCE', title: '(d) Không ví người dùng nào âm', detail: 'Chỉ ví SYSTEM được phép âm' },
  { check: 'LAST_BALANCE_AFTER_MISMATCH', title: '(e) balance_after dòng cuối = số dư', detail: 'Dòng ledger mới nhất của ví khớp số dư hiện tại' },
  { check: 'TRANSACTION_TOTAL_MISMATCH', title: '(f) Tổng Nợ = số tiền + phí', detail: 'Người gửi bị trừ đúng amount + fee_amount' },
]

export function ReconciliationPage() {
  const report = useQuery({
    queryKey: ['admin', 'reconciliation'],
    queryFn: () => api<ReconciliationReport>('/api/v1/admin/reconciliation'),
    staleTime: 0,
  })
  const r = report.data
  const issuesOf = (c: ReconciliationCheck) => r?.issues.filter(i => i.check === c) ?? []

  return (
    <div className="space-y-6">
      <PageHeader title="Đối soát sổ cái"
        description="Sáu kiểm tra chạy trong MỘT snapshot REPEATABLE READ (chỉ đọc, không khóa), nên giao dịch đang diễn ra không tạo cảnh báo giả. Job tự chạy lúc 02:30 mỗi đêm."
        actions={
          <button className="btn btn-primary" onClick={() => report.refetch()} disabled={report.isFetching}>
            <IconRefresh className={report.isFetching ? 'animate-spin' : ''} />{report.isFetching ? 'Đang chạy…' : 'Chạy lại đối soát'}
          </button>
        } />
      <ErrorBox error={report.error} />
      {report.isPending && <Spinner text="Đang đối soát toàn bộ sổ cái…" />}
      {r && (
        <>
          <div className={`flex items-center gap-4 rounded-2xl p-6 text-white shadow-card ${r.ok ? 'bg-gradient-to-r from-emerald-600 to-emerald-500' : 'bg-gradient-to-r from-rose-600 to-rose-500'}`}>
            <span className="grid size-12 shrink-0 place-items-center rounded-full bg-white/20">
              {r.ok ? <IconShieldCheck className="size-7" /> : <IconXCircle className="size-7" />}
            </span>
            <div>
              <p className="text-xl font-semibold">{r.ok ? 'Sổ cái khớp: không có điểm lệch' : `Phát hiện ${r.issues.length} điểm lệch`}</p>
              <p className="mt-0.5 text-sm text-white/85">
                Snapshot {formatDateTime(r.snapshotAt)} · isolation “{r.isolationLevel}” · {r.walletsChecked.toLocaleString('vi-VN')} ví ·{' '}
                {r.transactionsChecked.toLocaleString('vi-VN')} giao dịch · {r.ledgerEntriesChecked.toLocaleString('vi-VN')} dòng ledger
              </p>
            </div>
          </div>

          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
            {CHECKS.map(c => {
              const n = issuesOf(c.check).length
              return (
                <div key={c.check} className={`flex gap-3 rounded-xl border bg-white p-4 shadow-card ${n === 0 ? 'border-slate-200' : 'border-rose-300'}`}>
                  {n === 0 ? <IconCheckCircle className="size-6 shrink-0 text-emerald-600" /> : <IconXCircle className="size-6 shrink-0 text-rose-600" />}
                  <div className="min-w-0">
                    <p className="text-sm font-semibold text-slate-900">{c.title}</p>
                    <p className="mt-0.5 text-xs text-slate-500">{c.detail}</p>
                    <p className={`mt-1.5 text-xs font-medium ${n === 0 ? 'text-emerald-700' : 'text-rose-700'}`}>{n === 0 ? 'Đạt' : `${n} điểm lệch`}</p>
                  </div>
                </div>
              )
            })}
          </div>

          {!r.ok && (
            <Card title="Chi tiết điểm lệch" flush>
              <div className="table-wrap">
                <table className="table">
                  <thead><tr><th>Kiểm tra</th><th>Đối tượng</th><th className="num">Kỳ vọng</th><th className="num">Thực tế</th><th>Ghi chú</th></tr></thead>
                  <tbody>
                    {r.issues.map((i, idx) => (
                      <tr key={idx}>
                        <td className="font-medium">{CHECKS.find(c => c.check === i.check)?.title ?? i.check}</td>
                        <td>{i.subjectId ? <IdChip id={i.subjectId} /> : 'toàn hệ thống'}</td>
                        <td className="num">{i.expected ? formatMoney(i.expected) : '—'}</td>
                        <td className="num text-rose-700">{i.actual ? formatMoney(i.actual) : '—'}</td>
                        <td className="text-slate-600">{i.detail}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </Card>
          )}
        </>
      )}
    </div>
  )
}
