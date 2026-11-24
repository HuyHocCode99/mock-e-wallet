# Bộ sơ đồ thiết kế Mock E-Wallet

Bộ sơ đồ phục vụ báo cáo đồ án và bảo vệ: 8 loại, **49 sơ đồ**, mọi sơ đồ vẽ theo code và migration thật. Mỗi file `.md` có 5 phần: mục đích và cách đọc → sơ đồ → giải thích → điểm cần nhấn mạnh khi bảo vệ → nguồn đã dùng.

Ngày hoàn thành: 25/11/2026, theo commit trên nhánh `docs/diagrams`.

## 1. Mục lục

| File | Sơ đồ | Mục đích | Nguồn dữ liệu | Trạng thái |
|---|---|---|---|---|
| [01-erd.md](01-erd.md) | 2 ERD khái niệm (kiểu Chen) + 3 lược đồ vật lý | Dữ liệu lưu ở đâu, quan hệ, ràng buộc DB | Migration V1–V6 (cột đọc tự động) | Khớp code |
| [02-class.md](02-class.md) | 3 sơ đồ lớp miền + 10 sơ đồ theo module | Entity, thuộc tính, phương thức; module và quy tắc gọi nhau | `src/main/java`, `import`, `ArchitectureTest` | Khớp code |
| [03-dfd.md](03-dfd.md) | Mức 0, mức 1 (3 trang), mức 2 cho 3.0 và 5.0 | Dữ liệu chảy giữa tác nhân, tiến trình, kho | Service, repository, cấu hình | Khớp code; SMS/Push dự kiến |
| [04-state.md](04-state.md) | 6 sơ đồ (7 vòng đời) | Trạng thái và điều kiện chuyển | CHECK trong migration, enum, phương thức đổi trạng thái | Khớp code; trạng thái chưa dùng vẽ nét đứt |
| [05-sequence.md](05-sequence.md) | 8 luồng | Thứ tự gọi, ranh giới transaction, nhánh lỗi | Controller, facade, service, `ErrorCode` | Khớp code |
| [06-activity.md](06-activity.md) | 5 thuật toán | Điểm quyết định, điểm rollback | Service, job, `application.yml` | Khớp code |
| [07-usecase.md](07-usecase.md) | Tổng quan + 2 chi tiết + 6 bảng đặc tả | Ai làm được gì | Endpoint, `SecurityConfig`, `router.dart` | Khớp code; SMS/Push dự kiến |
| [08-component.md](08-component.md) | Thành phần logic, client ↔ API, triển khai | Khối hệ thống và cách chạy | `docker-compose.yml`, `Dockerfile`, cấu trúc client | Khớp code; TLS proxy, CI dự kiến |

Mã nguồn sơ đồ ở [`src/`](src/), ảnh SVG ở [`img/`](img/).

## 2. Quy ước chung

- **Công cụ:** PlantUML (`.puml`) cho sơ đồ lớp, ERD vật lý, trạng thái, tuần tự, hoạt động, use case, thành phần. Graphviz DOT (`.dot`) cho ERD kiểu Chen và DFD, vì PlantUML không vẽ được hình thoi có chữ, và chế độ nhúng DOT (`@startdot`) bị tắt trong cấu hình bảo mật mặc định. Cả hai đều dàn trang bằng Graphviz.
- **Đường nối:** chỉ gồm đoạn thẳng và góc vuông (`linetype ortho`), trừ DFD. DFD dùng đoạn thẳng có thể chéo (`polyline`): Graphviz không đặt được nhãn luồng dữ liệu trên đường vuông góc mà không đè nhau.
- **Màu:** lớp, trạng thái, tuần tự, hoạt động, use case dùng kiểu UML cổ điển (nền `#FEFECE`, viền `#A80036`); ERD và DFD nền trắng. Kiểu chung ở [`src/_style.iuml`](src/_style.iuml).
- **Đã cài đặt / dự kiến:** phần chưa có vẽ **nét đứt** kèm chữ "(dự kiến)", "(dự phòng, chưa dùng)" hoặc "(chưa có chức năng)". Trong ERD khái niệm, nét chấm kèm "(không FK)" là quan hệ nghiệp vụ không có khóa ngoại.
- **Tên:** định danh kỹ thuật (bảng, lớp, enum, endpoint) giữ tiếng Anh và giống hệt code; nhãn mô tả bằng tiếng Việt. Cùng một bảng, lớp, trạng thái luôn có đúng một tên trên mọi sơ đồ.

## 3. Phần đã cài đặt và phần dự kiến

| Chức năng | Trạng thái | Thể hiện trên sơ đồ |
|---|---|---|
| Đăng ký, đăng nhập, JWT, refresh token xoay vòng, PIN, OTP | Đã cài đặt | Vẽ thường |
| Số dư, lịch sử, QR, báo giá phí | Đã cài đặt | Vẽ thường |
| Nạp, rút, chuyển tiền, phí, hạn mức | Đã cài đặt (nạp/rút là mô phỏng, đối ứng `SYSTEM_CASH`) | Vẽ thường; không có tác nhân "ngân hàng" |
| Lịch chuyển tiền | Đã cài đặt | Vẽ thường |
| Hoàn tiền, đối soát, admin, nhật ký admin | Đã cài đặt | Vẽ thường |
| Outbox → RabbitMQ → consumer, webhook merchant | Đã cài đặt | Vẽ thường |
| Gửi OTP và thông báo qua SMS/Push | **Dự kiến**: hiện `DevLogOtpSender`, `NotificationSender` chỉ ghi log | Tác nhân nét đứt |
| Màn hình quản lý webhook cho merchant | **Chưa có**: merchant dùng REST API (curl, Swagger ở profile dev) | Ghi chú "chỉ qua REST API" |
| Đóng tài khoản / đóng ví (`CLOSED`) | **Chưa có** chức năng | Trạng thái nét đứt |
| `transactions.status` `PENDING`/`FAILED`, `idempotency_keys.status` `FAILED` | Có trong schema, **code không ghi** | Trạng thái nét đứt "(dự phòng)" |
| Reverse proxy TLS, CI | **Dự kiến** | Node nét đứt ở sơ đồ triển khai |

## 4. Điểm lệch giữa tài liệu và code

### 4.1 Đã thống nhất (duyệt ngày 24/11/2026)

| # | Điểm lệch | Cách xử lý trong sơ đồ |
|---|---|---|
| L1 | Brief và `wallet_context_document.md` nói 10 bảng; DB có 13 (V2 `processed_events`, V5 `admin_audit_log`, V6 `refresh_tokens`) | ERD vẽ 13 bảng, ghi rõ migration. `wallet_context_document.md` khớp **từng dòng** với V1 nên không phải sai, chỉ chưa nói tới V2–V6 |
| L2 | `transactions.status` có `PENDING`/`FAILED` nhưng code ghi thẳng `COMPLETED` | Nét đứt "(dự phòng)" |
| L3 | `idempotency_keys.status` `FAILED` không dùng; `IN_PROGRESS` không bao giờ được commit | Vẽ `IN_PROGRESS` bên trong khung transaction; `FAILED` nét đứt |
| L4 | `CLOSED` của user và ví không có đường chuyển | Nét đứt "(chưa có chức năng)" |
| L5 | Không có hệ thống ngân hàng liên kết trong code | Không vẽ thành tác nhân |
| L6 | SMS/Push chỉ ghi log | Tác nhân nét đứt "(dự kiến)" |
| L7 | Roadmap ghi ShedLock; code dùng `FOR UPDATE SKIP LOCKED` | Vẽ theo code |
| L8 | `architecture.md` có bộ sơ đồ Mermaid riêng | Đã thay bằng ảnh và link sang thư mục này |

### 4.2 Phát hiện khi đối chiếu (đã sửa trong sơ đồ)

| Ở đâu | Suy đoán ban đầu | Code thật |
|---|---|---|
| ERD | `ledger_entries` không có `updated_at` | Có cột, chỉ không có trigger cập nhật |
| Sơ đồ lớp | Vài phương thức có `MANDATORY` | `MANDATORY` đặt ở **cấp lớp** trên 7 lớp (`WalletServiceImpl`, `IdempotencyServiceImpl`, `LedgerServiceImpl`, `DoubleEntryBooker`, `TransactionEvents`, `OutboxServiceImpl`, `WebhookEventServiceImpl`) |
| Sơ đồ lớp | `WalletController.getWallet` | `myWallet` |
| Trạng thái refresh token | Token `ROTATED` bị dùng lại thì chuyển `REUSE` | `revokeFamily` chỉ thu hồi dòng còn hiệu lực: token **đang ACTIVE** cùng family chuyển `REUSE`, dòng `ROTATED` giữ nguyên |
| Tuần tự hoàn tiền | Chèn giao dịch REVERSAL rồi mới trừ/cộng | Trừ/cộng số dư trước (lấy `balance_after`), rồi chèn giao dịch và bút toán |
| Trạng thái | Khóa cấu hình `app.refresh-token.*` | `app.auth.refresh-token.*` |

### 4.3 Còn tồn đọng (cần bạn quyết định, không ảnh hưởng tính đúng của sơ đồ)

- `wallet_context_document.md` mới mô tả V1. Có thể thêm một đoạn ngắn liệt kê V2–V6, hoặc giữ nguyên và trỏ sang `01-erd.md`.
- Các giá trị trạng thái chưa dùng (L2–L4): giữ trong schema để mở rộng, hay bỏ bằng migration mới. Sơ đồ hiện ghi đúng hiện trạng.

## 5. Kiểm tra chất lượng (đã chạy thật)

| Kiểm tra | Cách làm | Kết quả |
|---|---|---|
| Cú pháp, render | `plantuml.jar` 1.2026.9 + Graphviz 2.43; `dot -Tsvg` cho file `.dot`; quét SVG tìm "syntax error" | 49/49 ảnh render, 0 lỗi |
| ERD so với migration | Script so bảng, cột, tên FK giữa `.puml` và V1–V6; ERD Chen đọc cột thẳng từ migration | 13/13 bảng, mọi cột, 18/18 FK |
| Sơ đồ lớp so với code | Script tìm tên lớp và phương thức trong `src/main/java` | 120 lớp, 174 phương thức (Phần B); 152 thuộc tính/phương thức/giá trị enum (Phần A): khớp sau khi sửa 1 tên |
| Tuần tự, hoạt động, trạng thái so với code | Đọc thứ tự gọi trong service; script tìm tên lớp, phương thức, khóa cấu hình | Khớp sau khi sửa 3 chỗ ở mục 4.2 |
| Quy tắc và cân bằng DFD | `gen_dfd.py` kiểm: mọi luồng qua tiến trình; mọi tiến trình có vào/ra; mức 0 ↔ 1 và mức 1 ↔ 2 cân bằng | `checks: OK`; bảng chứng minh trong `03-dfd.md` mục 4 |
| Soi ảnh | Xem từng ảnh trong trình duyệt; chỉnh bố cục những ảnh nhãn đè nhau | Đã chỉnh: ERD tổng quan, sơ đồ lớp rộng, trạng thái outbox và lịch, DFD mức 2 của 3.0, use case tổng quan |

**Chỗ phải đoán hoặc đơn giản hóa** (đã ghi trong từng file):
- Sơ đồ lớp chỉ vẽ thuộc tính và phương thức **chính**.
- Sơ đồ tuần tự gộp một số lời gọi SQL thành một mũi tên tới PostgreSQL.
- DFD gộp nhiều mục dữ liệu trên một mũi tên.
- Hoạt động 6.1 kiểm "người gửi, người nhận ACTIVE" trước bước tính phí; trong code, trạng thái người nhận còn được kiểm lại sau khi khóa ví.

## 6. Sinh lại ảnh

Cần Java 17, Python 3, Graphviz (`sudo apt install graphviz`) và `plantuml.jar` (đã dùng bản 1.2026.9 từ Maven Central; không nằm trong repo).

```bash
cd docs/diagrams && java -jar /đường/dẫn/plantuml.jar -tsvg -o ../img src/0*.puml
```

```bash
cd docs/diagrams && python3 src/gen_erd.py && python3 src/gen_dfd.py && for f in src/*.dot; do dot -Tsvg "$f" -o "img/$(basename "$f" .dot).svg"; done
```

- `java -jar plantuml.jar -testdot` phải in "Installation seems OK". Thiếu Graphviz thì PlantUML tự chuyển sang layout Smetana và **đường sẽ cong**.
- Tên sau `@startuml` quyết định tên file ảnh: hai file trùng tên sẽ ghi đè ảnh của nhau.
- `gen_dfd.py` in `checks: OK` khi DFD đạt mọi quy tắc, và ghi lại `src/dfd-balance.md`. Bảng trong `03-dfd.md` được chép từ file này: đổi mô hình thì chép lại.

## 7. Phụ lục: 53 endpoint thật

- `auth`: `POST /api/v1/auth/{register,login,refresh,logout,logout-all,pin}`, `POST /api/v1/otp/request`.
- Ví và tra cứu: `GET /api/v1/wallet`, `GET /api/v1/wallet/qr`, `POST /api/v1/wallet/qr/verify`, `POST /api/v1/wallet/{cash-in,cash-out}`, `GET /api/v1/wallet/transactions`, `GET /api/v1/transactions/{id}`, `GET /api/v1/fees/quote`.
- Chuyển tiền và lịch: `POST /api/v1/transfers`; `POST|GET /api/v1/scheduled-transfers`, `GET …/{id}`, `POST …/{id}/{pause,resume,cancel}`.
- Merchant: `GET|POST /api/v1/merchant/webhooks`, `POST …/{id}/{rotate-secret,enable}`, `DELETE …/{id}`.
- Admin (26): users (list, detail, lock, unlock, role), wallets (detail, freeze, unfreeze), transactions (list, detail, stats, reverse), reconciliation, fee-rules/limit-rules (list, create, update), scheduled-transfers (list, cancel), outbox (list, summary, requeue, requeue-failed), audit-log.
