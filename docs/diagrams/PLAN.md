# Kế hoạch bộ sơ đồ thiết kế (chờ duyệt)

Ngày: 24/11/2026. Commit khảo sát: `bb27dea` (`main`). Chưa vẽ sơ đồ nào. File này sẽ được thay bằng `README.md` (mục lục) khi vẽ xong.

---

## 0. Khảo sát

### 0.1 Đã xem những gì

| Nguồn | Kết quả |
|---|---|
| `docs/wallet_context_document.md` mục 4 | Schema 10 bảng. **So từng dòng (bỏ khoảng trắng, chú thích) với `V1__init_schema.sql`: khớp hoàn toàn**, chỉ khác `BEGIN;`/`COMMIT;` |
| Migration V2–V6 | Thêm 3 bảng: `processed_events` (V2), `admin_audit_log` (V5), `refresh_tokens` (V6). Thêm cột: `scheduled_transfers.consecutive_failures` (V4), `webhook_endpoints.previous_secret_encrypted/previous_secret_expires_at` (V5). Thêm index `uq_tx_reversal_of` (V5), `idx_outbox_processing` (V2) |
| Mã nguồn `com.mockwallet` | 243 file Java, 8 module: `auth`, `wallet`, `transaction`, `ledger`, `notification`, `webhook`, `infrastructure`, `loadtest` (chỉ seeder cho load test) |
| Controller | 18 controller, 53 endpoint (danh sách ở 0.4) |
| Enum trạng thái | Xem 0.3 |
| `docker-compose.yml` | 5 service: `postgres`, `redis`, `rabbitmq`, `app`, `admin-web`; mạng `backend` (internal) và `edge`; volume `pgdata`, `redisdata`, `rabbitmqdata`; publish 8080 (app) và 8081 (admin-web) |
| `docs/architecture.md` | **Đã có** 1 flowchart module, 1 ERD, 1 sơ đồ tuần tự, 3 sơ đồ trạng thái (Task 22) |

### 0.2 Trạng thái chức năng

| Chức năng | Trạng thái | Ghi chú |
|---|---|---|
| Đăng ký, đăng nhập, JWT, refresh token xoay vòng, đăng xuất mọi thiết bị | ✅ Đã cài đặt | |
| Đặt/đổi PIN, chống brute-force PIN và đăng nhập (Redis) | ✅ | |
| OTP cho chuyển tiền/rút tiền/tạo lịch lớn | ✅ | Gửi SMS là **giả lập** (`DevLogOtpSender` in log, `NoDeliveryOtpSender`) |
| Xem số dư, lịch sử (keyset) | ✅ | |
| Nạp/rút tiền | ✅ | **Mô phỏng**: đối ứng ví `SYSTEM_CASH`, không gọi ngân hàng nào |
| Chuyển tiền P2P, QR có chữ ký | ✅ | |
| Phí và hạn mức | ✅ | |
| Chuyển tiền định kỳ | ✅ | Dùng `FOR UPDATE SKIP LOCKED`, không dùng ShedLock như roadmap |
| Hoàn tiền (admin) | ✅ | |
| Đối soát (API + job đêm) | ✅ | |
| Outbox → RabbitMQ → consumer thông báo | ✅ | Kênh gửi thông báo là **giả lập** (`NotificationSender` chỉ ghi log) |
| Webhook merchant (HMAC, retry, tự tắt) | ✅ | |
| Admin API + admin-web, nhật ký admin | ✅ | |
| App Flutter | 🟡 | Chạy được trên điện thoại thật; luồng tiền trên máy chưa xác nhận |
| Docker Compose, actuator health | ✅ | |
| Đóng tài khoản / đóng ví (`CLOSED`) | ❌ Chưa làm | Trạng thái có trong schema và enum, không có API nào chuyển sang |
| CI, test tự động admin-web, E2E trình duyệt | ❌ Chưa làm | |

### 0.3 Trạng thái thật trong code (nguồn cho sơ đồ trạng thái)

| Vòng đời | Giá trị trong schema/enum | Thực tế code ghi |
|---|---|---|
| `transactions.status` | PENDING, COMPLETED, FAILED, REVERSED | Ghi thẳng `COMPLETED` trong cùng transaction với bút toán (`DoubleEntryBooker`, `ReversalService`); `COMPLETED → REVERSED` qua `Transaction.markReversed()`. **PENDING và FAILED không bao giờ được ghi** |
| `idempotency_keys.status` | IN_PROGRESS, COMPLETED, FAILED | INSERT `IN_PROGRESS` rồi `COMPLETED` **trong cùng một transaction**, nên bên ngoài chỉ thấy `COMPLETED`. Lỗi thì cả hai cùng rollback. **FAILED không bao giờ được ghi** |
| `scheduled_transfers.status` | ACTIVE, PAUSED, COMPLETED, CANCELLED, FAILED | Đủ 5, qua `pause/cancel/resume/recordSuccess/recordFailure/markMissed` |
| `outbox_events.status` | PENDING, PROCESSING, PUBLISHED, FAILED | Đủ 4, kèm backoff, phục hồi PROCESSING quá hạn, admin gửi lại FAILED |
| `users.status` | ACTIVE, LOCKED, CLOSED | ACTIVE ↔ LOCKED (admin). CLOSED chỉ được kiểm tra, không có đường vào |
| `wallets.status` | ACTIVE, FROZEN, CLOSED | ACTIVE ↔ FROZEN (admin). CLOSED như trên |
| `refresh_tokens` | `revoked_at` + `revoke_reason` (ROTATED, LOGOUT, LOGOUT_ALL, REUSE, ACCOUNT_LOCKED) | Đủ, không nằm trong danh sách brief nhưng đáng vẽ (xem mục 2) |

### 0.4 Endpoint thật (53)

`auth`: `POST /api/v1/auth/{register,login,refresh,logout,logout-all,pin}`, `POST /api/v1/otp/request`.
`wallet`: `GET /api/v1/wallet`, `GET /api/v1/wallet/qr`, `POST /api/v1/wallet/qr/verify`, `POST /api/v1/wallet/{cash-in,cash-out}`, `GET /api/v1/wallet/transactions`, `GET /api/v1/transactions/{id}`, `GET /api/v1/fees/quote`.
`transfer`: `POST /api/v1/transfers`; lịch: `POST|GET /api/v1/scheduled-transfers`, `GET …/{id}`, `POST …/{id}/{pause,resume,cancel}`.
`merchant`: `GET|POST /api/v1/merchant/webhooks`, `POST …/{id}/{rotate-secret,enable}`, `DELETE …/{id}`.
`admin` (26): users (list, detail, lock, unlock, role), wallets (detail, freeze, unfreeze), transactions (list, detail, stats, reverse), reconciliation, fee-rules/limit-rules (list, create, update), scheduled-transfers (list, cancel), outbox (list, summary, requeue, requeue-failed), audit-log.

---

## 1. Điểm lệch và giả định cần bạn xác nhận

Theo nguyên tắc 3, tôi **chưa tự chọn bên nào** cho các điểm dưới đây.

| # | Điểm lệch | Đề xuất của tôi |
|---|---|---|
| L1 | Brief và tài liệu ngữ cảnh nói **10 bảng**; DB thật có **13 bảng** (thêm `processed_events`, `admin_audit_log`, `refresh_tokens`) và vài cột mới từ V4/V5. | ERD vẽ **13 bảng**, ghi rõ bảng/cột nào đến từ migration nào. Tài liệu ngữ cảnh giữ nguyên (nó mô tả V1). |
| L2 | `transactions.status` có PENDING/FAILED trong schema nhưng code không bao giờ ghi. | Vẽ đủ 4 trạng thái; PENDING và FAILED là nét đứt, nhãn "dự phòng, chưa dùng". Đường chính: tạo → `COMPLETED` → `REVERSED`. |
| L3 | `idempotency_keys.status` có FAILED nhưng không dùng; `IN_PROGRESS` không bao giờ được commit. | Vẽ IN_PROGRESS → COMPLETED bên trong ranh giới transaction; FAILED nét đứt "dự phòng". |
| L4 | `users`/`wallets` có `CLOSED` nhưng không có đường chuyển nào. | Vẽ CLOSED nét đứt, nhãn "chưa có chức năng". |
| L5 | Brief gợi ý tác nhân ngoài "Hệ thống ngân hàng liên kết". Code **không có**: nạp/rút là bút toán với `SYSTEM_CASH`; `LINKED_BANK` chỉ là nhãn đối tác trong lịch sử và context OTP. | DFD mức 0: **không** vẽ ngân hàng như tác nhân thật. Có thể thêm một tác nhân nét đứt "Ngân hàng liên kết (dự kiến)" để giải thích phạm vi, nếu bạn muốn. |
| L6 | Kênh SMS (OTP) và kênh push/SMS (thông báo) đều giả lập bằng log. | Vẽ "Nhà cung cấp SMS/Push" là tác nhân **dự kiến** (nét đứt); luồng thật dừng ở `OtpSender`/`NotificationSender`. |
| L7 | Roadmap ghi ShedLock cho lịch hẹn giờ; code dùng `FOR UPDATE SKIP LOCKED` (đã ghi là lệch có chủ đích trong `project-status.md`). | Sơ đồ theo code; ghi chú lý do. |
| L8 | `docs/architecture.md` đã có ERD/tuần tự/trạng thái. Hai bộ sơ đồ sẽ dễ lệch nhau. | Sau khi vẽ xong, thay các sơ đồ trong `architecture.md` bằng link sang `docs/diagrams/` (giữ lại flowchart module ngắn). Cần bạn đồng ý vì đó là sửa tài liệu cũ. |

---

## 2. Danh mục sơ đồ đề xuất

Quy ước chung cho mọi file (cập nhật 24/11: chuyển từ Mermaid sang **PlantUML** theo yêu cầu):
- Mã nguồn `docs/diagrams/src/*.puml` (và `*.dot` cho ERD mức khái niệm), ảnh `docs/diagrams/img/*.svg` sinh bằng `plantuml.jar` + Graphviz; file `.md` nhúng ảnh và link mã nguồn. Kiểu dùng chung ở `src/_style.iuml`.
- Kiểu trình bày theo hai mẫu người dùng cung cấp (25/11): ERD kiểu Chen (hình thoi quan hệ, gạch chân khóa chính); sơ đồ lớp UML cổ điển (hộp vàng `#FEFECE`, viền `#A80036`, liên kết có vai trò và bản số).
- **Đường nối chỉ gồm đoạn thẳng và góc vuông** (`skinparam linetype ortho`, cần Graphviz).
- **Đã cài đặt:** viền liền. **Dự kiến / chưa dùng:** viền nét đứt (`#line.dashed`) + chữ "(dự kiến)" hoặc "(dự phòng)" trong nhãn.
- Định danh kỹ thuật giữ tiếng Anh, nhãn mô tả tiếng Việt.
- Mỗi file có 5 phần: mục đích và cách đọc → sơ đồ → giải thích → điểm cần nhấn mạnh khi bảo vệ → nguồn đã dùng.

| File | Nội dung | Số sơ đồ | Điều chỉnh so với brief và lý do |
|---|---|---|---|
| `01-erd.md` | Tổng quan 13 bảng (chỉ PK/FK và lực lượng); 3 sơ đồ chi tiết: (a) lõi tiền tệ: `users`, `wallets`, `transactions`, `ledger_entries`, `idempotency_keys`; (b) luật và lịch: `fee_rules`, `limit_rules`, `scheduled_transfers`; (c) bất đồng bộ, bảo mật, kiểm toán: `outbox_events`, `processed_events`, `webhook_endpoints`, `refresh_tokens`, `admin_audit_log`. Bảng ghi chú ràng buộc không vẽ được (CHECK, trigger append-only, trigger cân bằng lúc COMMIT, `uq_tx_sched_run`, `uq_tx_reversal_of`, ví SYSTEM không có user). | 4 | 13 bảng thay vì 10 (L1) |
| `02-class.md` | Tổng quan ranh giới module (chỉ interface ở ranh giới: `UserQueryService`, `WalletService`, `LedgerService`, `IdempotencyService`, `OutboxService`, `WebhookEventService`, `AdminAuditService`). Chi tiết: `auth`; `wallet`; `ledger`; `transaction` tách 3 sơ đồ (chuyển tiền và nạp/rút; lịch hẹn giờ; phí, hạn mức, hoàn tiền); `infrastructure` (idempotency, security, outbox, audit); `notification` + `webhook`. | 9 | Tách `transaction` thành 3 vì module này có hơn 70 lớp |
| `03-dfd.md` | Mức 0 (ngữ cảnh); mức 1 với 6 tiến trình: 1.0 Quản lý tài khoản và phiên; 2.0 Quản lý ví; 3.0 Xử lý giao dịch; 4.0 Lịch chuyển tiền; 5.0 Thông báo và webhook; 6.0 Quản trị và đối soát. Kho D1–D13 ánh xạ 13 bảng, thêm D14 Redis (bộ đếm, OTP). Mức 2: 3.0 (3.1 xác thực PIN/OTP, 3.2 kiểm idempotency, 3.3 tính phí, 3.4 khóa ví và kiểm hạn mức, 3.5 ghi bút toán, 3.6 ghi outbox) và 5.0 (5.1 relay, 5.2 consumer, 5.3 dispatcher webhook). Bảng kiểm tra cân bằng giữa các cấp. | 4 | Thêm 4.0 tách khỏi 3.0 vì lịch có kho và tác nhân (Scheduler) riêng |
| `04-state.md` | `transactions`, `idempotency_keys`, `scheduled_transfers`, `outbox_events`, `users`, `wallets`, **thêm `refresh_tokens`** (xoay vòng, phát hiện dùng lại). | 7 | Thêm refresh token: đây là cơ chế bảo mật hội đồng hay hỏi |
| `05-sequence.md` | Đăng ký; Đăng nhập + JWT cho một request; Chuyển tiền P2P (alt: thiếu tiền, trùng key khác nội dung, replay); Nạp/rút; Hoàn tiền; Outbox → RabbitMQ → consumer; Webhook (ký HMAC, retry); Scheduler chạy lệnh. Ranh giới `@Transactional` bằng `rect`. | 8 | Đúng như brief. Có thể thêm "Refresh token" nếu bạn muốn (sơ đồ trạng thái đã đủ ý) |
| `06-activity.md` | Chuyển tiền (có swimlane Client / Facade / Service trong transaction / DB); Đăng nhập + chống brute-force; Xử lý lệnh hẹn giờ (misfire, ONCE trễ quá 6h, tự PAUSE sau 3 lần lỗi); Poller outbox; Đối soát. | 5 | Đúng như brief |
| `07-usecase.md` | Actor: Khách, Người dùng, Merchant (kế thừa Người dùng: role MERCHANT vẫn dùng mọi API của người dùng đã đăng nhập), Quản trị viên, Scheduler (hệ thống), Hệ thống của merchant (nhận webhook). Tách tổng quan + 2 sơ đồ chi tiết (người dùng; quản trị) để dưới 25 nút. Bảng đặc tả 6 use case: Chuyển tiền, Nạp tiền, Tạo lịch chuyển tiền, Hoàn tiền, Khóa tài khoản, Đối soát. | 3 | |
| `08-component.md` | Thành phần logic (module + phụ thuộc cho phép, theo quy tắc ArchUnit); giao diện Flutter / admin-web / REST; triển khai theo `docker-compose.yml` (5 container, 2 mạng, 3 volume, cổng). Phần dự kiến (CI, nhà cung cấp SMS/push, ngân hàng) nét đứt. | 3 | |
| `README.md` | Mục lục: sơ đồ, mục đích, nguồn, trạng thái (khớp code / dự kiến), danh sách điểm lệch tồn đọng. | | |

**Không đề xuất thêm** sơ đồ giao tiếp (communication diagram): nó trùng thông tin với sơ đồ tuần tự, chỉ khác cách bày.
**Không bỏ** sơ đồ nào trong khung của brief: mỗi loại trả lời một câu hỏi khác nhau của hội đồng.

---

## 3. Kiểm tra chất lượng

Công cụ render (đã được duyệt, không thêm vào dự án): `plantuml-1.2026.9.jar` tải từ Maven Central (SHA-1 đã đối chiếu) và Graphviz (`sudo apt install graphviz`, do bạn cài). Ban đầu dùng Mermaid 11.4.1; đã đổi sang PlantUML ngày 24/11 vì cần đường nối thẳng, vuông góc.

Mỗi nhóm:
- render toàn bộ `.puml` ra SVG, quét lỗi cú pháp và soi ảnh;
- đối chiếu ERD với migration (bảng, cột, FK) bằng script;
- đối chiếu tên lớp và phương thức trong sơ đồ lớp và tuần tự với code;
- kiểm tra tên nhất quán giữa các sơ đồ và bảng cân bằng DFD.

## 4. Thực hiện sau khi duyệt

Nhánh `docs/diagrams`, 4 nhóm, mỗi nhóm một commit, dừng lại sau mỗi nhóm cho bạn xem:
A. ERD + sơ đồ lớp. B. DFD. C. Trạng thái + tuần tự + hoạt động. D. Use case + thành phần + README.

---

## 5. Sinh lại ảnh từ mã nguồn

Cần Java 17 (đã có), Python 3, Graphviz (`sudo apt install graphviz`) và `plantuml.jar` (bản đã dùng: 1.2026.9 từ Maven Central, không nằm trong repo).

```bash
cd docs/diagrams && java -jar /đường/dẫn/plantuml.jar -tsvg -o ../img src/0*.puml
```

```bash
cd docs/diagrams && python3 src/gen_erd.py && for f in 01-erd-core 01-erd-extensions; do dot -Tsvg src/$f.dot -o img/$f.svg; done
```

- `gen_erd.py` đọc cột, khóa chính, khóa ngoại thẳng từ `src/main/resources/db/migration/V*.sql`; chỉ động từ quan hệ và bản số được khai báo tay trong script.
- ERD mức khái niệm (kiểu Chen, có hình thoi quan hệ) dùng Graphviz DOT vì PlantUML không vẽ hình thoi có chữ và `@startdot` bị tắt theo cấu hình bảo mật mặc định của PlantUML.
- Kiểm tra cài đặt Graphviz: `java -jar plantuml.jar -testdot` phải in "Installation seems OK". Nếu thiếu Graphviz, PlantUML tự dùng layout Smetana và **đường sẽ cong**.
- Tên sau `@startuml` quyết định tên file ảnh: hai file `.puml` trùng tên sẽ ghi đè ảnh của nhau.
