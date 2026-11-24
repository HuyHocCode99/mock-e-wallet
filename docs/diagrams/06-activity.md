# 06. Sơ đồ hoạt động

## 1. Mục đích và cách đọc

Sơ đồ hoạt động trả lời: **thuật toán đi qua những bước nào và rẽ nhánh ở đâu**. Khác sơ đồ tuần tự (ai gọi ai), sơ đồ hoạt động tập trung vào **quyết định và kết quả của từng nhánh**.

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| Chấm đen / chấm có vòng | Bắt đầu / kết thúc (mỗi nhánh lỗi kết thúc bằng một phản hồi) |
| Hộp bo góc | Một bước xử lý |
| Hình thoi có câu hỏi | Điểm quyết định; chữ trên nhánh là câu trả lời |
| Cột có tiêu đề (swimlane) | Thành phần thực hiện bước đó; ranh giới cột là ranh giới transaction ở 6.1 và 6.3 |
| Thanh ngang đậm | Chia nhánh chạy song song / hợp nhánh (`fork`) |
| Vòng lặp có điều kiện | `while` / `repeat` |
| "ROLLBACK" trong bước | Nơi transaction bị hủy: mọi thứ đã ghi trong transaction đó biến mất |

## 2. Sơ đồ

### 6.1 Thuật toán chuyển tiền

![Hoạt động chuyển tiền](img/06-act-transfer.svg)

Mã nguồn: [`src/06-act-transfer.puml`](src/06-act-transfer.puml)

### 6.2 Đăng nhập và chống brute-force

![Hoạt động đăng nhập](img/06-act-login.svg)

Mã nguồn: [`src/06-act-login.puml`](src/06-act-login.puml)

### 6.3 Xử lý lệnh hẹn giờ

![Hoạt động lịch](img/06-act-schedule.svg)

Mã nguồn: [`src/06-act-schedule.puml`](src/06-act-schedule.puml)

### 6.4 Poller outbox

![Hoạt động outbox](img/06-act-outbox.svg)

Mã nguồn: [`src/06-act-outbox.puml`](src/06-act-outbox.puml)

### 6.5 Đối soát

![Hoạt động đối soát](img/06-act-reconcile.svg)

Mã nguồn: [`src/06-act-reconcile.puml`](src/06-act-reconcile.puml)

## 3. Giải thích

- **6.1:** mọi nhánh lỗi trước `BEGIN` không cần rollback (chưa ghi gì); mọi nhánh lỗi sau `BEGIN` rollback toàn bộ, kể cả dòng idempotency, nên client gửi lại cùng khóa là hợp lệ. Thứ tự kiểm (OTP thiếu → đếm PIN → BCrypt → OTP) được chọn để bước rẻ chạy trước và sai PIN không làm mất OTP.
- **6.2:** đăng nhập **fail-open** (Redis sập vẫn cho đăng nhập) vì khóa mọi người dùng tệ hơn; ngược lại kiểm PIN khi chuyển tiền **fail-closed** (503) vì đó là thao tác tiền. Cùng một lỗi `INVALID_CREDENTIALS` và cùng thời gian xử lý cho "sai mật khẩu" và "không có SĐT" để không dò được SĐT nào đã đăng ký.
- **6.3:** chạy nhiều instance an toàn nhờ `FOR UPDATE SKIP LOCKED` (lấy lệnh) và UNIQUE `uq_tx_sched_run` (mỗi mốc một giao dịch). Lỗi tạm không được ghi để lần poll sau thử lại.
- **6.4:** ba job độc lập. Relay lấy theo lô và lặp ngay khi lô đầy (tối đa 20 lô mỗi lần), nên backlog được xả nhanh mà không chiếm luồng mãi.
- **6.5:** REPEATABLE READ trong PostgreSQL là snapshot isolation: 6 câu truy vấn thấy cơ sở dữ liệu tại **cùng một thời điểm**, nên giao dịch đang chạy không tạo cảnh báo giả, và vì chỉ đọc nên không chặn giao dịch thật.

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. Mọi nhánh lỗi của chuyển tiền đều kết thúc bằng một mã lỗi cụ thể và **không để lại dữ liệu dở dang**.
2. Chống brute-force có hai bộ đếm (theo SĐT + IP và theo SĐT) để chặn cả dò một tài khoản từ nhiều IP.
3. Scheduler không chạy bù khi bị trễ (misfire: chạy 1 lần rồi nhảy tới mốc kế tiếp sau hiện tại), và lệnh một lần trễ quá 6 giờ bị đánh `FAILED` thay vì trừ tiền bất ngờ.
4. Outbox có cơ chế tự phục hồi (`recoverStuck`) khi một instance chết giữa chừng.
5. Đối soát không bao giờ ghi số tiền vào log, chỉ tên kiểm tra, số lượng và id.

## 5. Nguồn đã dùng

`TransferFacade`, `TransferService`, `PinAttemptGuard`, `LoginService`, `LoginAttemptGuard`, `FailureCounter`, `ScheduledTransferRunner`, `ScheduledRunExecutor`, `ScheduledTransfer`, `OutboxJobs`, `OutboxRelay`, `ReconciliationService`, `ReconciliationJob`; giá trị cấu hình từ `application.yml` (`app.outbox.*`, `app.schedule.*`, `app.reconciliation.*`, `app.rate-limit.*`).
