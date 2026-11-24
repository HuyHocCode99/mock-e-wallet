# Mock E-Wallet: Admin web

SPA quản trị (Vite 8 + React 19 + TypeScript 7, react-router 8, TanStack Query 5, Tailwind 4). Gọi thẳng backend Spring Boot qua CORS.

## Chạy và mở giao diện

1. **Backend** (thư mục gốc repo, DB dev `mock_ewallet`). Cần có một tài khoản ADMIN, xem [docs/admin-bootstrap.md](../docs/admin-bootstrap.md):
   ```bash
   set -a && . ./.env && set +a && mvn spring-boot:run
   ```
   `.env` phải có `ALLOWED_ORIGINS=http://localhost:5173`.
2. **Frontend:**
   ```bash
   cd admin-web
   cp .env.example .env.local      # chỉ lần đầu: VITE_API_URL=http://localhost:8080
   npm install                     # chỉ lần đầu
   npm run dev
   ```
3. Mở **http://localhost:5173**, rồi đăng nhập bằng số điện thoại và mật khẩu ADMIN.

Các lệnh khác: `npm run lint` (oxlint), `npm run build` (kiểm tra kiểu bằng `tsc -b`, rồi build ra `dist/`), `npm run preview` (chạy thử bản build).

## Trang
| Đường dẫn | Nội dung |
|---|---|
| `/login` | Đăng nhập. Từ chối tài khoản không phải ADMIN; báo 429 kèm số giây chờ |
| `/` | Bảng điều khiển: 4 chỉ số (người dùng, ví, tiền của người dùng, sổ cái), biểu đồ cột theo ngày (SVG), panel **Sức khỏe hệ thống** (tổng mọi ví = 0, sự kiện outbox lỗi/đang chờ, ví đóng băng, tài khoản khóa), ví hệ thống, bảng theo loại/trạng thái, giao dịch mới nhất |
| `/users` | Tìm theo tiền tố số điện thoại và trạng thái (lưu trên URL), phân trang, khóa/mở khóa kèm lý do (không khóa được tài khoản ADMIN, kể cả chính mình) |
| `/users/:id` | Hồ sơ: khóa/mở khóa, **đổi vai trò USER ↔ MERCHANT**, ví (đóng băng/mở), giao dịch gần đây của ví, link tới lịch chuyển tiền, hạn mức riêng, nhật ký admin |
| `/wallets/:id` | **Chi tiết ví**, kể cả ví hệ thống SYSTEM_CASH / SYSTEM_FEE: số dư, chủ ví, đóng băng/mở (trừ ví hệ thống), giao dịch của ví có chiều Ra/Vào |
| `/transactions` | Lọc theo thời gian, loại, trạng thái, ví, khoảng tiền; phân trang theo trang (API admin trả tổng số) |
| `/transactions/:id` | Bút toán vẽ dạng **tài khoản chữ T** (Nợ \| Có, tổng hai bên), diễn biến, thông tin; nút **Hoàn tiền** có hộp thoại xác nhận và bắt buộc nhập lý do |
| `/schedules` | Lịch chuyển tiền của mọi người dùng (lọc theo user, trạng thái), cron hiển thị bằng chữ; **Hủy lệnh** kèm lý do |
| `/rules` | Rule phí (tạo/sửa, tỉ lệ dạng %, không bao giờ xóa: chỉ tắt; rule đã tắt ẩn mặc định) và hạn mức mặc định hoặc theo từng user |
| `/reconciliation` | Kết quả đối soát 6 kiểm tra trong một snapshot REPEATABLE READ |
| `/outbox` | **Hàng đợi sự kiện**: ma trận trạng thái × đích (RabbitMQ / Webhook), danh sách theo trạng thái, lỗi gần nhất, gửi lại từng sự kiện FAILED hoặc gửi lại tất cả |
| `/audit` | Nhật ký admin: ai, lúc nào, làm gì, với đối tượng nào (có link tới người dùng, ví, giao dịch…), vì sao, chi tiết trước/sau. Lọc theo admin, đối tượng, hành động |

**Tra cứu nhanh** (thanh trên cùng, phím `/`): nhập số điện thoại để mở danh sách người dùng đã lọc; dán một UUID thì hệ thống thử lần lượt giao dịch, người dùng, ví và mở trang tìm thấy đầu tiên.

## Giao diện: "Bàn cân"

Kế hoạch, bảng màu đã đo tương phản và lý do chọn font: [docs/admin-web-redesign-plan.md](../docs/admin-web-redesign-plan.md).

**Bố cục:**
- Thanh bên 3 nhóm (Tổng quan / Vận hành / Kiểm soát), thu gọn được còn biểu tượng (nhớ trong `localStorage`). "Hàng đợi sự kiện" có số sự kiện lỗi (làm mới mỗi 60 giây).
- Thanh trên: ô tra cứu nhanh (phím `/`) và nút đổi giao diện sáng/tối. Dưới `lg` (1024px), thanh bên thành menu trượt trên `<dialog>` gốc.
- Nội dung rộng tối đa 1320px. Chữ căn trái, số tiền căn phải và là cột cuối của bảng.
- Sau thao tác ghi thành công hiện toast ở góc dưới phải; lỗi hiện ngay trong hộp thoại (`ErrorBox`).

**Token** (`src/index.css`):
- Giá trị thật là CSS variable theo theme trên `<html data-theme="dark|light">` (dark mặc định, `src/app/theme.ts`). Khối `@theme inline` ánh xạ chúng thành utility: `bg-canvas/surface/raised`, `border-line/line-strong`, `text-fg/fg-2/fg-3`, `accent`, `debit`, `credit`, `ok`, `warn`, `danger` và các biến thể `*-soft`.
- Bảng màu, bo góc và bóng mặc định của Tailwind bị reset: `bg-white` hay `text-stone-500` **không sinh CSS**. Chỉ dùng token.
- Bo góc theo vai trò: `rounded-xs` (badge), `rounded-sm` (nút, ô nhập), `rounded-md` (panel, bảng), `rounded-lg` (dialog). Panel không có bóng; chiều sâu tạo bằng bậc sáng của bề mặt và viền 1px. `shadow-overlay` chỉ cho lớp nổi (dialog, toast, tooltip).
- Nợ/Có có màu riêng (`debit`, `credit`), không dùng đỏ/xanh lá vì ghi nợ không phải lỗi. Màu trạng thái chỉ dùng cho trạng thái và luôn kèm chữ và biểu tượng có hình dạng riêng.
- Font duy nhất: Geist Variable (`@fontsource-variable/geist`, tự host, có subset tiếng Việt). Số tiền dùng `.figures` / `.num` (`tabular-nums`). Nhãn viết sentence case, không viết hoa.

**Điểm nhấn:** `src/components/BalanceScale.tsx`, bàn cân Nợ/Có ở Dashboard và Đối soát (dữ liệu `ledger.totalDebit/totalCredit` của API). Tỉ lệ tính bằng BigInt (`percentOf`); khi lệch, phần thiếu vẽ sọc với độ rộng tối thiểu 8px và số chênh lệch là chữ lớn nhất. Đây là chuyển động tự chạy duy nhất (cánh cân mọc khi vào Dashboard); `prefers-reduced-motion` tắt nó.

**Thành phần dùng chung** (`src/components/ui.tsx`):

| Thành phần | Dùng cho |
|---|---|
| `PageHeader` | Tiêu đề, mô tả, nút thao tác; trang chi tiết có link quay lại |
| `Card` | Panel có tiêu đề; `flush` cho bảng tràn viền (dùng `overflow-clip` để tiêu đề cột vẫn dính khi cuộn); `tone="danger"` khi cần chú ý |
| `StatStrip` | Một dải số liệu phẳng chia bằng vạch mảnh (thay cho lưới thẻ giống nhau) |
| `Badge` | Trạng thái: biểu tượng theo trạng thái + nhãn tiếng Việt + nền nhạt |
| `TxType` | Loại giao dịch kèm icon chiều tiền |
| `IdChip` | UUID rút gọn 8 ký tự, rê chuột xem đủ, nút sao chép |
| `FilterBar`, `Field` | Hàng bộ lọc phía trên danh sách |
| `DetailList`, `DetailRow` | Cặp nhãn / giá trị ở trang chi tiết |
| `EmptyRow`, `EmptyState` | Trạng thái rỗng, có hành động kế tiếp |
| `ErrorBox` | Lỗi từ ProblemDetail kèm bước xử lý tiếp theo |
| `TableSkeleton`, `Skeleton`, `Spinner` | Đang tải, đúng khung nội dung thật |
| `ConfirmDialog` | Hộp thoại xác nhận trên `<dialog>` gốc: khóa focus, Esc, trả focus về nút đã mở; nút xác nhận mang đúng động từ của hành động |
| `ReasonField` | Ô lý do (≤ 255, có đếm ký tự); khóa lại sau lần gửi đầu vì nằm trong request hash |
| `Segmented` | Nhóm nút chọn một (khoảng ngày, trạng thái) |
| `Toaster` + `toast()` | Thông báo sau thao tác ghi; toast lỗi không tự ẩn |

Nút hủy-được trên trang (khóa, hoàn tiền, đóng băng) dùng `btn-danger-outline`; nút đỏ đặc `btn-danger` chỉ nằm trong dialog xác nhận.

**Icon:**
- Tự vẽ bằng SVG trong `src/components/icons.tsx`: lưới 24px, nét 1,8px, màu `currentColor`.
- Không dùng thư viện icon nào.
- Nút chỉ có icon phải có `aria-label`.

**Biểu đồ Dashboard** (`DailyBarChart`):
- **Dữ liệu:**
  - Một chuỗi số liệu nên không cần chú giải; tiêu đề thẻ đã nói biểu đồ thể hiện gì.
  - Ngày không có giao dịch được điền 0, để trục thời gian liên tục.
- **Hình:**
  - Cột rộng tối đa 24px, đầu cột bo 4px.
  - Lưới mảnh 1px; trục Y chia mốc tròn tính bằng BigInt (`niceAxis`).
  - Chỉ ghi nhãn trên cột cao nhất.
- **Tương tác và khả năng truy cập:**
  - Tooltip hiện khi rê chuột **và** khi focus bằng bàn phím; vùng bắt chuột là cả cột.
  - Có nút "Xem dạng bảng".
  - Màu cột là token `--accent` (≥ 5,7:1 trên nền panel ở cả hai theme, yêu cầu cho hình là ≥ 3:1).
  - Khi đổi khoảng thời gian, biểu đồ giữ khung cũ trong lúc tải (vạch mảnh dưới thanh trên báo đang tải lại), không nhảy bố cục.

## Thiết kế (tóm tắt)
- **Một API client** (`src/lib/apiClient.ts`):
  - Tự gắn Bearer token; đọc ProblemDetail rồi ném `ApiError`.
  - **Refresh token:** access token còn dưới 30 giây thì gọi `POST /api/v1/auth/refresh` TRƯỚC khi gửi. Nếu server vẫn trả 401 `TOKEN_EXPIRED` (lệch đồng hồ) thì refresh rồi gửi lại **một lần**, giữ nguyên `X-Idempotency-Key` và body.
  - **Single-flight:** nhiều request cùng gặp token hết hạn chỉ gửi **một** `/refresh`, các request khác chờ kết quả. Lý do: refresh token chỉ dùng được một lần, gửi hai lần thì lần sau bị coi là dùng lại token bị đánh cắp.
  - Refresh thất bại (401) hoặc tài khoản không còn là ADMIN: xóa phiên, về `/login`. Lỗi mạng khi refresh thì **giữ** phiên.
  - 403 thì không đăng xuất. Giữ `Retry-After`.
- **Phiên trong `sessionStorage`** (`src/lib/auth.ts`): access token, refresh token và hạn của refresh token.
  - Giới hạn: XSS đọc được cả hai token. Refresh token sống lâu hơn (7 ngày) nhưng chỉ dùng một lần: kẻ trộm dùng thì lần refresh kế tiếp của tab này bị phát hiện là dùng lại, server thu hồi cả "họ" token.
  - **Đăng xuất** gọi `POST /api/v1/auth/logout` để thu hồi refresh token ở server, rồi mới xóa `sessionStorage`. Đăng nhập bằng tài khoản không phải ADMIN thì refresh token vừa cấp cũng bị thu hồi ngay.
  - **"Duplicate tab"** chép `sessionStorage` sang tab mới: hai tab dùng chung một refresh token, tab refresh sau bị coi là dùng lại, nên cả hai phải đăng nhập lại. Hãy mở admin trong tab mới thay vì nhân bản tab.
  - Production nên dùng cookie `HttpOnly` qua BFF.
  - Route guard ở client chỉ là UX; bảo mật thật nằm ở backend (3 lớp).
- **Idempotency:**
  - Mọi thao tác ghi (khóa/mở, đóng băng, hoàn tiền, rule, hủy lịch) gửi `X-Idempotency-Key = crypto.randomUUID()`.
  - Key được sinh **một lần khi mở hộp thoại**, nên bấm lại sau lỗi mạng sẽ dùng lại đúng key đó.
  - Lý do và nội dung form nằm trong request hash, nên bị **khóa lại sau lần gửi đầu**: muốn sửa thì đóng hộp thoại rồi mở lại (key mới).
  - Mutation không tự retry.
- **Tiền** (`src/lib/money.ts`):
  - Luôn là chuỗi; phép tính dùng `BigInt` theo đơn vị 1/10.000, không bao giờ dùng `Number`.
  - Hiển thị kiểu `1.234.567,5 ₫`.
- **Biến môi trường:**
  - `VITE_API_URL` được nhúng **lúc build**, nên đổi giá trị thì phải build lại.
  - Mọi biến `VITE_*` đều công khai: không đặt secret.
- **Deploy tĩnh:** cần cấu hình SPA fallback (mọi đường dẫn trả về `index.html`).

## Docker (Task 21)
- `admin-web/Dockerfile` build bằng Node 22 rồi phục vụ `dist/` bằng `nginx-unprivileged` (user 101, cổng 8080 trong container, compose publish ra **8081**).
- `nginx.conf.template` có fallback SPA (`try_files … /index.html`), cache 1 năm cho `/assets/` (tên file có hash), `index.html` không cache, và các header bảo mật (CSP chỉ cho `connect-src` tới API, `X-Frame-Options DENY`, `nosniff`, `Referrer-Policy no-referrer`).
- `VITE_API_URL` là build arg (`PUBLIC_API_URL` trong compose): được nhúng vào bundle và vào CSP, nên đổi giá trị thì phải build lại.
- Backend phải có `http://localhost:8081` trong `ALLOWED_ORIGINS`.
- Xem docs/deployment.md.

