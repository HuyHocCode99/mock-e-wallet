# 07. Sơ đồ use case

## 1. Mục đích và cách đọc

Sơ đồ use case trả lời: **ai dùng hệ thống, và mỗi người làm được gì**. Nó không nói hệ thống làm việc đó thế nào (xem tuần tự, hoạt động). Mọi use case ở đây ứng với endpoint thật (danh sách 53 endpoint ở `README.md`).

Gồm 3 sơ đồ: **7.1 tổng quan** (use case gộp theo nhóm), **7.2 chi tiết phía người dùng**, **7.3 chi tiết phía quản trị và tác nhân hệ thống**, cộng bảng đặc tả 6 use case quan trọng nhất (mục 3).

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| Hình người | Tác nhân (actor) |
| Hình elip | Use case |
| Khung chữ nhật có tên | Ranh giới hệ thống |
| Đường liền tác nhân → use case | Tác nhân khởi động use case đó |
| Mũi tên tam giác rỗng giữa hai tác nhân | Kế thừa: Merchant làm được mọi thứ Người dùng làm, cộng thêm phần riêng |
| `<<include>>` (nét đứt) | Use case gốc **luôn** gọi use case được include (Chuyển tiền luôn cần Xác thực PIN) |
| `<<extend>>` (nét đứt, kèm điều kiện) | Use case mở rộng **chỉ chạy khi điều kiện đúng** (Nhập OTP khi số tiền > ngưỡng) |
| Tác nhân có chữ "(dự kiến)", đường nét đứt | Chưa tích hợp: OTP và thông báo hiện chỉ được ghi log |

**Tác nhân**

| Tác nhân | Là ai | Ghi chú |
|---|---|---|
| Khách | Người chưa đăng nhập | Chỉ đăng ký, đăng nhập |
| Người dùng | Tài khoản role `USER` | Dùng app Flutter |
| Merchant | Tài khoản role `MERCHANT`, kế thừa Người dùng | Quản lý webhook **chỉ qua REST API** (curl hoặc Swagger ở profile dev); app chưa có màn hình cho phần này |
| Quản trị viên | Role `ADMIN` | Dùng admin-web; không tạo được qua API (chỉ từ cấu hình khởi động) |
| Scheduler | Đồng hồ hệ thống (`@Scheduled`) | Kích hoạt lệnh hẹn giờ, relay outbox, gửi webhook, đối soát đêm |
| Hệ thống của merchant | Máy chủ HTTP của merchant | Tác nhân phụ: nhận sự kiện có chữ ký |
| Nhà cung cấp SMS/Push | (dự kiến) | Hiện `DevLogOtpSender` và `NotificationSender` chỉ ghi log |

## 2. Sơ đồ

### 7.1 Tổng quan

![Use case tổng quan](img/07-uc-overview.svg)

Mã nguồn: [`src/07-uc-overview.puml`](src/07-uc-overview.puml)

### 7.2 Khách, người dùng, merchant

![Use case người dùng](img/07-uc-user.svg)

Mã nguồn: [`src/07-uc-user.puml`](src/07-uc-user.puml)

### 7.3 Quản trị viên và tác nhân hệ thống

![Use case quản trị](img/07-uc-admin.svg)

Mã nguồn: [`src/07-uc-admin.puml`](src/07-uc-admin.puml)

Mọi thao tác ghi của quản trị viên **include** "Ghi nhật ký admin": `AdminAuditService.record` chạy trong cùng transaction, nên không có thao tác nào thành công mà thiếu nhật ký.

## 3. Đặc tả use case

### UC-01 Chuyển tiền

| Mục | Nội dung |
|---|---|
| Tác nhân | Người dùng (cả Merchant) |
| Tiền điều kiện | Đã đăng nhập (access token còn hạn); đã đặt PIN; tài khoản và ví ở trạng thái ACTIVE |
| Kích hoạt | `POST /api/v1/transfers` kèm `X-Idempotency-Key` |
| Luồng chính | 1. Người dùng nhập SĐT người nhận (hoặc quét QR để điền sẵn), số tiền; app gọi báo giá phí. 2. Người dùng xác nhận, nhập PIN (và OTP nếu số tiền > 5.000.000 ₫). 3. Hệ thống kiểm PIN, OTP. 4. Hệ thống kiểm khóa idempotency, tìm người nhận, tính phí. 5. Khóa ví theo thứ tự UUID, kiểm số dư và hạn mức. 6. Ghi giao dịch, 2–3 dòng bút toán, cập nhật số dư, ghi sự kiện outbox, lưu kết quả idempotency, commit. 7. Trả 201 kèm mã giao dịch; người nhận được thông báo (bất đồng bộ). |
| Luồng ngoại lệ | 3a. Sai PIN: 403 `INVALID_PIN`; quá 5 lần trong 30 phút: 429. 3b. Thiếu hoặc sai OTP: 403 `OTP_REQUIRED` / `OTP_INVALID`. 4a. Gửi lại cùng khóa, cùng nội dung: trả kết quả cũ, không trừ tiền lần hai. 4b. Cùng khóa, khác nội dung: 409 `IDEMPOTENCY_KEY_REUSED`. 4c. Phí đã đổi so với lúc báo giá: 409 `FEE_CHANGED`. 5a. Không đủ tiền: 422 `INSUFFICIENT_FUNDS`. 5b. Vượt hạn mức: 422 `LIMIT_EXCEEDED`. 5c. Ví bị khóa lâu quá 5 giây: 409 `RESOURCE_BUSY`. Mọi lỗi từ bước 4 trở đi: rollback toàn bộ. |
| Hậu điều kiện | Số dư hai ví đổi đúng số tiền (người gửi trừ cả phí); tổng Nợ = tổng Có; có đúng một giao dịch cho khóa idempotency đó |

### UC-02 Nạp tiền

| Mục | Nội dung |
|---|---|
| Tác nhân | Người dùng |
| Tiền điều kiện | Đã đăng nhập; ví ACTIVE |
| Kích hoạt | `POST /api/v1/wallet/cash-in` kèm `X-Idempotency-Key` |
| Luồng chính | 1. Người dùng nhập số tiền. 2. Hệ thống kiểm idempotency, tính phí, khóa ví người dùng và ví `SYSTEM_CASH` theo thứ tự UUID, kiểm hạn mức nạp. 3. Ghi giao dịch `CASH_IN`: DEBIT `SYSTEM_CASH`, CREDIT ví người dùng. 4. Trả 201. |
| Luồng ngoại lệ | 2a. Vượt hạn mức nạp trong ngày: 422 `LIMIT_EXCEEDED`. 2b. Trùng khóa: như UC-01 4a, 4b. |
| Hậu điều kiện | Số dư người dùng tăng; `SYSTEM_CASH` giảm (âm) đúng số đó, nên tổng mọi ví vẫn bằng 0 |
| Ghi chú | Mô phỏng: không gọi ngân hàng. Không cần PIN (nạp tiền không làm mất tiền của người dùng) |

### UC-03 Tạo lịch chuyển tiền

| Mục | Nội dung |
|---|---|
| Tác nhân | Người dùng |
| Tiền điều kiện | Đã đăng nhập, đã đặt PIN; chưa có quá 10 lịch đang hoạt động |
| Kích hoạt | `POST /api/v1/scheduled-transfers` kèm `X-Idempotency-Key` |
| Luồng chính | 1. Người dùng chọn người nhận, số tiền, một lần (thời điểm) hoặc định kỳ (biểu thức cron). 2. Nhập PIN (và OTP mục đích `SCHEDULE` nếu số tiền lớn). 3. Hệ thống kiểm thời điểm đầu tiên (sau hiện tại ít nhất 1 phút, không quá 366 ngày), khoảng cách cron tối thiểu 1 giờ. 4. Lưu lịch `ACTIVE`. 5. Đến hạn, Scheduler thực hiện chuyển tiền như UC-01 (không hỏi PIN lại). |
| Luồng ngoại lệ | 2a. Sai PIN / OTP: như UC-01. 3a. Thời điểm hoặc cron không hợp lệ: 400. 3b. Quá 10 lịch: lỗi `SCHEDULE_LIMIT_REACHED`. 5a. Lần chạy lỗi (không đủ tiền...): lịch một lần → `FAILED`; định kỳ → sang mốc kế tiếp, `PAUSED` sau 3 lỗi liên tiếp. |
| Hậu điều kiện | Lịch `ACTIVE` với `next_run_at` là số giây tròn |

### UC-04 Hoàn tiền

| Mục | Nội dung |
|---|---|
| Tác nhân | Quản trị viên |
| Tiền điều kiện | Đăng nhập role ADMIN, tài khoản ACTIVE (kiểm lại trong DB); giao dịch gốc là TRANSFER, CASH_IN hoặc CASH_OUT ở trạng thái COMPLETED |
| Kích hoạt | `POST /api/v1/admin/transactions/{id}/reverse` kèm `X-Idempotency-Key` và lý do |
| Luồng chính | 1. Admin mở chi tiết giao dịch, bấm "Hoàn tiền", nhập lý do. 2. Hệ thống khóa dòng giao dịch gốc, rồi khóa các ví theo thứ tự UUID. 3. Ghi giao dịch `REVERSAL` với các dòng bút toán đảo chiều (kể cả dòng phí). 4. Đổi giao dịch gốc sang `REVERSED`, ghi nhật ký admin, ghi sự kiện outbox. 5. Trả 201. |
| Luồng ngoại lệ | 2a. Đã được hoàn: 409 `TRANSACTION_ALREADY_REVERSED`. 2b. Không phải loại/trạng thái hoàn được: 422 `TRANSACTION_NOT_REVERSIBLE`. 2c. Người nhận đã tiêu tiền, ví không đủ để trả lại: 422 `REVERSAL_INSUFFICIENT_FUNDS`. 2d. Ví đã `CLOSED`: 409 `WALLET_NOT_ACTIVE` (ví `FROZEN` vẫn hoàn được). |
| Hậu điều kiện | Số dư các ví về như trước giao dịch gốc; dòng sổ cái cũ không bị sửa; nhật ký ghi ai, lúc nào, lý do |

### UC-05 Khóa tài khoản

| Mục | Nội dung |
|---|---|
| Tác nhân | Quản trị viên |
| Tiền điều kiện | Như UC-04; tài khoản đích đang ACTIVE |
| Kích hoạt | `POST /api/v1/admin/users/{id}/lock` kèm `X-Idempotency-Key`, lý do tùy chọn |
| Luồng chính | 1. Admin chọn người dùng, bấm "Khóa tài khoản". 2. Hệ thống khóa dòng user, đổi `ACTIVE → LOCKED`. 3. Thu hồi mọi refresh token của user (`ACCOUNT_LOCKED`) trong cùng transaction. 4. Ghi nhật ký admin. 5. Trả 200. |
| Luồng ngoại lệ | 1a. Đích là ADMIN: `CANNOT_LOCK_ADMIN`. 1b. Đích là chính mình: `CANNOT_LOCK_SELF`. |
| Hậu điều kiện | User không đăng nhập và không làm mới phiên được; access token cũ còn tối đa 15 phút nhưng mọi thao tác ghi kiểm lại trạng thái trong DB nên bị từ chối |

### UC-06 Đối soát sổ cái

| Mục | Nội dung |
|---|---|
| Tác nhân | Quản trị viên; Scheduler (02:30 mỗi đêm) |
| Tiền điều kiện | Admin đã đăng nhập (với API) |
| Kích hoạt | `GET /api/v1/admin/reconciliation` hoặc `ReconciliationJob` |
| Luồng chính | 1. Mở transaction chỉ đọc, REPEATABLE READ. 2. Chạy 6 kiểm tra (a)–(f): số dư từng ví khớp sổ cái; toàn sổ cái cân bằng; từng giao dịch cân bằng; không ví USER âm; `balance_after` mới nhất khớp số dư; tổng DEBIT = số tiền + phí. 3. Trả báo cáo: ok, tổng Nợ, tổng Có, số ví/giao dịch/dòng đã kiểm, danh sách điểm lệch. |
| Luồng ngoại lệ | 3a. Có điểm lệch: admin-web hiện viền đỏ và số chênh lệch; job ghi log ERROR (chỉ tên kiểm tra, số lượng, id). |
| Hậu điều kiện | Không thay đổi dữ liệu (chỉ đọc, không khóa) |

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. **Merchant kế thừa Người dùng** vì trong code chỉ khác role: endpoint của người dùng chỉ yêu cầu đã đăng nhập, `/api/v1/merchant/**` yêu cầu thêm role MERCHANT (kiểm cả trong DB).
2. **Include và extend có cơ sở trong code:** PIN luôn được kiểm cho chuyển tiền, rút tiền, tạo lịch (include); OTP chỉ khi vượt ngưỡng `app.otp.*-threshold` (extend).
3. **Tác nhân hệ thống** (Scheduler) được vẽ riêng vì nhiều use case không do người khởi động: chạy lệnh đến hạn, gửi thông báo, gửi webhook, đối soát đêm.
4. **Phần chưa có được nói rõ:** SMS/Push là dự kiến; merchant chưa có màn hình (dùng API).

## 5. Nguồn đã dùng

Controller và `SecurityConfig` (endpoint, quyền), `TransferFacade`, `CashFacade`, `ScheduledTransferFacade` (include PIN, extend OTP), `AdminUserService`, `ReversalService`, `ReconciliationService`, `AdminAuditService`; `application.yml` (`app.otp.transfer-threshold`, `app.otp.cash-out-threshold`: 5.000.000 ₫); `mobile/lib/app/router.dart` (màn hình có trong app).
