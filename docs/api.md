# Tài liệu API

## 1. Contract OpenAPI

- **File contract:** [openapi.json](openapi.json) (OpenAPI 3.0), sinh từ controller bởi springdoc-openapi 2.6.0 (dòng phiên bản dành cho Spring Boot 3.3).
- **Swagger UI:** http://localhost:8080/swagger-ui.html. Spec JSON: `/v3/api-docs`. Cả hai **chỉ bật ở profile `dev`**; ở production hai đường dẫn này không tồn tại (`ActuatorExposureTest` kiểm).
- **`OpenApiContractTest` fail khi:**
  - Controller lệch khỏi `openapi.json`.
  - Một endpoint ghi thiếu header `X-Idempotency-Key` bắt buộc.
  - Một mã lỗi trong `ErrorCode` không có trong contract hoặc trong bảng ở mục 6.
- **Sau khi đổi API có chủ đích,** sinh lại contract rồi review diff:

```bash
mvn test -Dtest=OpenApiContractTest -Dopenapi.write=true
```

## 2. Xác thực

| Bước | Endpoint | Ghi chú |
|---|---|---|
| Đăng ký | `POST /api/v1/auth/register` | Public. Trả 201 |
| Đăng nhập | `POST /api/v1/auth/login` | Public. Trả `accessToken` (JWT HS256, 15 phút) và `refreshToken` (7 ngày, dùng một lần) |
| Gọi API | Header `Authorization: Bearer <accessToken>` | userId luôn lấy từ token, không bao giờ lấy từ body |
| Làm mới | `POST /api/v1/auth/refresh` `{refreshToken}` | Public. Trả cặp token **mới**; token cũ hết dùng được. Role trong token mới đọc lại từ DB |
| Đăng xuất | `POST /api/v1/auth/logout` `{refreshToken}` | Public. Luôn trả 200, kể cả với token lạ (không lộ thông tin) |
| Đăng xuất mọi thiết bị | `POST /api/v1/auth/logout-all` | Cần access token. Trả `{revokedSessions}` |
| Đặt/đổi PIN | `POST /api/v1/auth/pin` `{currentPin?, newPin}` | PIN 6 số; PIN quá dễ đoán bị từ chối (`WEAK_PIN`) |

**Client xử lý 401 như sau:**
- `TOKEN_EXPIRED`: gọi `/refresh` (chỉ **một** lần cho mọi request đang chờ), rồi gửi lại request **một** lần với cùng idempotency key và cùng body.
- `REFRESH_TOKEN_INVALID` / `REFRESH_TOKEN_EXPIRED`: xóa phiên, về màn đăng nhập.
- `403` (ví dụ `INVALID_PIN`) **không phải** đăng xuất.

**Phân quyền:**
- `/api/v1/admin/**` cần role `ADMIN`.
- `/api/v1/merchant/**` cần role `MERCHANT`.
- Mỗi request admin/merchant được kiểm lại role + `ACTIVE` trong DB, nên token cũ của người vừa bị hạ quyền không dùng được.

## 3. Header

| Header | Chiều | Khi nào | Ý nghĩa |
|---|---|---|---|
| `Authorization: Bearer …` | request | mọi endpoint trừ 4 endpoint public của `/auth` | Access token |
| `X-Idempotency-Key` | request | **bắt buộc** cho mọi API ghi tiền và API ghi của admin/merchant | 1–128 ký tự, khuyên dùng UUID. Phạm vi theo từng user. Tiền tố `sched:` dành riêng cho bộ chạy lịch |
| `Content-Type: application/json` | request | có body | |
| `X-Idempotency-Replayed: true` | response | request trùng key và trùng nội dung | Đây là response đã lưu của lần đầu; không có gì được xử lý lại |
| `Retry-After` (giây) | response | `429`, `503` | Chờ bao lâu rồi mới thử lại |
| `Cache-Control: no-store` | response | đăng nhập, refresh, số dư, lịch sử, báo giá phí, secret webhook và mọi API admin | Không cache dữ liệu nhạy cảm |

**Endpoint ghi không dùng `X-Idempotency-Key`, có chủ đích:**
- `/auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout`, `/auth/logout-all`.
- `/auth/pin`: request hash chứa PIN sẽ dò ngược được.
- `/otp/request`.
- `/wallet/qr/verify`: chỉ đọc.

## 4. Quy tắc idempotency

1. **Một key cho một ý định của người dùng.** Sinh key khi người dùng bắt đầu thao tác. Giữ nguyên key khi gửi lại vì timeout hay lỗi mạng, và khi gửi kèm OTP sau lỗi `OTP_REQUIRED`. Đổi key khi thao tác thành công hoặc khi người dùng sửa dữ liệu.
2. **Cùng key, cùng nội dung:** nhận lại **đúng** status và body của lần đầu, kèm `X-Idempotency-Replayed: true`, kể cả khi lần đầu đang chạy song song (request sau chờ request đầu xong).
3. **Cùng key, khác nội dung:** `409 IDEMPOTENCY_KEY_REUSED`. Nội dung được so bằng SHA-256 trên dữ liệu đã chuẩn hóa, gồm người gửi, người nhận, số tiền, loại tiền. `expectedFee` **không** nằm trong hash, nên gửi lại cùng key với phí mới là hợp lệ.
4. **Lần đầu thất bại** (ví dụ `422 INSUFFICIENT_FUNDS`): không có gì được lưu, vì key nằm trong transaction đã rollback. Gửi lại cùng key sẽ được xử lý lại từ đầu.
5. **Key hết hạn sau 24 giờ** (`app.idempotency.ttl`).

## 5. Định dạng response

**Thành công:**

```json
{
  "code": "SUCCESS",
  "message": "Transfer completed",
  "data": {
    "transactionId": "…", "status": "COMPLETED", "amount": "150000.0000", "feeAmount": "0.0000",
    "currency": "VND", "receiverPhone": "0912345678", "senderBalanceAfter": "850000.0000",
    "description": null, "completedAt": "2026-11-07T05:00:00Z"
  }
}
```

**Lỗi:** `application/problem+json` (RFC 9457).

```json
{
  "type": "about:blank",
  "title": "Unprocessable Entity",
  "status": 422,
  "detail": "Insufficient funds",
  "instance": "/api/v1/transfers",
  "code": "INSUFFICIENT_FUNDS"
}
```

- **Tiền luôn là chuỗi,** tối đa 4 chữ số thập phân (`NUMERIC(19,4)`), không bao giờ là số JSON.
- **`detail` không bao giờ chứa** SQL, tên bảng hay constraint, stack trace hoặc số dư.
- **Lỗi validate** có thêm `errors`, dạng `{ "field": "message" }`.

## 6. Mã lỗi

`code` là giá trị ổn định, client dựa vào nó, không dựa vào `detail`. Nguồn: `infrastructure/exception/ErrorCode.java`. Bảng này được test kiểm là đủ.

### Yêu cầu và xác thực

| Code | HTTP | Ý nghĩa | Client nên làm gì |
|---|---|---|---|
| `VALIDATION_ERROR` | 400 | Dữ liệu không hợp lệ; chi tiết từng trường trong `errors` | Sửa dữ liệu, không retry nguyên trạng |
| `MALFORMED_REQUEST` | 400 | Body không phải JSON hợp lệ | Sửa client |
| `MISSING_HEADER` | 400 | Thiếu header bắt buộc, thường là `X-Idempotency-Key` | Gửi kèm header |
| `METHOD_NOT_ALLOWED` | 405 | Sai phương thức HTTP | Sửa client |
| `RESOURCE_NOT_FOUND` | 404 | Không tìm thấy; giao dịch của người khác cũng trả 404 | Không retry |
| `UNAUTHORIZED` | 401 | Thiếu token | Đăng nhập |
| `INVALID_CREDENTIALS` | 401 | Sai số điện thoại hoặc mật khẩu | Nhập lại; có giới hạn số lần sai |
| `TOKEN_EXPIRED` | 401 | Access token hết hạn | Refresh một lần rồi gửi lại |
| `TOKEN_INVALID` | 401 | Token sai chữ ký hoặc hỏng | Đăng nhập lại |
| `REFRESH_TOKEN_INVALID` | 401 | Refresh token sai, đã dùng, hoặc đã bị thu hồi | Đăng nhập lại |
| `REFRESH_TOKEN_EXPIRED` | 401 | Refresh token hết hạn | Đăng nhập lại |
| `ACCESS_DENIED` | 403 | Không đủ quyền | Không retry; **không** đăng xuất |
| `ACCOUNT_NOT_ACTIVE` | 403 | Tài khoản bị khóa hoặc đóng | Liên hệ hỗ trợ |

### PIN, OTP và giới hạn số lần thử

| Code | HTTP | Ý nghĩa | Client nên làm gì |
|---|---|---|---|
| `INVALID_PIN` | 403 | Sai PIN (403, không phải 401: token vẫn hợp lệ) | Nhập lại PIN; giữ OTP đã nhập |
| `PIN_NOT_SET` | 403 | Chưa đặt PIN giao dịch | Chuyển tới màn đặt PIN |
| `WEAK_PIN` | 400 | PIN quá dễ đoán (`123456`, `000000`…) hoặc trùng PIN cũ | Chọn PIN khác |
| `OTP_REQUIRED` | 403 | Số tiền vượt ngưỡng (mặc định 5.000.000 đ) cần OTP | Gọi `/otp/request` (`purpose`: `TRANSFER` cho chuyển tiền, `SCHEDULE` cho tạo lịch, `CASH_OUT` cho rút tiền), gửi lại **cùng key** kèm `otp` |
| `OTP_INVALID` | 403 | Sai OTP | Nhập lại; 5 lần sai thì bị khóa 15 phút |
| `OTP_EXPIRED` | 403 | Chưa có OTP còn hạn (OTP sống 5 phút) | Xin OTP mới |
| `OTP_ALREADY_USED` | 403 | OTP đã được dùng cho một giao dịch khác, hoặc gửi lại cùng key nhưng đổi người nhận/số tiền | Xin OTP mới |
| `TOO_MANY_ATTEMPTS` | 429 | Quá số lần thử (PIN 5 lần/30 phút, OTP, đăng nhập) | Chờ theo `Retry-After` |
| `SECURITY_CHECK_UNAVAILABLE` | 503 | Không kiểm được số lần thử (Redis lỗi), nên từ chối luôn | Thử lại sau `Retry-After`; tiền chưa bị trừ |

### Tiền và giao dịch

| Code | HTTP | Ý nghĩa | Client nên làm gì |
|---|---|---|---|
| `INSUFFICIENT_FUNDS` | 422 | Số dư không đủ cho số tiền cộng phí | Báo người dùng; không retry |
| `LIMIT_EXCEEDED` | 422 | Vượt hạn mức một lần, ngày hoặc tháng | Giảm số tiền hoặc chờ sang kỳ sau |
| `FEE_CHANGED` | 409 | `expectedFee` khác phí hiện tại | Hiện phí mới, người dùng xác nhận, gửi lại **cùng key** |
| `INVALID_TRANSFER` | 400 | Người nhận không tồn tại hoặc bị khóa, tự chuyển cho mình, sai loại tiền | Sửa dữ liệu |
| `WALLET_NOT_FOUND` | 404 | Không tìm thấy ví | Không retry |
| `WALLET_NOT_ACTIVE` | 409 | Ví bị đóng băng hoặc đã đóng | Liên hệ hỗ trợ |
| `QR_INVALID` | 400 | QR sai định dạng hoặc bị sửa (sai chữ ký) | Không dùng QR này |
| `QR_EXPIRED` | 400 | QR có số tiền đã quá 15 phút | Xin người nhận tạo mã mới |
| `TRANSACTION_NOT_REVERSIBLE` | 422 | Chỉ hoàn được giao dịch `COMPLETED` loại TRANSFER, CASH_IN, CASH_OUT | Không retry |
| `TRANSACTION_ALREADY_REVERSED` | 409 | Giao dịch đã được hoàn | Không retry |
| `REVERSAL_INSUFFICIENT_FUNDS` | 422 | Ví USER không còn đủ tiền để hoàn (không bao giờ để âm) | Xử lý thủ công |
| `SCHEDULE_LIMIT_REACHED` | 422 | Đã có tối đa 10 lịch đang hoạt động hoặc tạm dừng | Hủy bớt lịch cũ |

### Idempotency và tranh chấp

| Code | HTTP | Ý nghĩa | Client nên làm gì |
|---|---|---|---|
| `IDEMPOTENCY_KEY_REUSED` | 409 | Key đã dùng cho một request **khác nội dung** | Lỗi phía client: sinh key mới cho thao tác mới |
| `IDEMPOTENCY_IN_PROGRESS` | 409 | Key đang được xử lý (lưới an toàn; bình thường request trùng sẽ chờ rồi replay) | Thử lại sau giây lát, **cùng key** |
| `RESOURCE_BUSY` | 409 | Chờ khóa quá `lock_timeout` (5 s), hoặc xung đột version | Thử lại **cùng key** |
| `DATA_CONFLICT` | 409 | Dữ liệu vừa đổi ở nơi khác (ví dụ PIN đã được đổi) | Tải lại rồi thử lại |
| `INVALID_STATE_TRANSITION` | 409 | Chuyển trạng thái không hợp lệ (ví dụ requeue sự kiện chưa `FAILED`, resume lịch đã hủy) | Tải lại trạng thái |
| `PHONE_ALREADY_EXISTS` | 409 | Số điện thoại đã đăng ký | Đăng nhập thay vì đăng ký |
| `EMAIL_ALREADY_EXISTS` | 409 | Email đã được dùng | Dùng email khác |

### Quản trị và merchant

| Code | HTTP | Ý nghĩa | Client nên làm gì |
|---|---|---|---|
| `CANNOT_LOCK_SELF` | 422 | Admin tự khóa chính mình | Không cho phép |
| `CANNOT_LOCK_ADMIN` | 422 | Khóa tài khoản ADMIN qua API | Không cho phép |
| `SYSTEM_WALLET_PROTECTED` | 422 | Đóng băng hoặc mở ví SYSTEM | Không cho phép |
| `WEBHOOK_URL_REJECTED` | 400 | URL webhook không phải https, trỏ tới IP nội bộ, hoặc không phân giải được | Dùng URL https công khai |
| `WEBHOOK_LIMIT_REACHED` | 422 | Đã có tối đa 5 endpoint | Xóa bớt endpoint |

### Lỗi chung

| Code | HTTP | Ý nghĩa | Client nên làm gì |
|---|---|---|---|
| `BUSINESS_ERROR` | 422 | Vi phạm quy tắc nghiệp vụ chung | Đọc `detail` |
| `SERVICE_BUSY` | 503 | Hết connection DB trong thời gian chờ | Thử lại sau `Retry-After`, **cùng key** |
| `INTERNAL_ERROR` | 500 | Lỗi không mong đợi (đã ghi log phía server) | Thử lại **cùng key**; idempotency đảm bảo không trừ tiền hai lần |
