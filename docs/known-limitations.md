# Hạn chế đã biết và hướng cải tiến

Danh sách này cố ý viết thẳng. Mỗi mục ghi: **hạn chế** → **hiện trạng hoặc biện pháp giảm nhẹ đã có** → **hướng cải tiến**. Số liệu lấy từ [performance.md](performance.md).

## 1. Hiệu năng và mở rộng

### 1.1 Hàng nóng: `SYSTEM_CASH`, `SYSTEM_FEE` và ví nhận nhiều tiền

- **Hạn chế:**
  - Mọi nạp/rút tiền đều ghi vào ví `SYSTEM_CASH`; mọi giao dịch có phí ghi vào `SYSTEM_FEE`; mọi giao dịch vào cùng một ví merchant khóa ví đó.
  - Các giao dịch này chạy **tuần tự** trên một khóa hàng.
  - Đo được: một ví nóng đạt khoảng **191–285 giao dịch/giây** (kịch bản B, BCrypt cost 4), trong khi giao dịch giữa nhiều ví khác nhau đạt khoảng 760/giây.
- **Hiện trạng:**
  - Transaction giữ khóa rất ngắn (khoảng 3,5 ms): PIN, OTP và mọi I/O ngoài đã nằm ngoài transaction.
  - Không có lỗi hay timeout ở 300 luồng.
  - `lock_timeout = 5s` chặn trường hợp chờ vô hạn.
- **Hướng cải tiến:**
  - **Chia ví hệ thống** thành N ví con (`SYSTEM_CASH_0..N-1`), chọn ví con theo hash của id giao dịch. Đối soát cộng tổng các ví con.
  - **Ghi phía hệ thống theo lô:** bút toán của `SYSTEM_FEE` gom lại và ghi định kỳ (netting), đổi lại số dư ví phí trễ vài giây.
  - Với merchant rất lớn: tách thành nhiều ví thu, gom về ví chính theo lịch.

### 1.2 Một PostgreSQL, một Redis

- **Hạn chế:** cả hai là điểm lỗi đơn (single point of failure). Database là giới hạn mở rộng chung của mọi module.
- **Hiện trạng:**
  - Readiness probe gồm DB và Redis, nên orchestrator ngừng gửi traffic khi chúng sập.
  - RabbitMQ sập thì vẫn chuyển tiền được, vì sự kiện nằm chờ trong outbox.
  - Job nền an toàn khi chạy nhiều instance app (SKIP LOCKED).
- **Hướng cải tiến:**
  - PostgreSQL streaming replication và failover tự động (Patroni hoặc dịch vụ managed); read replica cho lịch sử và thống kê.
  - Redis Sentinel.
  - Partition `ledger_entries` và `transactions` theo tháng.
  - Tổng Nợ/Có của Dashboard: cache ngắn ở backend, hoặc một dòng tổng cộng dồn cập nhật trong cùng transaction với bút toán (thêm một hot row như SYSTEM_CASH, chỉ làm khi số liệu đo cho thấy cần).

### 1.3 Dữ liệu chỉ tăng

- **Hạn chế:** `ledger_entries`, `transactions` và `admin_audit_log` là append-only, không bao giờ bị xóa. Đối soát hằng đêm quét toàn bảng nên chậm dần theo thời gian. Thống kê Dashboard của admin (`GET /api/v1/admin/transactions/stats`) cũng tính `ledger.totalDebit/totalCredit` bằng `SUM` trên **toàn bộ** `ledger_entries` mỗi lần mở trang hoặc đổi khoảng ngày (khoảng 40 nghìn dòng trên DB test là vài ms, nhưng tăng tuyến tính theo số dòng).
- **Hiện trạng:**
  - Các bảng phụ có job dọn: `idempotency_keys` (24h), outbox `PUBLISHED` (7 ngày), `processed_events`, `refresh_tokens`.
  - Truy vấn lịch sử phân trang keyset, nên chi phí không tăng theo độ dài lịch sử (performance.md mục 3).
- **Hướng cải tiến:**
  - Partition theo tháng và lưu trữ (archive) partition cũ.
  - Đối soát gia tăng: chỉ kiểm khoảng thời gian mới, cộng thêm một "số dư chốt" theo ngày.

### 1.4 Số liệu tải đo trên một máy

- **Hạn chế:** JMeter, app, PostgreSQL và Redis chạy cùng một máy 12 core. Ở BCrypt cost 10, load average lên 92. Nhiễu giữa các lần chạy khoảng ±10%.
- **Hướng cải tiến:** chạy JMeter từ máy khác, PostgreSQL trên máy riêng; đo thêm `minimum-idle = maximum-pool-size` và `connection-timeout = 3000` ở cost 10.

## 2. Bảo mật

### 2.1 Access token không thu hồi tức thì

- **Hạn chế:** JWT là stateless. Sau khi admin khóa tài khoản hoặc người dùng đăng xuất, access token đã cấp vẫn qua được bộ lọc thêm **tối đa 15 phút**.
- **Hiện trạng:**
  - **Refresh token đã có:** dùng một lần, xoay vòng; bị dùng lại thì cả "họ" token bị thu hồi. Đăng xuất thu hồi ở server; admin khóa user thì mọi refresh token của user đó bị thu hồi trong cùng transaction.
  - **Mọi thao tác ghi kiểm lại `status` trong DB,** nên tài khoản bị khóa không chuyển được tiền dù token còn hạn.
- **Hướng cải tiến:** thêm cột `users.token_version`, nhúng vào JWT, và kiểm ở bộ lọc (một lần đọc cache). Hoặc lưu danh sách chặn theo `jti` trong Redis cho tới khi token hết hạn.

### 2.2 Token trên trình duyệt

- **Hạn chế:**
  - Admin web lưu access token và refresh token trong `sessionStorage`. Một lỗi XSS đọc được cả hai.
  - Bản web của app mobile lưu trong localStorage đã mã hóa, nên yếu hơn Keychain/Keystore.
- **Hiện trạng:**
  - React tự escape; không dùng `dangerouslySetInnerHTML`.
  - nginx đặt CSP chỉ cho phép `connect-src` tới API.
  - Refresh token dùng một lần, nên kẻ trộm dùng thì bị phát hiện là reuse.
- **Hướng cải tiến:** BFF (backend-for-frontend) giữ token phía server; trình duyệt chỉ có cookie `HttpOnly; Secure; SameSite=Strict`.

### 2.3 Quản trị viên

- **Hạn chế:** ADMIN đăng nhập chỉ bằng mật khẩu. ADMIN đầu tiên tạo từ biến môi trường. Secret nằm trong `.env`.
- **Hiện trạng:**
  - Ba lớp phân quyền cho API admin: URL rule, `hasRole`, kiểm lại ADMIN + ACTIVE trong DB.
  - Mọi hành động ghi được ghi `admin_audit_log` (append-only).
  - Không khóa được ADMIN qua API; không có endpoint sửa số dư.
- **Hướng cải tiến:** TOTP (2FA) cho admin; secret trong Vault hoặc Docker secrets; tách quyền "duyệt hoàn tiền" (four-eyes).

### 2.4 Redis lỗi thì không chuyển tiền được

- **Hạn chế:** bộ đếm thử PIN là fail-closed. Khi Redis không trả lời trong 500 ms, request bị từ chối.
  - Đo được 13/8.260 request (0,16%) nhận `503` khi CPU quá tải, trong lúc kết nối Redis dùng chung bị trễ.
- **Hiện trạng:** đây là lựa chọn có chủ đích, vì không đếm được lượt thử PIN thì không được kiểm PIN.
- **Hướng cải tiến:** Redis HA; pool kết nối riêng cho bộ đếm PIN; theo dõi tỉ lệ `SECURITY_CHECK_UNAVAILABLE`.

## 3. Phạm vi nghiệp vụ (mô phỏng)

| Hạn chế | Hiện trạng | Hướng cải tiến |
|---|---|---|
| **Không có tiền thật, không có ngân hàng:** nạp/rút là mô phỏng (`LINKED_BANK`) | Bút toán kép vẫn đầy đủ qua ví `SYSTEM_CASH` | Tích hợp cổng thanh toán qua outbox + saga: giao dịch `PENDING` → `COMPLETED`/`FAILED` (hai trạng thái này đã có sẵn trong schema) |
| **OTP mô phỏng:** không gửi SMS; profile `dev` in mã ra log | Mã sinh bằng `SecureRandom`, Redis chỉ lưu HMAC, so sánh constant-time, 5 lần sai khóa 15 phút | Cài `OtpSender` thật (nhà cung cấp SMS), gửi qua outbox, không gửi trong transaction |
| **Thông báo mô phỏng:** consumer RabbitMQ chỉ ghi log | Chống trùng theo từng người nhận (at-least-once, không mất), có DLQ | Push notification (FCM/APNs), email |
| **QR tự định nghĩa** (`mockwallet:pay?...&sig=HMAC`), không theo chuẩn | Chữ ký chống sửa; QR có số tiền hết hạn sau 15 phút; `/transfers` không nhận QR (QR chỉ điền sẵn form) | Chuẩn EMVCo / VietQR |
| **Một loại tiền (VND) trên thực tế** | Schema và API đã có `currency` | Bảng tỷ giá và giao dịch đổi tiền (4 bút toán) |
| **Không có KYC, AML, khiếu nại** | Hạn mức mặc định và theo từng user | Luồng KYC, quy tắc phát hiện bất thường, quy trình tranh chấp |
| **Lịch chuyển tiền:** độ trễ tối đa khoảng 15 s (chu kỳ quét); cron tối thiểu 1 giờ; lần chạy bị lỡ không được chạy bù | Mỗi lần chạy có key riêng + `uq_tx_sched_run`; ONCE trễ quá 6 giờ thì `FAILED`, không trừ tiền | Giảm chu kỳ quét hoặc dùng hàng đợi trễ (delayed queue) |
| **Idempotency key sống 24 giờ:** client gửi lại sau 24 giờ bị coi là request mới | TTL cấu hình được (tối thiểu 1 giờ) | Client nên tạo key mới cho mỗi ý định của người dùng (mobile đã làm qua `IntentKey`) |

## 4. Vận hành và quan sát

| Hạn chế | Hướng cải tiến |
|---|---|
| Actuator chỉ có health (có chủ đích, để không lộ thông tin) | Endpoint metrics Prometheus trên cổng nội bộ; OpenTelemetry tracing; dashboard Grafana |
| Log dạng text, không có correlation id | Log JSON có `traceId`; đưa vào Loki/ELK |
| Đối soát lệch chỉ ghi log ERROR | Gửi cảnh báo (alert) qua outbox |
| Chưa có pipeline CI | GitHub Actions: `mvn test` với Testcontainers, lint/build admin-web, `flutter test`, build image |

## 5. Ứng dụng khách

| Hạn chế | Hướng cải tiến |
|---|---|
| App mobile chưa chạy trên emulator hay điện thoại thật; quét QR bằng camera chưa được thử | Chạy trên Android emulator (cần system image khoảng 1,5 GB và KVM) và trên máy thật |
| Chưa build iOS (máy dev là Linux) | Build trên macOS + Xcode |
| Admin web chưa có test tự động (chỉ lint, build và kiểm tay trên trình duyệt) | Vitest cho `money.ts`/`apiClient.ts`; Playwright cho luồng đăng nhập và hoàn tiền |
