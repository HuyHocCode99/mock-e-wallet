import { useQuery } from '@tanstack/react-query'
import { Card, ErrorBox, Spinner } from '../../components/ui'
import { api } from '../../lib/apiClient'
import { formatDateTime } from '../../lib/format'
import { formatMoney } from '../../lib/money'
import type { ReconciliationReport } from '../../lib/types'

const CHECK_LABEL: Record<string, string> = {
  WALLET_BALANCE_MISMATCH: '(a) Số dư ví ≠ tổng sổ cái',
  SYSTEM_UNBALANCED: '(b) Toàn hệ thống: tổng Nợ ≠ tổng Có',
  TRANSACTION_UNBALANCED: '(c) Giao dịch không cân',
  NEGATIVE_USER_BALANCE: '(d) Ví người dùng bị âm',
  LAST_BALANCE_AFTER_MISMATCH: '(e) balance_after dòng cuối ≠ số dư',
  TRANSACTION_TOTAL_MISMATCH: '(f) Tổng DEBIT ≠ số tiền + phí',
}

export function ReconciliationPage() {
  const report = useQuery({
    queryKey: ['admin', 'reconciliation'],
    queryFn: () => api<ReconciliationReport>('/api/v1/admin/reconciliation'),
    staleTime: 0,
  })
  const r = report.data

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <h1 className="text-2xl font-semibold">Đối soát sổ cái</h1>
        <button className="btn btn-primary" onClick={() => report.refetch()} disabled={report.isFetching}>
          {report.isFetching ? 'Đang chạy…' : 'Chạy lại đối soát'}
        </button>
      </div>
      <ErrorBox error={report.error} />
      {report.isPending && <Spinner text="Đang đối soát toàn bộ sổ cái…" />}
      {r && (
        <>
          <div className={`rounded-lg p-4 text-white ${r.ok ? 'bg-emerald-600' : 'bg-red-600'}`}>
            <p className="text-lg font-semibold">{r.ok ? 'Sổ cái khớp: không có điểm lệch' : `Phát hiện ${r.issues.length} điểm lệch`}</p>
            <p className="text-sm opacity-90">
              Snapshot {formatDateTime(r.snapshotAt)} · isolation “{r.isolationLevel}” · {r.walletsChecked} ví · {r.transactionsChecked} giao dịch · {r.ledgerEntriesChecked} dòng ledger
            </p>
          </div>
          {!r.ok && (
            <Card title="Chi tiết điểm lệch">
              <table className="table">
                <thead><tr><th>Kiểm tra</th><th>Đối tượng</th><th className="text-right">Kỳ vọng</th><th className="text-right">Thực tế</th><th>Ghi chú</th></tr></thead>
                <tbody>
                  {r.issues.map((i, idx) => (
                    <tr key={idx}>
                      <td>{CHECK_LABEL[i.check] ?? i.check}</td>
                      <td className="font-mono text-xs">{i.subjectId ?? 'toàn hệ thống'}</td>
                      <td className="text-right">{i.expected ? formatMoney(i.expected) : '—'}</td>
                      <td className="text-right">{i.actual ? formatMoney(i.actual) : '—'}</td>
                      <td className="text-slate-600">{i.detail}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </Card>
          )}
          <p className="text-xs text-slate-500">Năm kiểm tra chạy trong MỘT snapshot REPEATABLE READ (chỉ đọc, không khóa), nên giao dịch đang diễn ra không tạo cảnh báo giả.</p>
        </>
      )}
    </div>
  )
}
