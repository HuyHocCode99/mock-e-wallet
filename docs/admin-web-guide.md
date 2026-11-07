# admin-web: hướng dẫn tự làm bước 1–3

> **Cập nhật:** theo yêu cầu, toàn bộ `admin-web/` đã được AI dựng sẵn. Cách chạy xem [admin-web/README.md](../admin-web/README.md).
> Tài liệu này vẫn có giá trị để đối chiếu từng bước. Khác biệt so với lúc viết: template mới dùng Vite 8, React 19.3, TypeScript 7, `react-router` 8, và **oxlint** thay cho ESLint.
>
> **Khác biệt so với code hiện tại:**
> - **Refresh token:** `saveToken`/`clearToken` nay là `saveSession`/`clearSession` (access + refresh token). Gặp 401 `TOKEN_EXPIRED`, `apiClient` refresh một lần rồi mới gửi lại. Đăng xuất gọi `/auth/logout`.
> - **Giao diện làm lại:**
>   - Thanh điều hướng giờ là sidebar bên trái, chia 3 nhóm, có icon; trên màn hình hẹp thu thành menu ☰.
>   - Các trang dùng chung bộ thành phần trong `src/components/ui.tsx`.
>   - Xem [admin-web/README.md](../admin-web/README.md) mục "Giao diện".

Ba bước này **bạn tự viết**. Xong mỗi bước, chạy phần "Tự kiểm tra", rồi nhắn tôi review. Sau bước 3, tôi làm Dashboard, Users, Transactions (danh sách, chi tiết, Reversal), Reconciliation, rồi chạy `npm run build` và `npm run lint`.

Đã thống nhất: Vite `react-ts` (kèm ESLint), `react-router`, `@tanstack/react-query`, Tailwind v4. HTTP dùng `fetch` có sẵn, tiền dùng `BigInt`, UUID dùng `crypto.randomUUID()`. Token lưu trong `sessionStorage`. Gọi API qua CORS thật.

---

## Bước 0: chuẩn bị backend (một lần)

1. Tạo ADMIN đầu tiên cho DB dev. DB `mock_ewallet` hiện chưa có user nào. Làm theo [admin-bootstrap.md](admin-bootstrap.md):
   ```bash
   scripts/bcrypt-hash.sh
   ```
   Ghi `ADMIN_BOOTSTRAP_PHONE=...` và `ADMIN_BOOTSTRAP_PASSWORD_HASH='$2a$10$...'` (**nháy đơn**) vào `.env`.
2. `.env` đã có `ALLOWED_ORIGINS=http://localhost:5173` (tôi đã thêm).
3. Chạy backend:
   ```bash
   set -a && . ./.env && set +a && mvn spring-boot:run
   ```
   Log phải có `Admin bootstrap: created ADMIN 090****...`.

## Bước 1: tạo project

```bash
cd ~/Documents/WorkSpace/DoAn2
npm create vite@latest admin-web -- --template react-ts   # gặp câu hỏi về tính năng "experimental" thì chọn No
cd admin-web
npm install
npm install react-router @tanstack/react-query
npm install tailwindcss @tailwindcss/vite
```

**Tailwind v4** không cần `tailwind.config.js` nữa:
- `vite.config.ts`: `import tailwindcss from '@tailwindcss/vite'`, rồi thêm `tailwindcss()` vào mảng `plugins`.
- `src/index.css`: thay toàn bộ nội dung bằng một dòng `@import "tailwindcss";`.
- Xóa `src/App.css` và phần demo trong `App.tsx`.

**Biến môi trường**, khác Next.js ở 3 điểm: tiền tố `VITE_`, đọc bằng `import.meta.env`, **nhúng cứng lúc build**.
- `admin-web/.env.example` (commit): `VITE_API_URL=http://localhost:8080`
- `admin-web/.env.local` (git đã bỏ qua `*.local`): cùng nội dung.
- Khai báo kiểu, thêm vào `src/vite-env.d.ts`:
  ```ts
  interface ImportMetaEnv { readonly VITE_API_URL: string }
  interface ImportMeta { readonly env: ImportMetaEnv }
  ```

**Cấu trúc thư mục:**
```
src/
  app/        router.tsx  Layout.tsx  RequireAdmin.tsx
  lib/        types.ts  auth.ts  apiClient.ts  money.ts
  features/   auth/  dashboard/  users/  transactions/  reconciliation/
```

**Tự kiểm tra:** `npm run dev` mở `http://localhost:5173` và thấy trang trống có style Tailwind (ví dụ thử `<h1 className="text-2xl font-bold">`). `npm run lint` không có lỗi.

## Bước 2: `lib/` (kiểu dữ liệu, token, API client)

### 2a. `src/lib/types.ts` (chép nguyên văn, khớp với backend)
```ts
/** Success envelope. "data" is omitted by the backend when null. */
export interface ApiResponse<T> { code: string; message: string; data?: T }

/** Every error (RFC 9457) + our extensions "code" and "errors". */
export interface ProblemDetail {
  type: string; title: string; status: number; detail?: string; instance?: string;
  code: string; errors?: Record<string, string>;
}

export interface LoginResponse { accessToken: string; tokenType: 'Bearer'; expiresIn: number; expiresAt: string }

/** Money is ALWAYS a string like "300.5000". Never Number() it for arithmetic. */
export type Money = string;
```

### 2b. `src/lib/auth.ts` (phần giải mã JWT có sẵn; phần lưu trữ bạn tự viết)
```ts
const KEY = 'mw.admin.token';

export interface TokenClaims { sub: string; role: string; exp: number }

/** Reads the payload (NOT a verification: only the server can verify; this is for UX only). */
export function decodeClaims(token: string): TokenClaims | null {
  try {
    const part = token.split('.')[1].replace(/-/g, '+').replace(/_/g, '/');
    const json = atob(part.padEnd(part.length + ((4 - (part.length % 4)) % 4), '='));
    return JSON.parse(json) as TokenClaims;
  } catch {
    return null;
  }
}

// TODO(bạn): saveToken(token), getToken(): string | null, clearToken()
//   - dùng sessionStorage và hằng KEY ở trên
//   - getToken trả null (và xóa token) nếu exp * 1000 <= Date.now()
// TODO(bạn): isAdminToken(token): boolean  -> decodeClaims(token)?.role === 'ADMIN'
```

### 2c. `src/lib/apiClient.ts`: **phần chính của bước này, bạn tự viết**
Yêu cầu:
1. `const BASE = import.meta.env.VITE_API_URL`. Nếu thiếu thì `throw` ngay khi module được nạp (fail-fast, giống `JwtProperties` ở backend).
2. Một hàm duy nhất:
   `api<T>(path: string, opts?: { method?: string; body?: unknown; idempotencyKey?: string; auth?: boolean }): Promise<T>`
   - Header: `Content-Type: application/json` khi có body; `Authorization: Bearer <token>` khi có token và `auth !== false`; `X-Idempotency-Key` khi được truyền vào.
   - Thành công: parse JSON thành `ApiResponse<T>`, **trả về `data`** (cast `as T`).
   - Lỗi: parse `ProblemDetail` (content-type là `application/problem+json`), rồi `throw new ApiError(problem)`. Nếu body không phải JSON (lỗi mạng hay proxy), tự dựng một `ProblemDetail` với `code: 'NETWORK_ERROR'`.
   - **401** (token hết hạn hoặc giả): `clearToken()`, rồi chuyển về `/login`. Đơn giản nhất là `window.location.assign('/login')`. Lưu ý: **403 thì KHÔNG đăng xuất** (đó là thiếu quyền, hoặc sai PIN ở API của user).
   - **429** hoặc **503**: giữ header `Retry-After` trong `ApiError` để UI hiển thị "thử lại sau N giây".
3. `export class ApiError extends Error { constructor(public problem: ProblemDetail, public retryAfter?: number) {...} }`
4. `export const newIdempotencyKey = () => crypto.randomUUID()`

Gợi ý: không gọi `response.json()` hai lần (body chỉ đọc được một lần). Đọc `response.text()` trước rồi `JSON.parse`.

**Tự kiểm tra (trong console của trình duyệt, ở trang dev):**
- `api('/api/v1/admin/users')` khi chưa đăng nhập: bị chuyển về `/login`.
- `api('/api/v1/auth/login', {method:'POST', body:{phone:'0900000000', password:'x'}, auth:false})` ném `ApiError` với `problem.code === 'INVALID_CREDENTIALS'`.

## Bước 3: Đăng nhập + route guard

### 3a. `src/main.tsx`
- Tạo `QueryClient` với `defaultOptions.queries.retry`: **không retry với lỗi 4xx** (mặc định React Query thử lại 3 lần, gặp 401 hay 403 mà thử lại thì vô nghĩa), chỉ thử lại tối đa 1 lần với lỗi mạng hoặc 5xx.
- Bọc `<QueryClientProvider>` và `<RouterProvider router={router} />`.

### 3b. `src/app/router.tsx`
Dùng `createBrowserRouter` (khác Next.js: không có routing theo file):
```
/login                  -> LoginPage
/  (element: <RequireAdmin><Layout/></RequireAdmin>)
   index                -> tạm thời <div>Dashboard</div>
   *                    -> "Không tìm thấy trang"
```

### 3c. `src/app/RequireAdmin.tsx`
- `getToken()` trả null, hoặc token không phải ADMIN: `<Navigate to="/login" replace state={{ from: location }} />`.
- Ngược lại: render `children`.
- Ghi chú vào code: guard này **chỉ là UX**. Bảo mật thật là 3 lớp ở backend (Task 13).

### 3d. `src/features/auth/LoginPage.tsx`
- Form gồm `phone` và `password`. Dùng `useMutation` của React Query gọi `api<LoginResponse>('/api/v1/auth/login', { method: 'POST', body, auth: false })`.
- Thành công: nếu token **không phải ADMIN** thì báo "Tài khoản không có quyền quản trị" và **không lưu token**. Nếu là ADMIN thì `saveToken`, rồi `navigate(from ?? '/', { replace: true })`.
- Lỗi: hiển thị `error.problem.detail`. Riêng **429** thì hiển thị thêm "thử lại sau `retryAfter` giây".
- Disable nút trong lúc gửi (`isPending`), để tránh bấm hai lần.

### 3e. `src/app/Layout.tsx`
- Thanh điều hướng: Dashboard, Users, Transactions, Reconciliation (dùng `NavLink`), và nút **Đăng xuất** (`clearToken()` rồi chuyển về `/login`).
- Bên dưới là `<Outlet />`.

**Tự kiểm tra:**
| Thao tác | Kỳ vọng |
|---|---|
| Vào `/` khi chưa đăng nhập | Chuyển sang `/login` |
| Sai mật khẩu | "Phone number or password is incorrect" |
| Sai 6 lần liền | Lần thứ 6 báo thử lại sau N giây (429, rate limit của Task 7B) |
| Đăng nhập bằng tài khoản USER thường (tự đăng ký qua `/register`) | Báo không có quyền, không lưu token |
| Đăng nhập ADMIN | Vào `/` thấy Layout. **F5 vẫn còn đăng nhập.** Mở **tab mới** thì phải đăng nhập lại (sessionStorage) |
| DevTools, tab Network | Request có `Authorization: Bearer ...`. Preflight `OPTIONS` trả 200 |
| `npm run lint` và `npm run build` | Không lỗi |

Xong thì nhắn tôi: **"Review bước 1–3"**. Tôi sẽ đọc code trong `admin-web/` và nhận xét trước khi làm tiếp.
