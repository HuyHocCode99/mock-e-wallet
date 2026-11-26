# Báo cáo tiến độ và review dự án Mock E-Wallet

Ngày lập: **22/11/2026**, cập nhật **26/11/2026** (ngày 27/45). Kế hoạch gốc: *Kế hoạch 45 ngày Mock E-Wallet* (bắt đầu 31/10/2026). Review chi tiết: [24/11](project-review-2026-11-24.md), [26/11](project-review-2026-11-26.md).

Mọi kết quả trong file này được chạy thật trong ngày ghi cạnh nó, trừ các mục ghi rõ nguồn khác (số liệu JMeter đo ngày 07/11/2026). Ngày 26/11 đã chạy lại: backend 340/340 (gồm E2E trên Docker), mobile 50/50, admin-web lint, typecheck và build sạch.

## 1. Tóm tắt

- **Khối lượng: xong khoảng 95% kế hoạch, sớm hơn lịch.** Cả 5 giai đoạn (P1–P5) và buffer đã có sản phẩm. Kế hoạch lẽ ra đang ở giữa Phase 3.
- **Kiểm thử đều xanh:**
  - backend 340/340 (gồm E2E Testcontainers);
  - mobile 50/50;
  - admin-web lint và build sạch.
- **Triển khai:** `docker compose up -d --build --wait` dựng đủ 5 dịch vụ ở trạng thái healthy.
- **Lỗi đã biết:** không còn lỗi mức blocker hay major. Năm phát hiện của lần review 17/11 (F01–F05) và các điểm phụ đã được sửa ở commit `89a2e68`, có test hồi quy.
- **Từ 22/11 tới 24/11:**
  - app mobile đã cài và chạy trên điện thoại thật (Xiaomi, Android 13) qua `adb reverse`;
  - admin-web thiết kế lại theo hệ "Bàn cân" (dark/light, chỉ báo cân bằng Nợ/Có); API thống kê và đối soát trả thêm `totalDebit`/`totalCredit`.
- **Từ 25/11 tới 26/11:**
  - bộ sơ đồ thiết kế `docs/diagrams` (ERD, lớp, DFD mức 0–2, trạng thái, tuần tự, hoạt động, use case, thành phần, triển khai; PlantUML và Graphviz, đường thẳng);
  - review giao diện và sửa: mobile (sheet nằm trên thanh điều hướng, một mục PIN, dòng lịch sử rõ hơn, nhãn ô nhập) và admin-web (danh sách giao dịch của ví tính cả phí, ô ngày giờ theo giờ Việt Nam, lỗi lịch tiếng Việt, nhật ký admin định dạng, kiểm tra form rule phí);
  - báo cáo đồ án bản 2 trong `report/` (A4, ảnh chụp và sơ đồ mới; thư mục không theo dõi bằng git).
- **Còn thiếu so với kế hoạch:**
  - xác nhận trọn luồng tiền (PIN, OTP, QR, chuyển tiền) trên điện thoại thật (mốc M6 mới đạt một phần);
  - test E2E tự động cho admin-web;
  - pipeline CI.

## 2. Kết quả kiểm tra ngày 22/11/2026

| Kiểm tra | Lệnh | Kết quả |
|---|---|---|
| Backend: unit, integration, đồng thời, contract, ArchUnit, E2E | `sg docker -c "mvn -o test"` (DB `mock_ewallet_test`) | **340 test, 0 fail, 0 error, 0 skip** |
| Log test không lộ dữ liệu nhạy cảm | grep `pin=`, `password=`, `Bearer ey`, `available=` | 0 kết quả |
| Mobile | `flutter analyze`, `flutter test` | Không có issue; **50/50 test** |
| Admin-web | `npm run lint`, `npm run build` | Sạch; JS 478 kB (gzip 142 kB) |
| Docker Compose | `docker compose up -d --build --wait` | app, admin-web, postgres, redis, rabbitmq đều **healthy** |
| Kiểm nhanh stack Docker | `curl` | readiness 200; admin-web 200; `/actuator/env` bị chặn; app chạy bằng user 10001 (không phải root); chỉ publish 8080 và 8081 |

Sau khi kiểm, stack Docker đã được `docker compose stop` (giữ nguyên dữ liệu volume).

**Quy mô mã nguồn:**
- **Backend:** 243 file Java chính (khoảng 12.500 dòng) và 51 file test (303 phương thức `@Test`, một số test có nhiều trường hợp).
- **Mobile:** khoảng 5.400 dòng Dart.
- **Migration:** 6 migration Flyway, từ V1 tới V6.

## 3. Tiến độ theo kế hoạch 45 ngày

### 3.1 Theo giai đoạn

| Giai đoạn (ngày theo kế hoạch) | Trạng thái | Bằng chứng |
|---|---|---|
| P1: DB và core setup (1–6) | ✅ Xong | V1 có CHECK `balance >= 0`, `amount > 0`, UNIQUE cho idempotency key; trigger ledger append-only; `LedgerTriggerTest` |
| P2: MVP và locking (7–18) | ✅ Xong | JWT và refresh token xoay vòng; cash-in/out; P2P; `PESSIMISTIC_WRITE` theo thứ tự UUID; idempotency; test đồng thời; Testcontainers |
| P3: Mobile và web (19–28) | 🟡 Gần xong | App Flutter và admin-web gọi API thật; QR có chữ ký và TTL; OTP lưu HMAC. Đã chạy trên điện thoại thật (24/11: mới tới màn hình đăng nhập, luồng tiền chưa xác nhận); admin-web thiết kế lại; chưa có E2E trình duyệt tự động |
| P4: 4 extension (29–35) | ✅ Xong | Phí/hạn mức (ledger 3 dòng); outbox → RabbitMQ; webhook ký HMAC, có retry, backoff và DLQ; scheduled transfer |
| Buffer (36–40) | ✅ Xong | Kiểm toán transaction (F1–F7), rà soát SOLID và ArchUnit, review 17/11 và các bản sửa ngày 21/11 |
| P5: JMeter và Docker (41–45) | ✅ Xong | `docs/performance.md` (4 kịch bản, số đo thật); Dockerfile multi-stage chạy non-root; compose 5 dịch vụ; README; báo cáo Word ở `report/` |

### 3.2 Theo mốc kỹ thuật

| Mốc | Tiêu chí | Trạng thái |
|---|---|---|
| M1: Schema ổn định | Migration chạy sạch từ DB rỗng; constraint có test | ✅ E2E dựng PostgreSQL mới tinh rồi chạy Flyway V1–V6 |
| M2: Ledger cân bằng | debit = credit cho mọi giao dịch | ✅ Trigger kiểm lúc COMMIT; đối soát kiểm 6 điều kiện (a–f) |
| M3: Chống race condition | Test 100 thread pass | ✅ Có test 100 lệnh hai chiều và test rút cạn ví |
| M4: Idempotency | Trùng key không tạo thêm giao dịch | ✅ Test song song; JMeter D: 50 request → đúng +1 giao dịch |
| M5: MVP hoàn chỉnh | API MVP và integration test xanh | ✅ |
| M6: End-to-end | App và web gọi API thật | 🟡 Web: đã kiểm thủ công trên trình duyệt. Mobile: bản web, widget test và **đã chạy trên điện thoại thật** (22/11); luồng PIN/OTP/QR/chuyển tiền trên máy **chưa được xác nhận** |
| M7: Extension xong | Regression MVP vẫn xanh | ✅ 340/340 |
| M8: Code freeze | Không còn bug blocker hay major | ✅ Không còn phát hiện mở ở mức P1/P2 |
| M9: Load test pass | Bất biến số dư giữ nguyên dưới tải | ✅ 4 kịch bản JMeter: tổng mọi ví = 0, không ví âm, đối soát `ok` (đo 07/11) |
| M10: Deploy | `docker compose up` chạy toàn bộ stack | ✅ Chạy lại ngày 22/11, cả 5 dịch vụ healthy |

### 3.3 Điểm làm khác kế hoạch (có chủ đích)

| Kế hoạch | Thực tế | Lý do |
|---|---|---|
| ShedLock cho scheduled transfer | `FOR UPDATE SKIP LOCKED` + khóa lại dòng + `uq_tx_sched_run` | Không thêm dependency; an toàn nhiều instance ở mức từng dòng, có test hai instance chạy cùng lúc |
| JMeter 200 thread × 50 vòng, 20 ví | 4 kịch bản, tới 500 luồng / 60 s | Thêm hot wallet (B), rút cạn (C), trùng key (D). Không có kịch bản vòng tròn A→B→C→A riêng; kịch bản A (nhiều → nhiều, có cặp ngược chiều) đã bao phủ nguy cơ deadlock |
| OTP lưu BCrypt | OTP lưu HMAC-SHA256 có secret | Chỉ có 10^6 mã: nếu lộ Redis, BCrypt vẫn dò ngược offline được (chỉ chậm hơn); HMAC có secret thì không dò được khi không có `OTP_SECRET`. Mã chỉ sống 5 phút |
| Redis "chỉ khi cần" | Redis cho rate limit (login, PIN, OTP) | Đúng phạm vi kế hoạch cho phép (rate limit OTP); Redis không chứa dữ liệu tiền |

## 4. Review: những gì đã đúng

- **Tiền:**
  - Chỉ dùng `BigDecimal` / `NUMERIC(19,4)`. Grep không thấy `double`/`float` nào dùng cho tiền; client dùng BigInt.
  - Mọi thay đổi số dư có bút toán kép. Trigger chặn sửa/xóa ledger và chặn giao dịch lệch.
- **Đồng thời:**
  - Khóa ví theo thứ tự UUID; `lock_timeout = 5s`.
  - Idempotency claim nằm trong cùng transaction với tiền.
  - Mọi job nền dùng SKIP LOCKED.
- **Ranh giới transaction:**
  - PIN, OTP, DNS, HTTP và RabbitMQ đều nằm ngoài `@Transactional`; grep không thấy vi phạm.
  - Sự kiện đi qua outbox.
- **Kiến trúc:** modular monolith có ranh giới được ArchUnit cưỡng chế. OpenAPI contract được test kiểm.
- **Bảo mật:**
  - JWT, refresh token xoay vòng và phát hiện reuse.
  - Admin bảo vệ 3 lớp, kiểm lại trong DB.
  - Rate limit đếm trước khi kiểm.
  - Secret webhook mã hóa AES-GCM; SSRF guard.
  - Log không chứa PIN, token, secret hay số dư.

## 5. Phát hiện của review lần này

Không có lỗi mới ở mức P1 hay P2. Lần này chỉ sửa tài liệu bị cũ so với code:

| # | Phát hiện | Xử lý |
|---|---|---|
| D1 | `known-limitations.md` mục 2.5 vẫn ghi "log có số dư khi thiếu tiền", trong khi lỗi này đã sửa ở `89a2e68` | Đã xóa mục |
| D2 | Bảng phạm vi nghiệp vụ trong `known-limitations.md` chưa nói chống trùng theo từng người nhận | Đã cập nhật |
| D3 | `defense-qa.md` ghi 336 test backend | Đã sửa thành 340 |

**Trạng thái các phát hiện cũ:**

| ID | Nội dung | Trạng thái |
|---|---|---|
| F01 | OTP đã dùng không gắn với nội dung lệnh | ✅ Sửa và có test (`consumedOtpDoesNotAuthorizeOtherContentAfterARollback`) |
| F02 | Xin OTP song song vượt giới hạn | ✅ Sửa và có test (`parallelOtpRequestsDoNotExceedTheQuota`) |
| F03 | Admin-web xóa phiên khi refresh lỗi tạm | ✅ Đã sửa; chưa có test tự động (admin-web chưa có bộ test) |
| F04 | Thông báo mất hoặc trùng khi lỗi một phần | ✅ Sửa và có test (`partialFailureRedeliveryNotifiesOnlyTheRecipientsLeft`) |
| F05 | Fetch không có thời hạn chờ | ✅ Đã sửa; chưa có test tự động |
| – | OTP chuyển một lần dùng được để tạo lịch | ✅ Thêm `OtpPurpose.SCHEDULE`, có test |
| – | Log có số dư | ✅ Đã sửa |
| – | Tra cứu nhanh báo "không có" khi lỗi mạng | ✅ Đã sửa |

## 6. Việc còn lại, theo thứ tự ưu tiên

1. **Chạy trọn luồng tiền trên điện thoại thật** (mốc M6): đăng nhập → số dư → quét QR → PIN/OTP → chuyển tiền. App đã chạy trên máy qua `adb reverse tcp:8080 tcp:8080` (cách làm: `docs/run-in-vscode.md`); chỉ còn xác nhận luồng. Rút cáp sẽ mất `adb reverse`; mạng có cách ly máy khách thì không dùng được Wi-Fi debugging.
2. **Test tự động cho admin-web:**
   - unit test cho `apiClient.ts` (refresh lỗi tạm, timeout, single-flight);
   - một vài kịch bản E2E trình duyệt (đăng nhập, khóa user, hoàn tiền).
   - Cần chọn thư viện test, nên phải được bạn duyệt trước (quy tắc 7).
3. **CI** (GitHub Actions):
   - `mvn test` với Testcontainers;
   - lint/build admin-web;
   - `flutter analyze/test`.
4. **Chạy lại `docs/demo-script.md`** trên bản mới nhất trước khi bảo vệ. Lần chạy thật gần nhất là 07/11, trước khi có giao diện mới và purpose OTP `SCHEDULE`.
5. ~~Quyết định cho thư mục `report/`~~: đã thêm vào `.gitignore` ngày 26/11 (file nhị phân lớn, giữ ngoài git).
6. **Chưa đo lại JMeter sau các thay đổi ngày 21/11.** Các thay đổi đó không chạm đường nóng của chuyển tiền: OTP chỉ áp dụng trên ngưỡng, notification chạy sau commit. Vì vậy đây là tùy chọn, chỉ cần nếu muốn số liệu mới cho báo cáo.

## 7. Rủi ro khi bảo vệ đồ án

| Rủi ro | Giảm thiểu |
|---|---|
| Demo mobile trên thiết bị thật lỗi (camera, mạng LAN, CORS) | Thử trước ít nhất 1 ngày; dự phòng bằng bản `mobile-web` (cổng 5174) |
| DB test tích lũy dữ liệu nên số liệu dashboard "lạ" | Demo trên stack Docker sạch (`docker compose up` với volume mới) |
| Câu hỏi "vì sao không dùng ShedLock / Kafka / microservices" | Đã có lập luận trong `design-decisions.md` và `defense-qa.md` |
| Hỏi về giới hạn (token 15 phút, hot row SYSTEM_CASH) | `known-limitations.md` ghi thẳng hạn chế, hiện trạng và hướng cải tiến |
