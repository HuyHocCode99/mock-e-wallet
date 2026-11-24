# 03. Sơ đồ luồng dữ liệu (DFD)

## 1. Mục đích và cách đọc

DFD trả lời câu hỏi: **dữ liệu đi từ đâu, qua những bước xử lý nào, được lưu ở đâu và đi ra cho ai**. Nó không nói thứ tự thời gian hay ai gọi hàm nào (đó là việc của sơ đồ tuần tự), chỉ nói *dữ liệu gì* chảy giữa *những ai*.

Ba mức phân rã:
- **Mức 0 (sơ đồ ngữ cảnh):** cả hệ thống là **một** tiến trình; chỉ thấy các tác nhân ngoài và dữ liệu trao đổi với họ.
- **Mức 1:** hệ thống tách thành 6 tiến trình lớn (1.0–6.0) và 15 kho dữ liệu (D1–D15). Vẽ thành 3 trang (1a, 1b, 1c), mỗi trang hai tiến trình, vì một trang 6 tiến trình + 15 kho + 5 tác nhân sẽ không đọc được.
- **Mức 2:** phân rã hai tiến trình quan trọng nhất: **3.0 Xử lý giao dịch tiền** (3.1–3.7) và **5.0 Thông báo và webhook** (5.1–5.4).

**Quy ước ký hiệu (Gane & Sarson)**

| Ký hiệu | Nghĩa |
|---|---|
| Hộp chữ nhật nền xám, viền đậm | Tác nhân ngoài: người hoặc hệ thống nằm ngoài ranh giới, gửi hoặc nhận dữ liệu |
| Hộp bo góc, số ở ô trên (1.0, 3.2…) | Tiến trình: biến đổi dữ liệu vào thành dữ liệu ra |
| Hộp bo góc nền xám ở mức 1 / mức 2 | Tiến trình của trang khác hoặc của mức trên, vẽ để thấy luồng nối sang (không phân rã ở trang này) |
| Hộp hở bên phải, ô trái ghi D1, D2… | Kho dữ liệu: bảng PostgreSQL, Redis hoặc hàng đợi RabbitMQ |
| Mũi tên có chữ | Luồng dữ liệu; một mũi tên có thể mang nhiều mục dữ liệu, mỗi mục một dòng |
| Nét đứt, chữ "(dự kiến)" | Phần chưa cài đặt: nhà cung cấp SMS/Push. Hiện mã OTP và thông báo chỉ được **ghi log** (`DevLogOtpSender`, `NotificationSender`) |
| Đường nối | Gồm các **đoạn thẳng** (không cong). Khác các sơ đồ còn lại, DFD không ép góc vuông: Graphviz không đặt được nhãn trên đường vuông góc mà không đè nhau, mà DFD thiếu nhãn thì vô nghĩa |

**Kho dữ liệu**

| Kho | Ánh xạ | Ghi chú |
|---|---|---|
| D1–D13 | 13 bảng PostgreSQL, cùng tên (xem `01-erd.md`) | D1 `users`, D2 `wallets`, D3 `transactions`, D4 `ledger_entries`, D5 `idempotency_keys`, D6 `scheduled_transfers`, D7 `fee_rules`, D8 `limit_rules`, D9 `webhook_endpoints`, D10 `outbox_events`, D11 `processed_events`, D12 `refresh_tokens`, D13 `admin_audit_log` |
| D14 | Redis | Bộ đếm lần sai (đăng nhập, PIN, OTP) và mã OTP đã băm HMAC. Không bao giờ chứa dữ liệu tiền |
| D15 | RabbitMQ, exchange `wallet.events`, queue `notification.transactions` | Hàng đợi sự kiện giữa relay và consumer |

**Những gì cố ý không vẽ**
- **Ngân hàng liên kết:** không có trong code. Nạp/rút là bút toán với ví `SYSTEM_CASH` bên trong hệ thống, nên không có tác nhân "ngân hàng".
- **Đồng hồ hệ thống:** các job chạy theo lịch (chạy lệnh hẹn giờ, relay outbox, đối soát đêm) là *sự kiện thời gian* kích hoạt tiến trình, không mang dữ liệu vào, nên không vẽ thành tác nhân.
- **Merchant** là người dùng có role `MERCHANT`. Nó vẫn dùng mọi chức năng của người dùng; tác nhân "Merchant" ở đây chỉ thể hiện phần riêng (đăng nhập để quản lý webhook). "Hệ thống của merchant" là máy chủ HTTP nhận webhook, một tác nhân khác.

## 2. Sơ đồ

Mã nguồn: một mô hình duy nhất trong [`src/gen_dfd.py`](src/gen_dfd.py). Mỗi luồng khai báo **một lần** ở mức chi tiết nhất; mức 1 suy ra bằng cách gộp tiến trình con vào tiến trình cha, mức 0 bằng cách gộp mọi tiến trình thành "0" và bỏ kho dữ liệu (kho nằm trong hệ thống). Vì vậy các mức **cân bằng theo cách dựng**; script vẫn kiểm lại và sinh bảng ở mục 4.

### Hình 3.1 Mức 0: sơ đồ ngữ cảnh

![DFD mức 0](img/03-dfd-0.svg)

Mã nguồn: [`src/03-dfd-0.dot`](src/03-dfd-0.dot)

### Hình 3.2 Mức 1, trang 1: 1.0 Quản lý tài khoản và phiên, 2.0 Tra cứu ví và giao dịch

![DFD mức 1 trang 1](img/03-dfd-1a.svg)

Mã nguồn: [`src/03-dfd-1a.dot`](src/03-dfd-1a.dot)

### Hình 3.3 Mức 1, trang 2: 3.0 Xử lý giao dịch tiền, 4.0 Lịch chuyển tiền

![DFD mức 1 trang 2](img/03-dfd-1b.svg)

Mã nguồn: [`src/03-dfd-1b.dot`](src/03-dfd-1b.dot)

### Hình 3.4 Mức 1, trang 3: 5.0 Thông báo và webhook, 6.0 Quản trị và đối soát

![DFD mức 1 trang 3](img/03-dfd-1c.svg)

Mã nguồn: [`src/03-dfd-1c.dot`](src/03-dfd-1c.dot)

Một kho có thể xuất hiện ở nhiều trang (ví dụ D10 ở trang 2 và trang 3). Đó vẫn là **một** kho; nó được vẽ lại để mỗi trang đọc độc lập được.

### Hình 3.5 Mức 2: phân rã 3.0 Xử lý giao dịch tiền

![DFD mức 2 của 3.0](img/03-dfd-2-3.svg)

Mã nguồn: [`src/03-dfd-2-3.dot`](src/03-dfd-2-3.dot)

### Hình 3.6 Mức 2: phân rã 5.0 Thông báo và webhook

![DFD mức 2 của 5.0](img/03-dfd-2-5.svg)

Mã nguồn: [`src/03-dfd-2-5.dot`](src/03-dfd-2-5.dot)

## 3. Giải thích

### 3.1 Sáu tiến trình mức 1

| Tiến trình | Làm gì | Lớp trong code |
|---|---|---|
| 1.0 Quản lý tài khoản và phiên | Đăng ký (tạo user + ví), đăng nhập, làm mới và thu hồi refresh token, đặt PIN, cấp OTP | `RegistrationService`, `LoginService`, `RefreshTokenService`, `PinService`, `OtpService` |
| 2.0 Tra cứu ví và giao dịch | Số dư, lịch sử, chi tiết giao dịch, tạo và xác minh QR, báo giá phí. **Chỉ đọc** | `WalletController`, `TransactionQueryService`, `PaymentQrService`, `FeeService.quote` |
| 3.0 Xử lý giao dịch tiền | Nạp, rút, chuyển, hoàn tiền; lần chạy của lệnh hẹn giờ cũng đi qua đây | `TransferFacade`, `CashFacade`, `TransferService`, `CashService`, `ReversalService`, `DoubleEntryBooker` |
| 4.0 Lịch chuyển tiền | Tạo/tạm dừng/tiếp tục/hủy lịch; chọn lệnh đến hạn và chuyển sang 3.0 | `ScheduledTransferFacade`, `ScheduledTransferService`, `ScheduledTransferRunner`, `ScheduledRunExecutor` |
| 5.0 Thông báo và webhook | Đưa sự kiện từ outbox ra RabbitMQ, xử lý thông báo, gửi webhook, quản lý endpoint | `OutboxRelay`, `TransactionNotificationListener`, `WebhookDispatcher`, `MerchantWebhookService` |
| 6.0 Quản trị và đối soát | Khóa/mở khóa, đổi vai trò, đóng băng ví, sửa luật, hủy lịch, gửi lại sự kiện, thống kê, đối soát, nhật ký | `AdminUserService`, `AdminWalletService`, `AdminRuleService`, `AdminScheduledTransferService`, `AdminOutboxService`, `AdminTransactionQueryService`, `ReconciliationService`, `AdminAuditService` |

### 3.2 Bảy bước của 3.0 (khớp thứ tự trong `TransferService`)

1. **3.1 Xác thực người yêu cầu:** kiểm PIN (đếm lần thử trong Redis **trước** khi so BCrypt), rồi OTP nếu số tiền vượt ngưỡng; với hoàn tiền thì kiểm role ADMIN trong DB. Bước này nằm **ngoài** transaction (facade). Lệnh hẹn giờ bỏ qua bước này: PIN/OTP đã kiểm một lần lúc tạo lịch.
2. **3.2 Kiểm tra idempotency:** ghi khóa và hash nội dung (`ON CONFLICT DO NOTHING`); trùng khóa thì trả kết quả đã lưu.
3. **3.3 Xác định ví và tính phí:** tìm người nhận theo SĐT, mã ví hai bên, tính phí từ `fee_rules`; phí khác `expectedFee` thì từ chối (`FEE_CHANGED`). Phí tính **trước** khi khóa để đưa ví `SYSTEM_FEE` vào cùng một lần khóa.
4. **3.4 Khóa ví và kiểm tra:** khóa `PESSIMISTIC_WRITE` theo thứ tự UUID, kiểm số dư và hạn mức (lượng đã dùng đọc từ `transactions`).
5. **3.5 Ghi giao dịch và bút toán kép:** 1 dòng `transactions` + 2 hoặc 3 dòng `ledger_entries` + số dư mới; hoàn tiền thì đọc bút toán gốc, ghi dòng đảo chiều, đổi gốc sang `REVERSED` và ghi nhật ký admin.
6. **3.6 Ghi sự kiện outbox:** một sự kiện RABBITMQ và một sự kiện WEBHOOK cho mỗi endpoint đang bật của merchant liên quan.
7. **3.7 Lưu kết quả và phản hồi:** lưu kết quả vào `idempotency_keys` rồi trả về.

Bước 3.2 đến 3.7 nằm trong **một** transaction PostgreSQL: lỗi ở bất kỳ bước nào thì rollback toàn bộ, kể cả dòng idempotency và dòng outbox.

### 3.3 Bốn bước của 5.0

- **5.1 Chuyển tiếp outbox:** lấy sự kiện `PENDING` (`FOR UPDATE SKIP LOCKED`), gửi lên RabbitMQ **ngoài** transaction, ghi kết quả (`PUBLISHED` hoặc lỗi kèm lần thử kế tiếp).
- **5.2 Xử lý thông báo:** đọc message từ RabbitMQ, bỏ qua nếu đã có dấu trong `processed_events`, gửi thông báo (hiện ghi log) rồi ghi dấu.
- **5.3 Gửi webhook:** lấy sự kiện `WEBHOOK` đến hạn, kiểm lại URL (chống SSRF) và chủ còn là MERCHANT, ký HMAC, gửi HTTP, ghi kết quả; lỗi nhiều lần thì tự tắt endpoint.
- **5.4 Quản lý endpoint:** đăng ký URL, xoay secret, bật lại, xóa (xóa luôn sự kiện chờ của endpoint đó).

## 4. Kiểm tra quy tắc và cân bằng

`python3 src/gen_dfd.py` kiểm và in `checks: OK` khi đạt cả 4 quy tắc (đã chạy ngày 25/11/2026):

| Quy tắc | Kết quả |
|---|---|
| Mọi luồng đều đi qua ít nhất một tiến trình: không có kho → kho, tác nhân → kho, tác nhân → tác nhân | Đạt |
| Mọi tiến trình ở mức 1 và mức 2 có ít nhất một luồng vào và một luồng ra | Đạt |
| Cân bằng mức 0 ↔ mức 1: tập luồng giữa hệ thống và tác nhân ở mức 0 bằng tập luồng giữa các tiến trình 1.0–6.0 và tác nhân ở mức 1 | Đạt |
| Cân bằng mức 1 ↔ mức 2: với 3.0 và 5.0, tập luồng vào/ra của tiến trình cha ở mức 1 bằng tập luồng vượt ranh giới của các tiến trình con ở mức 2 | Đạt |

Bảng dưới do script sinh (`src/dfd-balance.md`), mỗi dòng là một luồng và nơi nó được xử lý ở mức dưới.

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

## 5. Điểm cần nhấn mạnh khi bảo vệ

1. **Cân bằng giữa các mức không phải do vẽ tay cho khớp:** cả ba mức sinh từ một mô hình duy nhất, nên một luồng thêm ở mức 2 tự xuất hiện ở mức 1 và mức 0. Bảng ở mục 4 là bằng chứng.
2. **Kho D10 `outbox_events` là chỗ nối giữa đồng bộ và bất đồng bộ:** 3.0 chỉ *ghi* vào D10 trong cùng transaction với tiền; 5.0 *đọc* D10 sau đó. Không có luồng nào từ 3.0 đi thẳng ra RabbitMQ hay merchant, nên giao dịch không bao giờ chờ mạng.
3. **Xác thực tách khỏi ghi tiền:** 3.1 (PIN, OTP) nằm ngoài transaction; từ 3.2 trở đi mới khóa ví. Vì vậy thời gian giữ khóa ngắn.
4. **Phần chưa có được ghi rõ:** nhà cung cấp SMS/Push vẽ nét đứt; ngân hàng không có trong hệ thống nên không vẽ.
5. **Merchant được tách làm hai tác nhân:** người dùng role MERCHANT (gọi API) và máy chủ của họ (nhận webhook), vì hai bên trao đổi dữ liệu khác nhau theo hai chiều khác nhau.

## 6. Nguồn đã dùng

- Thứ tự xử lý: `TransferFacade.transfer`, `TransferService.execute`, `CashFacade`, `CashService`, `ReversalService.reverse`.
- Lịch: `ScheduledTransferFacade`, `ScheduledTransferService`, `ScheduledTransferRunner`, `ScheduledRunExecutor`.
- Bất đồng bộ: `TransactionEvents`, `WebhookEventServiceImpl`, `OutboxRelay`, `OutboxPublisher`, `TransactionNotificationListener`, `ProcessedEventStore`, `WebhookDispatcher`, `MerchantWebhookService`.
- Tài khoản và quản trị: `RegistrationService`, `LoginService`, `RefreshTokenService`, `PinService`, `OtpService`, các `Admin*Service`, `ReconciliationService`.
- Kho dữ liệu: migration V1–V6 (bảng), `FailureCounter` và `OtpService` (Redis), `MessagingTopology` (RabbitMQ).
