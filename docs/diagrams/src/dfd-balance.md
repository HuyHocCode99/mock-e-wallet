### Mức 0 ↔ mức 1

| Luồng ở mức 0 | Chiều | Tác nhân | Tiến trình mức 1 xử lý |
|---|---|---|---|
| thông tin đăng ký | vào | Người dùng | 1.0 |
| SĐT, mật khẩu | vào | Người dùng | 1.0 |
| refresh token | vào | Người dùng | 1.0 |
| PIN mới | vào | Người dùng | 1.0 |
| yêu cầu OTP | vào | Người dùng | 1.0 |
| access token, refresh token | ra | Người dùng | 1.0 |
| kết quả đăng ký | ra | Người dùng | 1.0 |
| SĐT, mật khẩu | vào | Merchant | 1.0 |
| access token, refresh token | ra | Merchant | 1.0 |
| SĐT, mật khẩu | vào | Quản trị viên | 1.0 |
| access token, refresh token | ra | Quản trị viên | 1.0 |
| mã OTP (hiện ghi log) | ra | Nhà cung cấp SMS/Push | 1.0 |
| yêu cầu xem số dư, lịch sử | vào | Người dùng | 2.0 |
| yêu cầu tạo / xác minh QR | vào | Người dùng | 2.0 |
| số tiền cần báo giá phí | vào | Người dùng | 2.0 |
| số dư, lịch sử, chi tiết giao dịch | ra | Người dùng | 2.0 |
| QR đã ký, kết quả xác minh | ra | Người dùng | 2.0 |
| phí dự kiến | ra | Người dùng | 2.0 |
| yêu cầu nạp / rút / chuyển (số tiền, SĐT nhận, PIN, OTP, khóa) | vào | Người dùng | 3.0 |
| yêu cầu hoàn tiền (lý do, khóa) | vào | Quản trị viên | 3.0 |
| từ chối: sai PIN, cần OTP | ra | Người dùng | 3.0 |
| kết quả lưu sẵn (replay) | ra | Người dùng | 3.0 |
| từ chối: phí đã đổi | ra | Người dùng | 3.0 |
| từ chối: không đủ tiền, vượt hạn mức | ra | Người dùng | 3.0 |
| kết quả giao dịch | ra | Người dùng | 3.0 |
| kết quả hoàn tiền | ra | Quản trị viên | 3.0 |
| yêu cầu tạo / tạm dừng / tiếp tục / hủy lịch | vào | Người dùng | 4.0 |
| thông tin lịch | ra | Người dùng | 4.0 |
| thông báo giao dịch (hiện ghi log) | ra | Nhà cung cấp SMS/Push | 5.0 |
| sự kiện ký HMAC | ra | Hệ thống của merchant | 5.0 |
| phản hồi HTTP | vào | Hệ thống của merchant | 5.0 |
| URL, yêu cầu xoay secret / bật lại / xóa (khóa) | vào | Merchant | 5.0 |
| secret (một lần), danh sách endpoint | ra | Merchant | 5.0 |
| lệnh quản trị + lý do (khóa, vai trò, đóng băng, luật, hủy lịch, gửi lại sự kiện) | vào | Quản trị viên | 6.0 |
| yêu cầu tra cứu, thống kê, đối soát | vào | Quản trị viên | 6.0 |
| danh sách, thống kê, báo cáo đối soát, nhật ký | ra | Quản trị viên | 6.0 |

### Mức 1 ↔ mức 2 của tiến trình 3.0

| Luồng của 3.0 ở mức 1 | Chiều | Nối với | Tiến trình con xử lý |
|---|---|---|---|
| yêu cầu nạp / rút / chuyển (số tiền, SĐT nhận, PIN, OTP, khóa) | vào | Người dùng | 3.1 |
| yêu cầu hoàn tiền (lý do, khóa) | vào | Quản trị viên | 3.1 |
| PIN băm, role, trạng thái | vào | D1 users | 3.1 |
| lần thử PIN, OTP đã dùng | ra | D14 Redis: bộ đếm, OTP băm | 3.1 |
| số lần thử, OTP băm | vào | D14 Redis: bộ đếm, OTP băm | 3.1 |
| từ chối: sai PIN, cần OTP | ra | Người dùng | 3.1 |
| lệnh chuyển đến hạn | vào | 4.0 | 3.2 |
| khóa + hash nội dung | ra | D5 idempotency_keys | 3.2 |
| kết quả đã lưu | vào | D5 idempotency_keys | 3.2 |
| kết quả lưu sẵn (replay) | ra | Người dùng | 3.2 |
| người nhận theo SĐT | vào | D1 users | 3.3 |
| mã ví nguồn, đích | vào | D2 wallets | 3.3 |
| luật phí | vào | D7 fee_rules | 3.3 |
| từ chối: phí đã đổi | ra | Người dùng | 3.3 |
| số dư, trạng thái (đã khóa) | vào | D2 wallets | 3.4 |
| giao dịch gốc (khóa), lượng đã dùng | vào | D3 transactions | 3.4 |
| luật hạn mức | vào | D8 limit_rules | 3.4 |
| từ chối: không đủ tiền, vượt hạn mức | ra | Người dùng | 3.4 |
| bút toán gốc | vào | D4 ledger_entries | 3.5 |
| giao dịch COMPLETED, gốc → REVERSED | ra | D3 transactions | 3.5 |
| 2–3 dòng bút toán | ra | D4 ledger_entries | 3.5 |
| số dư mới | ra | D2 wallets | 3.5 |
| nhật ký hoàn tiền | ra | D13 admin_audit_log | 3.5 |
| endpoint đang bật | vào | D9 webhook_endpoints | 3.6 |
| chủ endpoint còn MERCHANT | vào | D1 users | 3.6 |
| sự kiện RABBITMQ, WEBHOOK | ra | D10 outbox_events | 3.6 |
| kết quả (COMPLETED) | ra | D5 idempotency_keys | 3.7 |
| kết quả giao dịch | ra | Người dùng | 3.7 |
| kết quả hoàn tiền | ra | Quản trị viên | 3.7 |
| kết quả lần chạy | ra | 4.0 | 3.7 |

Luồng nội bộ giữa các tiến trình con của 3.0 (không xuất hiện ở mức 1): 3.1 → 3.2: yêu cầu đã xác thực; 3.2 → 3.3: yêu cầu mới; 3.3 → 3.4: yêu cầu + phí; 3.4 → 3.5: giao dịch hợp lệ; 3.5 → 3.6: giao dịch đã ghi; 3.6 → 3.7: kết quả.

### Mức 1 ↔ mức 2 của tiến trình 5.0

| Luồng của 5.0 ở mức 1 | Chiều | Nối với | Tiến trình con xử lý |
|---|---|---|---|
| sự kiện RABBITMQ chờ gửi | vào | D10 outbox_events | 5.1 |
| message sự kiện | ra | D15 RabbitMQ: hàng đợi sự kiện | 5.1, 5.2 |
| PUBLISHED / lỗi, lần thử kế | ra | D10 outbox_events | 5.1 |
| message sự kiện | vào | D15 RabbitMQ: hàng đợi sự kiện | 5.1, 5.2 |
| dấu đã xử lý | vào | D11 processed_events | 5.2 |
| dấu mới | ra | D11 processed_events | 5.2 |
| thông báo giao dịch (hiện ghi log) | ra | Nhà cung cấp SMS/Push | 5.2 |
| sự kiện WEBHOOK đến hạn | vào | D10 outbox_events | 5.3 |
| URL, secret mã hóa | vào | D9 webhook_endpoints | 5.3 |
| chủ còn MERCHANT | vào | D1 users | 5.3 |
| sự kiện ký HMAC | ra | Hệ thống của merchant | 5.3 |
| phản hồi HTTP | vào | Hệ thống của merchant | 5.3 |
| kết quả gửi, lần thử kế | ra | D10 outbox_events | 5.3 |
| số lần lỗi, tự tắt | ra | D9 webhook_endpoints | 5.3 |
| URL, yêu cầu xoay secret / bật lại / xóa (khóa) | vào | Merchant | 5.4 |
| secret (một lần), danh sách endpoint | ra | Merchant | 5.4 |
| role MERCHANT | vào | D1 users | 5.4 |
| endpoint, secret mã hóa | ra | D9 webhook_endpoints | 5.4 |
| endpoint | vào | D9 webhook_endpoints | 5.4 |
| khóa, kết quả | ra | D5 idempotency_keys | 5.4 |
| kết quả đã lưu | vào | D5 idempotency_keys | 5.4 |
| xóa sự kiện chờ của endpoint bị xóa | ra | D10 outbox_events | 5.4 |

Luồng nội bộ giữa các tiến trình con của 5.0 (không xuất hiện ở mức 1): .
