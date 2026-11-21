# Chuyển tiền định kỳ / hẹn giờ (Task 19)

## API (user đã đăng nhập; mọi API ghi cần `X-Idempotency-Key`)

| Method | Path | Ghi chú |
|---|---|---|
| POST | `/api/v1/scheduled-transfers` | Body: `receiverPhone`, `amount`, `scheduleType` (`ONCE` hoặc `RECURRING`), `runAt` (ONCE), `cron` (RECURRING), `endAt?`, `maxRuns?`, `description?`, `pin`, `otp?`. Cần OTP nếu số tiền > ngưỡng OTP |
| GET | `/api/v1/scheduled-transfers`, `/{id}` | Chỉ lệnh của chính mình; id của người khác trả 404 |
| POST | `/{id}/pause`, `/{id}/resume`, `/{id}/cancel` | Chuyển trạng thái: ACTIVE ⇄ PAUSED, rồi CANCELLED. Sai trạng thái trả 409 |
| GET | `/api/v1/admin/scheduled-transfers?userId=&status=&page=&size=` | ADMIN: mọi lịch, kèm SĐT chủ lệnh và người nhận (2 câu SQL mỗi trang, không N+1) |
| POST | `/api/v1/admin/scheduled-transfers/{id}/cancel` | ADMIN hủy lệnh (ví dụ nghi gian lận), body `{reason?}`, ghi vào `admin_audit_log`. Tạm dừng/chạy lại vẫn là quyền của chủ lệnh |

**Cron** theo định dạng Spring, 6 trường `giây phút giờ ngày tháng thứ`, tính theo giờ `Asia/Ho_Chi_Minh`:

| Cron | Ý nghĩa |
|---|---|
| `0 0 8 * * *` | 08:00 mỗi ngày |
| `0 0 9 * * MON-FRI` | 09:00 các ngày trong tuần |
| `0 30 7 1 * *` | 07:30 ngày 1 hằng tháng |

Ràng buộc khi tạo:
- Khoảng cách giữa 2 lần chạy ≥ `app.schedule.min-interval` (mặc định 1 giờ), kiểm trên 10 lần chạy kế tiếp.
- ONCE: `runAt` cách hiện tại từ 1 phút đến 366 ngày.
- Mỗi user tối đa 10 lệnh ở trạng thái ACTIVE hoặc PAUSED.

## PIN lúc tạo lệnh: ủy quyền đứng

PIN (và OTP nếu số tiền lớn) chỉ kiểm **một lần** khi tạo lệnh. OTP tạo lịch có purpose riêng `SCHEDULE` (gắn người nhận + số tiền như `TRANSFER`): mã xin để chuyển một lần không tạo được lệnh định kỳ. Các lần chạy sau tự trừ tiền, không có người xác nhận, giống lệnh chuyển tiền định kỳ ở ngân hàng.

- **Lợi:** kẻ chiếm được token mà không biết PIN thì không tạo được lệnh.
- **Rủi ro:** lệnh tiếp tục chạy cho tới khi bị hủy, kể cả khi người dùng đổi PIN.
- **Giảm rủi ro:**
  - Mỗi lần chạy vẫn qua **đủ** các bước: khóa ví, phí, hạn mức ngày/tháng, số dư, user và ví còn hoạt động.
  - Có `max_runs`/`end_at`, có tạm dừng/hủy bất cứ lúc nào, tối đa 10 lệnh mỗi user.
  - 3 lần lỗi liên tiếp thì lệnh tự PAUSED.

## Luồng chạy

```
ScheduledTransferJob (@Scheduled, mỗi 15s)
 └ ScheduledTransferRunner.runDueBatch()                  (không có transaction)
    1. tx ngắn: SELECT id, next_run_at … WHERE status='ACTIVE' AND next_run_at <= now()
                ORDER BY next_run_at LIMIT n FOR UPDATE SKIP LOCKED   (idx_sched_due)
    2. với mỗi lệnh -> ScheduledRunExecutor.run(id, runAt)   (bean KHÁC, transaction RIÊNG)
         - khóa lại dòng lệnh: chỉ khi vẫn ACTIVE và next_run_at = runAt (SKIP LOCKED)
         - TransferService.transferScheduled(...): cùng lõi với chuyển tiền qua API
           (phí, khóa ví, hạn mức, số dư, ledger, outbox, idempotency)
           key = "sched:{id}:{epochSecond(runAt)}", transactions có scheduled_transfer_id/run_at
         - thành công: run_count+1, last_run_at, next_run_at kế tiếp hoặc COMPLETED, trong CÙNG tx với tiền
    3. thất bại (tx đã rollback) -> recordFailure trong tx riêng, chỉ ghi khi next_run_at vẫn = runAt
```

- Runner và executor là 2 bean riêng: gọi `this.run()` trong cùng một bean sẽ đi vòng qua proxy của Spring, nên `@Transactional` không có tác dụng.
- Phần cập nhật khi thành công nằm cùng transaction với tiền, để "tiền đã chuyển" luôn đi kèm "đã đếm lần chạy". Đây là chỗ lệch có chủ đích so với đề bài (đề bài tách riêng); xem giải thích ở phần trao đổi của Task 19.
- **Bẫy đã gặp:** `idempotencyService.complete()` có `clearAutomatically = true`, xóa sạch persistence context. Vì vậy executor phải nạp lại dòng lệnh sau khi chuyển tiền; nếu không, các setter sẽ âm thầm không được ghi xuống DB.

## Chống chạy trùng: 3 lớp và một điều kiện chặn ghi đè

1. **SKIP LOCKED** lúc nhận việc, và một lần nữa khi khóa từng lệnh.
2. **Idempotency key suy ra từ (id, run_at):** chạy lại cùng một lần chạy thì nhận replay, không trừ tiền lần 2. Client không được dùng key bắt đầu bằng `sched:` (trả 400).
3. **`uq_tx_sched_run`:** DB từ chối dòng `transactions` thứ 2 cho cùng một lần chạy. Kể cả khi idempotency key đã bị dọn sau 24 giờ, runner nhận lỗi này thì chỉ chuyển lệnh sang lần kế, không trả tiền lại.

**Điều kiện chặn ghi đè:** mọi lần ghi kết quả đều kèm điều kiện `status='ACTIVE' AND next_run_at = runAt`, nên không ghi đè lên kết quả mới hơn.

## Kết quả và misfire

| Tình huống | ONCE | RECURRING |
|---|---|---|
| Thành công | COMPLETED | `run_count+1`; `next_run_at` = mốc cron kế tiếp **sau thời điểm hiện tại**. Đạt `max_runs`, hoặc mốc kế tiếp quá `end_at`, thì COMPLETED |
| Lỗi nghiệp vụ (không đủ tiền, ví đóng băng, vượt hạn mức, người nhận bị khóa) | FAILED, có `last_error` | Bỏ qua kỳ này, nhảy sang kỳ kế; `consecutive_failures+1`; đủ 3 lần thì PAUSED |
| Bận (lock timeout, hết connection) | không ghi gì, lần poll sau thử lại | như ONCE |
| App tắt qua nhiều kỳ (misfire) | trễ ≤ `once-max-lateness` (6 giờ): chạy 1 lần (trễ). Trễ hơn: **FAILED** với `MISSED`, không trừ tiền | chạy **1 lần** cho kỳ đến hạn cũ nhất rồi nhảy tới mốc tương lai gần nhất, không chạy bù |

**Vì sao ONCE có giới hạn trễ còn RECURRING thì không:** lệnh hẹn giờ một lần thường gắn với một việc cụ thể (trả tiền hàng lúc 9 giờ). Trễ cả ngày thì người dùng có thể đã tự chuyển tay, và trừ tiền lúc họ không chọn là bất ngờ. Lệnh định kỳ (tiền nhà hằng tháng) thì trễ vài giờ vẫn đúng ý người dùng hơn là bỏ kỳ đó.

`last_error` có dạng `MÃ_LỖI: thông báo`. Không bao giờ chứa số dư: với INSUFFICIENT_FUNDS chỉ lưu thông báo mặc định.

**Migration V4:** thêm cột `consecutive_failures`. Lần chạy lỗi bị rollback nên không để lại dòng `transactions` nào, còn `last_error` chỉ giữ lỗi cuối cùng, nên không có cách nào khác để đếm số lần lỗi liên tiếp.

## Cấu hình (`app.schedule.*`)

| Khóa | Mặc định | Ý nghĩa |
|---|---|---|
| `enabled` | true | Tắt trong test |
| `fixed-delay` | 15 giây | Chu kỳ poll |
| `batch-size` | 20 | Số lệnh nhận mỗi lần |
| `min-interval` | 1 giờ | Khoảng cách tối thiểu giữa 2 lần chạy |
| `pause-after-failures` | 3 | Số lần lỗi liên tiếp trước khi PAUSED |
| `max-active-per-user` | 10 | Số lệnh ACTIVE/PAUSED tối đa mỗi user |
| `zone` | `Asia/Ho_Chi_Minh` | Múi giờ tính cron |
| `once-max-lateness` | 6 giờ | Lệnh ONCE trễ hơn mức này thì FAILED (`MISSED`) thay vì chạy |

## Giao diện

- **Mobile** (`/schedules`, mở từ menu tài khoản hoặc nút lịch ở màn Chuyển tiền): danh sách lệnh, tạm dừng / chạy lại / hủy. Màn `/schedules/new`: một lần (chọn ngày, giờ) hoặc định kỳ (hằng ngày, thứ 2–6, hằng tuần, hằng tháng ngày 1–28, kèm số lần tối đa). App tự dựng cron (`core/schedule_cron.dart`), người dùng không phải gõ cron. PIN, và OTP nếu số tiền lớn, nhập một lần trong sheet xác nhận dùng chung.
- **Admin-web** (`/schedules`): xem mọi lịch, lọc theo user/trạng thái, hủy lệnh kèm lý do.
