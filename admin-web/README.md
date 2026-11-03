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
| `/users` | Tìm theo tiền tố số điện thoại và trạng thái (lưu trên URL), phân trang, khóa/mở khóa (không tự khóa chính mình) |
| `/users/:id` | Chi tiết, ví, đóng băng/mở đóng băng, link tới giao dịch của ví |
| `/transactions` | Lọc theo thời gian, loại, trạng thái, ví, khoảng tiền; phân trang theo trang (API admin trả tổng số) |
| `/transactions/:id` | Chi tiết, bút toán ledger, liên kết hoàn tiền; nút **Reversal** có hộp thoại xác nhận và bắt buộc nhập lý do |
| `/reconciliation` | Kết quả đối soát 5 kiểm tra trong một snapshot REPEATABLE READ |

## Thiết kế (tóm tắt)
- **Một API client** (`src/lib/apiClient.ts`):
  - Tự gắn Bearer token; đọc ProblemDetail rồi ném `ApiError`.
  - **401 thì xóa token và về `/login`**; 403 thì không đăng xuất.
  - Giữ `Retry-After`.
- **Token trong `sessionStorage`** (`src/lib/auth.ts`):
  - Giới hạn: XSS có thể lấy token và dùng tối đa 15 phút.
  - Production nên dùng cookie `HttpOnly` qua BFF.
  - Route guard ở client chỉ là UX; bảo mật thật nằm ở backend (3 lớp).
- **Idempotency:**
  - Mọi thao tác ghi (khóa/mở, đóng băng, hoàn tiền) gửi `X-Idempotency-Key = crypto.randomUUID()`.
  - Key được sinh **một lần khi mở hộp thoại**, nên bấm lại sau lỗi mạng sẽ dùng lại đúng key đó.
  - Mutation không tự retry.
- **Tiền** (`src/lib/money.ts`):
  - Luôn là chuỗi; phép tính dùng `BigInt` theo đơn vị 1/10.000, không bao giờ dùng `Number`.
  - Hiển thị kiểu `1.234.567,5 ₫`.
- **Biến môi trường:**
  - `VITE_API_URL` được nhúng **lúc build**, nên đổi giá trị thì phải build lại.
  - Mọi biến `VITE_*` đều công khai: không đặt secret.
- **Deploy tĩnh:** cần cấu hình SPA fallback (mọi đường dẫn trả về `index.html`).
