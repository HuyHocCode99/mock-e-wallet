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
| `/` | Dashboard: số user, ví, tổng số dư, "tổng mọi ví = 0", biểu đồ cột theo ngày (SVG), bảng theo loại/trạng thái |
| `/users` | Tìm theo tiền tố số điện thoại và trạng thái (lưu trên URL), phân trang, khóa/mở khóa kèm lý do (không khóa được tài khoản ADMIN, kể cả chính mình) |
| `/users/:id` | Chi tiết, ví, đóng băng/mở đóng băng kèm lý do, link tới giao dịch của ví, nhật ký admin và lịch chuyển tiền của người này |
| `/transactions` | Lọc theo thời gian, loại, trạng thái, ví, khoảng tiền; phân trang theo trang (API admin trả tổng số) |
| `/transactions/:id` | Chi tiết, bút toán ledger, liên kết hoàn tiền; nút **Reversal** có hộp thoại xác nhận và bắt buộc nhập lý do |
| `/schedules` | Lịch chuyển tiền của mọi người dùng (lọc theo user, trạng thái), cron hiển thị bằng chữ; **Hủy lệnh** kèm lý do |
| `/rules` | Rule phí (tạo/sửa, tỉ lệ hiển thị dạng %, không bao giờ xóa: chỉ tắt) và hạn mức mặc định hoặc theo từng user |
| `/reconciliation` | Kết quả đối soát 6 kiểm tra trong một snapshot REPEATABLE READ |
| `/audit` | Nhật ký admin: ai, lúc nào, làm gì, với đối tượng nào, vì sao, chi tiết trước/sau. Lọc theo admin, đối tượng, hành động |

## Giao diện

**Bố cục:**
- Sidebar tối bên trái, chia 3 nhóm: Tổng quan / Vận hành / Kiểm soát. Mỗi mục có icon; cuối sidebar là thông tin admin và nút đăng xuất.
- Dưới `lg` (1024px), sidebar thu thành thanh trên cùng với nút ☰ mở menu trượt.
- Nội dung rộng tối đa `max-w-7xl`.

**Token màu** (`src/index.css`, khối `@theme`):
- Màu thương hiệu `brand` (indigo); màu trung tính là `slate`.
- Màu trạng thái chỉ dùng cho trạng thái: emerald = ổn, amber = cảnh báo, rose = nguy hiểm, sky = thông tin. Luôn đi kèm chữ hoặc icon, không bao giờ chỉ dựa vào màu.
- Dùng font hệ thống, không tải web font (CSP của nginx chỉ cho `'self'`).

**Thành phần dùng chung** (`src/components/ui.tsx`):

| Thành phần | Dùng cho |
|---|---|
| `PageHeader` | Tiêu đề, mô tả, nút thao tác, link quay lại |
| `Card` | Thẻ có tiêu đề và mô tả; `flush` cho bảng tràn viền |
| `StatCard` | Thẻ KPI có icon |
| `Badge` | Trạng thái: chấm màu + nhãn tiếng Việt |
| `TxType` | Loại giao dịch kèm icon chiều tiền |
| `IdChip` | UUID rút gọn 8 ký tự, rê chuột xem đủ, nút sao chép |
| `FilterBar`, `Field` | Hàng bộ lọc phía trên danh sách |
| `DetailList`, `DetailRow` | Cặp nhãn / giá trị ở trang chi tiết |
| `EmptyRow`, `TableSkeleton`, `Spinner` | Trạng thái rỗng và đang tải |
| `ConfirmDialog` | Hộp thoại xác nhận; Esc hoặc bấm nền để đóng khi không bận |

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
  - Màu cột `#4f46e5` đã kiểm tương phản ≥ 3:1 trên nền trắng.
  - Khi đổi khoảng thời gian, biểu đồ giữ khung cũ và mờ đi trong lúc tải, không nhảy bố cục.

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

