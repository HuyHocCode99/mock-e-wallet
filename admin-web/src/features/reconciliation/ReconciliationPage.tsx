import { useQuery } from '@tanstack/react-query'
import { BalanceScale } from '../../components/BalanceScale'
import { IconCheckCircle, IconRefresh, IconXCircle } from '../../components/icons'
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
        description="Sáu kiểm tra đọc cùng một thời điểm của cơ sở dữ liệu (snapshot chỉ đọc, không khóa), nên giao dịch đang chạy không gây cảnh báo giả. Hệ thống tự đối soát lúc 02:30 mỗi đêm."
        actions={
          <button className="btn btn-primary" onClick={() => void report.refetch()} disabled={report.isFetching}>
            <IconRefresh className={report.isFetching ? 'animate-spin' : ''} />{report.isFetching ? 'Đang đối soát…' : 'Đối soát lại'}
          </button>
        } />
      <ErrorBox error={report.error} />
      {report.isPending && <Spinner text="Đang đối soát toàn bộ sổ cái…" />}
      {r && (
        <>
          <BalanceScale debit={r.totalDebit} credit={r.totalCredit}
            aside={
              <p className="text-label text-fg-2">
                Đối soát lúc <span className="figures text-fg">{formatDateTime(r.snapshotAt)}</span>, mức cô lập “{r.isolationLevel}”, trên{' '}
                <span className="figures text-fg">{r.walletsChecked.toLocaleString('vi-VN')}</span> ví,{' '}
                <span className="figures text-fg">{r.transactionsChecked.toLocaleString('vi-VN')}</span> giao dịch và{' '}
                <span className="figures text-fg">{r.ledgerEntriesChecked.toLocaleString('vi-VN')}</span> dòng sổ cái.
              </p>
            } />

          <Card title={r.ok ? 'Sáu kiểm tra đều đạt' : `${r.issues.length.toLocaleString('vi-VN')} điểm lệch cần xử lý`} tone={r.ok ? undefined : 'danger'} flush>
            <ul className="divide-y divide-line">
              {CHECKS.map(c => {
                const n = issuesOf(c.check).length
                return (
                  <li key={c.check} className="flex items-start gap-3 px-5 py-3">
                    {n === 0 ? <IconCheckCircle className="mt-0.5 size-5 shrink-0 text-ok" /> : <IconXCircle className="mt-0.5 size-5 shrink-0 text-danger" />}
                    <div className="min-w-0 flex-1">
                      <p className="font-medium text-fg">{c.title}</p>
                      <p className="text-label text-fg-2">{c.detail}</p>
                    </div>
                    <span className={`figures shrink-0 text-label font-medium ${n === 0 ? 'text-fg-2' : 'text-danger'}`}>{n === 0 ? 'Đạt' : `${n} điểm lệch`}</span>
                  </li>
                )
              })}
            </ul>
          </Card>

          {!r.ok && (
            <Card title="Chi tiết điểm lệch" description="Kỳ vọng là giá trị sổ cái tính ra; thực tế là giá trị đang lưu." flush>
              <div className="table-wrap">
                <table className="table">
                  <thead><tr><th>Kiểm tra</th><th>Đối tượng</th><th>Ghi chú</th><th className="num">Kỳ vọng</th><th className="num">Thực tế</th></tr></thead>
                  <tbody>
                    {r.issues.map((i, idx) => (
                      <tr key={idx}>
                        <td className="font-medium">{CHECKS.find(c => c.check === i.check)?.title ?? i.check}</td>
                        <td>{i.subjectId ? <IdChip id={i.subjectId} /> : 'Toàn hệ thống'}</td>
                        <td className="text-fg-2">{i.detail}</td>
                        <td className="num">{i.expected ? formatMoney(i.expected) : '—'}</td>
                        <td className="num font-semibold text-danger">{i.actual ? formatMoney(i.actual) : '—'}</td>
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
