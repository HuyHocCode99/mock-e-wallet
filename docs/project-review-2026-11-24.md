# Review toàn dự án Mock E-Wallet (24/11/2026)

Ngày review: **24/11/2026** (ngày 25/45 của kế hoạch). Commit được review: `a0ef2c4` trên `main` (đã gồm bản thiết kế lại admin-web "Bàn cân").
Phạm vi: backend Spring Boot, migration PostgreSQL, admin-web React, app Flutter, Docker, tài liệu.

Bản review trước: `docs/project-review.md` (17/11, chưa commit). Các phát hiện F01–F05 của bản đó đã được sửa và kiểm bằng test trong commit `89a2e68`. Bản này không lặp lại chúng.

Đây là rà soát tĩnh các phần chính cộng với các kiểm tra tự động liệt kê ở mục 2. Nó không chứng nhận mọi nhánh code đều đúng.

---

## 1. Kết luận

Dự án ở trạng thái **ổn định, đủ để bảo vệ**. Mọi bộ kiểm tra tự động đều xanh; các bất biến tiền (BigDecimal, bút toán kép, khóa theo thứ tự UUID, idempotency trong cùng transaction, outbox) vẫn được giữ và có test cưỡng chế.

Lần này **không tìm thấy lỗi nghiêm trọng** về tiền hay bảo mật. Các phát hiện còn lại thuộc ba nhóm:
- **Hiệu năng:** truy vấn tổng Nợ/Có mới thêm quét toàn bộ `ledger_entries` mỗi lần mở Dashboard.
- **Tài liệu lỗi thời** sau đợt thiết kế lại và sau khi chạy app trên điện thoại.
- **Vệ sinh repo và một vài chi tiết UI nhỏ.**

---

## 2. Kết quả kiểm tra (đã chạy thật ngày 24/11/2026)

| Kiểm tra | Lệnh | Kết quả |
|---|---|---|
| Backend (gồm E2E Testcontainers) | `sg docker -c "mvn test"` | 340 test, 0 lỗi, 0 bỏ qua (exit 0) |
| admin-web lint | `npm run lint` | exit 0, không cảnh báo |
| admin-web build | `npm run build` | thành công; JS 482 KB (gzip 143 KB), CSS 43 KB (gzip 8,8 KB) |
| mobile phân tích tĩnh | `flutter analyze` | No issues found |
| mobile test | `flutter test` | 50/50 đạt |
| Môi trường | `java -version`, `mvn -v` | OpenJDK 17.0.21, Maven 3.10.0 |

Chưa có: test tự động cho admin-web, CI (GitHub Actions), E2E trình duyệt.

---

## 3. Phát hiện

Mức độ: **Cao** = sai tiền / lộ dữ liệu; **Trung bình** = ảnh hưởng vận hành hoặc demo; **Thấp** = chất lượng, tài liệu.

| # | Mức | Khu vực | Phát hiện | Đề xuất |
|---|---|---|---|---|
| R1 | Trung bình | Backend, hiệu năng | `AdminTransactionQueryService.stats` (commit `f1894ba`) chạy `SUM … FROM ledger_entries` **trên toàn bảng** mỗi lần mở Dashboard và mỗi lần đổi khoảng ngày. Với ~40 nghìn dòng là vài ms; ledger là append-only nên chi phí tăng tuyến tính mãi. `known-limitations.md` chỉ nhắc chuyện này cho job đối soát đêm. | Ghi vào `known-limitations.md`. Nếu cần nhanh hơn: chỉ tính tổng khi đổi snapshot (cache ngắn vài chục giây ở backend), hoặc giữ một dòng tổng cộng dồn cập nhật trong cùng transaction với bút toán. Cách sau thêm một hot row giống SYSTEM_CASH, nên chỉ đáng làm khi số liệu đo cho thấy cần. |
| R2 | Trung bình | Tài liệu | `docs/project-status.md` (22/11) còn ghi M6 "chưa chạy emulator/máy thật" và chưa nói tới bản thiết kế lại admin-web. Thực tế 22/11 app đã cài và mở trên Xiaomi Android 13 qua `adb reverse`, nhưng **luồng chuyển tiền trên máy thật chưa được xác nhận**. | Cập nhật lại mốc M6 ("chạy được trên máy thật; luồng PIN/OTP/QR chưa kiểm") và thêm mục thiết kế lại. |
| R3 | Thấp | Tài liệu | `admin-web/README.md` mục "Giao diện" vẫn mô tả hệ "Sổ cái" cũ (`paper`, `brass-*`, `.display` serif, `StatCard`, "không tải web font"). Đọc README sẽ hiểu sai: các lớp đó giờ **không sinh CSS** vì bảng màu Tailwind đã bị reset. | Thay bằng tóm tắt "Bàn cân" (token, Geist, `BalanceScale`), trỏ tới `docs/admin-web-redesign-plan.md`. |
| R4 | Thấp | admin-web | Ô "Giao dịch hoàn tất" trên Dashboard đếm **trong khoảng ngày đã chọn**, nhưng link `/transactions?status=COMPLETED` mở danh sách **mọi thời điểm**. Con số và danh sách không khớp nhau. | Truyền thêm `fromLocal`/`toLocal` vào link, hoặc bỏ link khỏi ô này. |
| R5 | Thấp | admin-web | `key` của danh sách "Cần xử lý" ghép `String(t.text)`; với JSX, kết quả là `"[object Object]"`. Hiện chưa trùng nhờ phần `to`/`action`, nhưng dễ trùng khi thêm mục. | Thêm trường `id` cố định cho mỗi mục. |
| R6 | Thấp | admin-web | `toast.ts` giữ toast lỗi tới khi đóng tay, nhưng chưa nơi nào gọi `toast('error', …)` (lỗi hiển thị tại chỗ bằng `ErrorBox`). Nhánh code này chưa được dùng. | Giữ lại (rẻ, đúng nguyên tắc), hoặc ghi chú rõ là chủ đích. |
| R7 | Thấp | Kiểm thử | admin-web không có test tự động. `money.ts` (BigInt) và `BalanceScale` (tỉ lệ, phần lệch tối thiểu 8px) là logic thuần, dễ test nhất mà hiện chỉ được kiểm bằng mắt. | Nếu thêm Vitest (cần duyệt dependency): test `toMinor/fromMinor/formatMoney/percentOf` và hai trạng thái cân/lệch. |
| R8 | Thấp | Repo | File và thư mục chưa theo dõi: `docs/project-review.md`, `docs/run-in-vscode.md`, `report/` (DOCX/PDF báo cáo), `mobile/.claude/worktrees/` (thư mục worktree tạm của công cụ, không phải code). | Quyết định commit hay bỏ: commit `run-in-vscode.md` (hữu ích, nhưng phụ thuộc `.vscode/` đang bị gitignore); thêm `mobile/.claude/` vào `.gitignore`; `report/` tùy bạn. |
| R9 | Thấp | Vận hành | Chạy mobile trên máy thật phụ thuộc `adb reverse` (bản debug chỉ cho HTTP tới `localhost`). Rút cáp là mất reverse; Wi-Fi debugging không dùng được trên mạng có cách ly máy khách (đã gặp 22/11). | Ghi chú này đã có trong `run-in-vscode.md` (chưa commit). Cho buổi demo: dùng hotspot điện thoại hoặc dự phòng bằng bản `mobile-web`. |
| R10 | Thấp | Kiến trúc | `AdminTransactionQueryService` (module `transaction`) đọc thẳng bảng `ledger_entries` của module `ledger` bằng SQL native. Đây là read model nên được phép (giống `TransactionQueryService`), nhưng CLAUDE.md mới ghi ngoại lệ này cho `TransactionQueryService`. | Ghi rõ trong CLAUDE.md và `architecture.md`: truy vấn thống kê admin cũng là read model. |

### Đã kiểm và không thấy vấn đề

- **Tiền:** không có `float`/`double` cho số tiền trong `src/main/java`. Các chỗ dùng `double` chỉ là số giây backoff/retention của outbox.
- **I/O ngoài transaction:** `OutboxPublisher`, `WebhookDispatcher`, `WebhookUrlGuard`, `MessagingTopology` không có `@Transactional`. `OtpService` gửi mã ngoài transaction.
- **Log:** không có `System.out`/`printStackTrace` trong code chính. Log test không chứa `totalDebit`/`totalCredit`, số dư hay secret; các dòng có chữ "password" chỉ là tên cột trong câu SQL có tham số `?`.
- **Lớp dữ liệu admin-web:** sau đợt thiết kế lại, `apiClient`, `money`, `auth`, `format`, `features/*/api.ts` và routing không đổi (`git diff main~13..main`).
- **Migration:** V1–V6 không bị sửa; đổi schema đều bằng migration mới.
- **TODO/FIXME:** không còn trong `src/main/java`, `admin-web/src`, `mobile/lib`.

---

## 4. Trạng thái so với kế hoạch

| Mốc | Trạng thái 24/11 |
|---|---|
| M1–M5, M7–M10 | Đạt (không đổi so với `project-status.md`) |
| M6 End-to-end | 🟡 Web đạt. Mobile: **đã chạy trên điện thoại thật** (Xiaomi, Android 13); luồng đăng nhập → nạp → QR → PIN/OTP → chuyển tiền **chưa được xác nhận** trên máy |
| Ngoài kế hoạch | Admin-web thiết kế lại ("Bàn cân": dark/light, chỉ báo cân bằng Nợ/Có, `<dialog>` gốc); API trả thêm `totalDebit`/`totalCredit` |

---

## 5. Việc nên làm tiếp (theo thứ tự)

1. Chạy trọn luồng tiền trên điện thoại thật rồi cập nhật M6 (R2, R9).
2. Sửa tài liệu lỗi thời: `admin-web/README.md`, `project-status.md`, ghi R1 và R10 (R2, R3, R1, R10).
3. Dọn file chưa theo dõi (R8).
4. Sửa hai chi tiết UI nhỏ (R4, R5).
5. Tùy chọn, cần duyệt dependency: Vitest cho `money.ts` và `BalanceScale` (R7); CI chạy `mvn test`, `npm run lint/build`, `flutter test`.
6. Chạy lại `docs/demo-script.md` trên DB test trước buổi bảo vệ (Dashboard giờ có thêm chỉ báo cân bằng để trình bày).

---

## 6. Câu hỏi có thể gặp khi bảo vệ (liên quan thay đổi gần đây)

- **Vì sao Dashboard cần tổng Nợ và tổng Có, khi "tổng mọi ví = 0" đã đủ chứng minh cân bằng?**
  Hai cách nhìn cùng một bất biến. Tổng mọi ví = ΣCó − ΣNợ, nên một con số 0 chứng minh được cân bằng. Nhưng hai tổng tách riêng cho thấy *quy mô* sổ cái và vế nào lớn hơn khi lệch. Đổi lại, chúng tốn một lần quét bảng (R1).
- **Số tiền 13 chữ số có làm sai tỉ lệ thanh cân không?** Không. Tỉ lệ tính bằng BigInt (`percentOf`), chỉ đổi sang `number` ở bước vẽ; số tiền hiển thị vẫn đi qua `formatMoney`.
- **Lệch 1 ₫ có thấy được trên thanh không?** Có. Phần lệch luôn rộng tối thiểu 8px, và con số chênh lệch là chữ lớn nhất trong panel.

---

## 7. Đã sửa ngày 24/11/2026 (chưa commit)

| # | Cách sửa |
|---|---|
| R1 | Ghi chi phí quét toàn bộ `ledger_entries` của thống kê Dashboard và hướng cải tiến vào `docs/known-limitations.md` mục 1.3. Không đổi code: với dữ liệu hiện tại chi phí còn nhỏ, chưa có số đo cho thấy cần cache. |
| R2 | `docs/project-status.md`: ngày cập nhật, mục "Từ 22/11 tới 24/11", mốc M6 (đã chạy trên máy thật, luồng tiền chưa xác nhận), việc tiếp theo số 1. |
| R3 | `admin-web/README.md`: viết lại mục "Giao diện" theo hệ "Bàn cân" (token, theme, font, `BalanceScale`, bảng thành phần) và sửa ghi chú màu biểu đồ. |
| R4 | Ô "Giao dịch hoàn tất" không còn là link. Số đếm theo khoảng ngày giờ Việt Nam, còn bộ lọc trang Giao dịch hiểu ngày theo giờ của máy trình duyệt, nên một link sẽ dẫn tới danh sách khác con số. |
| R5 | Mỗi mục "Cần xử lý" có `id` cố định (`ledger`, `wallets`, `outbox`) làm `key`. |
| R10 | Ghi ngoại lệ read model của `AdminTransactionQueryService.stats` vào `CLAUDE.md` và `docs/architecture.md`. |

Kiểm tra sau khi sửa: `tsc -b` sạch, `npm run lint` exit 0, `npm run build` thành công. Không đổi code backend nên không chạy lại `mvn test`.

R6–R9 để nguyên theo đề xuất (R6, R7 cần quyết định; R8, R9 là việc dọn repo và vận hành). Riêng `docs/run-in-vscode.md` (được `project-status.md` nhắc tới) vẫn chưa commit.
