# Review và kiểm thử toàn dự án Mock E-Wallet (26/11/2026)

Lần trước: [project-review-2026-11-24.md](project-review-2026-11-24.md). Từ 24/11 tới nay có các thay đổi sau:
- bộ sơ đồ thiết kế `docs/diagrams` (25/11);
- sửa giao diện mobile (`6247a43`) và admin-web (`10b8512`) sau review UI ngày 26/11;
- báo cáo đồ án bản 2 trong `report/` (không theo dõi bằng git).

Backend không đổi từ ngày 22/11.

## 1. Kết luận

- **Không có lỗi chức năng nào.**
  - Backend: 340/340 test đạt, kể cả test end-to-end trên PostgreSQL/Redis/RabbitMQ chạy trong Docker.
  - admin-web: lint, typecheck và build đều sạch.
  - Mobile: `flutter analyze` sạch, 50/50 test đạt.
- **Log test không lộ dữ liệu nhạy cảm.**
- **Có 7 phát hiện, đều mức thấp:**
  - 1 lỗi hiển thị nhỏ ở admin-web;
  - 1 cải tiến UI có thể làm lại;
  - 4 chỗ tài liệu hoặc repo chưa cập nhật;
  - 1 lỗi vẽ trong bộ sơ đồ.

## 2. Kết quả kiểm tra (đã chạy thật ngày 26/11/2026)

| Phần | Lệnh | Kết quả |
|---|---|---|
| Backend | `sg docker -c "mvn test"` (DB test `mock_ewallet_test`, Docker 29.9) | **340 test, 0 lỗi, 0 bỏ qua**; chậm nhất là `WalletEndToEndTest` (28,8 s, Testcontainers) |
| Backend | `SqlStatementCountTest` kèm log `org.hibernate.SQL` (không log tham số) | Nạp tiền 15 câu, chuyển tiền 17 câu, replay 2 câu, một trang lịch sử 1 câu (limit 20 hay 100 như nhau) |
| Backend | Quét log test: JWT, `whsec_`, hash BCrypt, `password=`, `balance=`, mã OTP, refresh token | Không có. Các dòng ERROR duy nhất là lỗi trùng `uq_users_phone` do test đăng ký đồng thời cố tình tạo ra; log chỉ ghi tên ràng buộc |
| admin-web | `npm run lint` / `npx tsc -b` / `npm run build` / `npm audit --omit=dev` | Sạch / sạch / build xong / 0 lỗ hổng |
| Mobile | `flutter analyze` / `flutter test` / `dart format --set-exit-if-changed` | Sạch / **50/50** / không cần định dạng lại |
| Triển khai | `docker compose config -q` (với `.env`) | Hợp lệ |
| Bảo mật repo | Tệp bị theo dõi bởi git; giá trị mặc định của secret trong `application*.yml` | Không có `.env`, khóa hay secret trong repo; mọi secret lấy từ biến môi trường, không có giá trị mặc định |

Môi trường chạy: OpenJDK 17.0.21, Maven 3.10.0, Node 24.22.1, Flutter 3.47.8, PostgreSQL và Redis cài trên máy.

## 3. Phát hiện

| # | Mức | Phần | Vấn đề | Đề xuất |
|---|---|---|---|---|
| R1 | Thấp | admin-web | `formatMoney` nối số và ký hiệu tiền bằng dấu cách thường, nên trình duyệt có thể ngắt dòng ngay trước "₫". Đã gặp ở bảng chữ T trang chi tiết giao dịch với khung rộng 1280 px: "5.000.000" ở một dòng, "₫" ở dòng sau (cột Có hẹp khi số dư SYSTEM_CASH dài). | Dùng dấu cách không ngắt (` `) trong `formatMoney`: sửa một chỗ, có tác dụng cho cả app. Thêm `whitespace-nowrap` cho ô số tiền trong bảng chữ T. |
| R2 | Thấp | Tài liệu | `docs/performance.md` (dòng 122) ghi chuyển tiền "11 câu SQL". Đo lại hôm nay: chuyển tiền 17 câu, nạp tiền 15 câu. Danh sách câu (mục 4) cho thấy số cũ được đo **trước khi có phí, hạn mức và webhook**; đây không phải hồi quy, và số câu vẫn không đổi theo dữ liệu (không N+1). Báo cáo đồ án bản 2 đã dùng số mới. | Sửa `performance.md` và nêu thành phần 17 câu. |
| R3 | Thấp | admin-web | Ô "Giao dịch hoàn tất" trên Dashboard bị bỏ link ngày 24/11 vì bộ lọc trang Giao dịch hiểu ngày theo giờ máy. Từ `10b8512` bộ lọc đã theo giờ Việt Nam, nên link đúng khoảng ngày giờ đây làm được. | Tùy chọn: link `/transactions?status=COMPLETED&fromLocal=<từ ngày>T00:00&toLocal=<ngày sau ngày cuối>T00:00`, vì thống kê tính cả hai đầu còn bộ lọc dùng `[from, to)`. |
| R4 | Thấp | Tài liệu | `CLAUDE.md` (Lombok 1.18.42, cờ `net.bytebuddy.experimental`) ghi "máy dev chạy JDK 25". Máy hiện chỉ còn OpenJDK 17.0.21, và bộ test chạy đạt trên JDK 17. Hai thiết lập vẫn vô hại. | Sửa câu chữ: hai thiết lập để chạy được trên cả JDK 17 lẫn JDK mới. |
| R5 | Thấp | Tài liệu | `docs/project-status.md` dừng ở 24/11, chưa nhắc bộ sơ đồ, hai lần sửa UI ngày 26/11 và báo cáo bản 2. | Thêm mục "25–26/11". |
| R6 | Thấp | Repo | Vẫn chưa theo dõi: `mobile/.claude/` (thư mục tạm của công cụ, R8 ngày 24/11), `report/` (DOCX/PDF báo cáo và `hinh-moi-2026-11-26/`, khoảng 50 MB), `docs/project-review.md` (của bạn). | Thêm `mobile/.claude/` vào `.gitignore`. `report/` nên để ngoài git (file nhị phân lớn) hoặc chỉ commit bản PDF cuối. |
| R7 | Thấp | Sơ đồ | `docs/diagrams/img/07-uc-overview.svg`: nhãn "sự kiện ký HMAC" đè lên chữ "gửi thông báo và webhook" ở use case cuối. | Thêm khoảng cách hoặc đổi hướng mũi tên trong `src/07-uc-overview.puml`, rồi vẽ lại (cần tải lại `plantuml.jar`). |

**Còn mở từ ngày 24/11 (không đổi):**
- R6: nhánh toast lỗi của admin-web chưa dùng.
- R7: admin-web chưa có test tự động; thêm thì cần duyệt dependency (Vitest).
- R9: chạy app trên máy thật phụ thuộc `adb reverse`.
- M6: **luồng tiền trên điện thoại thật vẫn chưa được xác nhận.**

## 4. Thành phần câu SQL của một lần nạp tiền và chuyển tiền

Thứ tự lấy từ log `org.hibernate.SQL` (`SqlStatementCountTest`, 26/11):

| # | Câu | Vì sao cần |
|---|---|---|
| 1 | `INSERT idempotency_keys … ON CONFLICT DO NOTHING` | Giữ khóa trong cùng transaction với tiền |
| 2 | `SELECT users` (người khởi tạo) | Kiểm lại trạng thái ACTIVE trong DB (access token cũ còn hiệu lực ≤ 15 phút) |
| 3 | `SELECT users` (người nhận theo SĐT) | **Chỉ chuyển tiền** |
| 4–5 | `SELECT wallets` (lấy id ví) | Một câu cho nạp tiền; hai câu cho chuyển tiền. Ví SYSTEM_CASH lấy từ cache |
| 6 | `SELECT fee_rules` | Tính phí trước khi khóa |
| 7–8 | `SELECT wallets … FOR UPDATE` ×2 | `lockInOrder` theo UUID. Có phí thì thêm SYSTEM_FEE (×3) |
| 9 | `SELECT limit_rules` | Lấy hạn mức áp dụng |
| 10–11 | `SUM/COUNT transactions` ×2 | Lượng đã dùng theo từng hạn mức ngày/tháng |
| 12 | `INSERT transactions` | |
| 13 | `UPDATE wallets` ×2 | Gộp thành một lô JDBC |
| 14 | `INSERT ledger_entries` ×2 | Gộp thành một lô JDBC |
| 15 | `INSERT outbox_events` | Sự kiện RabbitMQ |
| 16 | `SELECT webhook_endpoints … FOR KEY SHARE` | Xếp hàng webhook cho merchant liên quan |
| 17 | `UPDATE idempotency_keys` | Lưu phản hồi |

Nạp tiền = 15 câu (không có câu 3 và câu tìm ví người nhận). Chuyển tiền = 17 câu. Không câu nào lặp theo số dòng dữ liệu.

## 5. Đã kiểm và không thấy vấn đề

- **Các thay đổi ngày 26/11 (đọc lại code):**
  - `walletChange`: bên bị ghi nợ trả số tiền cộng phí; REVERSAL trả lại phí cho ví đích. Đã đối chiếu với 97 giao dịch có phí trong DB test.
  - Ô ngày giờ dùng giờ VN: cho cùng kết quả trên máy đặt múi giờ VN, New York và UTC.
  - Kiểm tra form quy tắc phí: khớp `AdminRuleService.apply`, kể cả khi để trống "hiệu lực từ" lúc sửa (dùng mốc cũ).
  - Mobile: `pinSkipped`/`pinMissing`, sheet mở trên root navigator, dòng lịch sử mới.
- **Contract API:** `OpenApiContractTest` đạt, nên `docs/openapi.json` khớp code và mọi endpoint ghi đều có `X-Idempotency-Key`, trừ danh sách ngoại lệ có chủ đích.
- **Kiến trúc:** 12 quy tắc ArchUnit đạt.
- **Bất biến tiền:**
  - Test đồng thời và test end-to-end đều đạt.
  - Đối soát trên DB test lúc 09:31 sáng nay, trước khi chạy lại bộ test (6.021 ví, 21.497 giao dịch, 43.091 bút toán), đạt cả sáu kiểm tra; tổng Nợ = tổng Có = 6.758.774.941,21 ₫.

## 6. Việc nên làm tiếp (theo thứ tự)

1. Chạy trọn luồng nạp, chuyển (PIN/OTP), QR và rút trên điện thoại thật để đóng M6. Đây là rủi ro lớn nhất còn lại trước buổi bảo vệ.
2. Sửa R1 (một dòng trong `money.ts`) và tùy chọn R3.
3. Cập nhật tài liệu: R2, R4, R5.
4. Dọn repo: R6.
5. Khi có `plantuml.jar`: R7.

## 7. Đã sửa ngày 26/11/2026 (chưa commit)

| # | Sửa |
|---|---|
| R1 | `formatMoney` và `formatMoneyCompact` (`admin-web/src/lib/money.ts`) nối số với đơn vị bằng dấu cách không ngắt. Ô số tiền trong bảng chữ T thêm `shrink-0 whitespace-nowrap`. Đã kiểm ở khung 1280 px: "5.000.000 ₫" nằm trọn một dòng. |
| R2 | `docs/performance.md`: bảng số câu SQL (nạp tiền 15, chuyển tiền 17) kèm giải thích vì sao khác lần đo đầu; dòng cấu hình pool đổi "11 câu" thành "17 câu". |
| R3 | Ô "Giao dịch hoàn tất" trên Dashboard lại là link, có khoảng ngày giờ Việt Nam (`fromLocal` = ngày đầu, `toLocal` = ngày sau ngày cuối). Đã kiểm: ô ghi 4.611, danh sách mở ra cũng 4.611 kết quả. |
| R4 | `CLAUDE.md`: sửa hai câu về JDK 25 (máy hiện dùng OpenJDK 17.0.21; hai thiết lập giữ để chạy được cả JDK mới). |
| R5 | `docs/project-status.md`: ngày cập nhật, kết quả chạy lại ngày 26/11, mục "Từ 25/11 tới 26/11", việc số 5 (thư mục `report/`) đã xử lý. |
| R6 | `.gitignore` thêm `mobile/.claude/` và `report/`. |

Sau khi sửa: `npm run lint`, `npx tsc -b`, `npm run build` của admin-web đều sạch.

**Chưa làm:** R7 cần tải lại `plantuml.jar` để vẽ lại sơ đồ use case.
