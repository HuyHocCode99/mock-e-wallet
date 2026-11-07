# Mock E-Wallet: ứng dụng mobile (Flutter)

App ví cho người dùng cuối: đăng ký/đăng nhập, xem số dư và lịch sử, chuyển tiền (PIN, OTP khi số tiền lớn), QR nhận tiền, quét QR, nạp/rút tiền (rút lớn cần OTP), lịch chuyển tiền hẹn giờ/định kỳ.

**Phiên bản:** Flutter 3.47.8, Dart 3.13.7.

**Thư viện** (đã được duyệt):

| Thư viện | Dùng cho |
|---|---|
| `dio` | HTTP |
| `flutter_riverpod` | quản lý state |
| `go_router` | điều hướng |
| `flutter_secure_storage` | lưu token an toàn |
| `qr_flutter` | vẽ mã QR |
| `mobile_scanner` | quét QR bằng camera |

UUID, kiểu tiền (`Money`) và định dạng ngày được tự viết. Font là Be Vietnam Pro, đóng gói sẵn (giấy phép OFL, xem `assets/fonts/OFL.txt`).

## Chạy

### 1. Backend (ở thư mục gốc repo)

```bash
set -a && . ./.env && set +a && SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run
```

- Profile `dev` in mã OTP ra log, thay cho SMS: `[MOCK SMS] ... code 123456`.
- Chuyển tiền **lớn hơn 5.000.000 ₫** cần OTP.
- Chạy app bản web thì `.env` phải có origin của app, ví dụ `ALLOWED_ORIGINS=http://localhost:5173,http://localhost:5174`.

### 2. App

| Thiết bị | Lệnh | Ghi chú |
|---|---|---|
| **Linux desktop** | `flutter run -d linux` | Cần `libsecret-1-dev libjsoncpp-dev` (máy dev đã cài; `flutter build linux` chạy được). Cửa sổ mặc định 430×900 cho giống điện thoại. |
| **Web (Chrome)** | `flutter run -d chrome --web-port 5174` | Cần thêm origin vào CORS (xem trên). |
| **Android emulator** | `flutter run -d emulator-5554` | App tự gọi `http://10.0.2.2:8080`. Từ emulator, địa chỉ này trỏ về máy host. |
| **Điện thoại Android thật** | `adb reverse tcp:8080 tcp:8080`<br>`flutter run --dart-define=API_BASE_URL=http://localhost:8080` | |

- Đổi địa chỉ API: `--dart-define=API_BASE_URL=http://...`. Giá trị được nhúng lúc build, xem `lib/app/config.dart`.
- Chỉ bản **debug** Android được gọi HTTP thường (cleartext), và chỉ tới `10.0.2.2`, `localhost`, `127.0.0.1` (xem `android/app/src/debug/res/xml/network_security_config.xml`). Bản release chỉ cho HTTPS.
- Máy dev đã có Android SDK (`flutter doctor` không còn lỗi) và `flutter build apk --debug` chạy được. File ra ở `build/app/outputs/flutter-apk/app-debug.apk`: cài lên điện thoại bằng `adb install -r <file>` (bật USB debugging), rồi chạy `adb reverse tcp:8080 tcp:8080`. Chưa có AVD; tạo trong Android Studio (Device Manager) nếu muốn dùng emulator.

### 3. Kiểm tra

```bash
flutter analyze
```
```bash
flutter test
```
```bash
dart format lib test
```

Formatter dùng độ rộng dòng 120, cấu hình trong `analysis_options.yaml`.

## Màn hình

| Route | Nội dung |
|---|---|
| `/login`, `/register` | Validate ở client trước khi gửi. Lỗi theo từng ô lấy từ `errors` của ProblemDetail. Khi bị rate limit (429) thì báo số phút cần chờ. |
| `/pin` | Tạo mã PIN 6 số, bắt buộc ngay sau khi đăng ký (có nút "Để sau"). Đổi PIN: `/pin?mode=change`. |
| `/home` | Thẻ số dư (có nút ẩn số dư) và lịch sử giao dịch **cuộn vô hạn theo cursor**. Kéo xuống để làm mới. |
| `/transfer` | Nhập số điện thoại và số tiền, rồi mở sheet xác nhận: PIN → OTP (nếu server yêu cầu) → màn hình thành công. |
| `/qr` | QR nhận tiền do server ký số. Có thể thêm số tiền và nội dung, hoặc sao chép chuỗi mã. QR có số tiền **hết hạn sau 15 phút** (hạn nằm trong phần được ký); màn hình hiện giờ hết hạn và nút "Làm mới mã". |
| `/scan` | Quét bằng camera (Android/iOS/macOS/web), hoặc dán chuỗi mã. Server kiểm tra chữ ký rồi điền sẵn form chuyển tiền. |
| `/cash` | Nạp tiền (không cần PIN) và rút tiền (cần PIN, thêm OTP khi số tiền lớn hơn 5.000.000 ₫), mô phỏng qua "ngân hàng liên kết". |
| `/schedules` | Lịch chuyển tiền của tôi: tạm dừng, chạy lại, hủy. Mở từ menu tài khoản, hoặc nút lịch ở màn Chuyển tiền. |
| `/schedules/new` | Tạo lịch một lần (ngày + giờ) hoặc định kỳ (hằng ngày / thứ 2–6 / hằng tuần / hằng tháng). PIN (và OTP nếu số tiền lớn) chỉ nhập một lần lúc tạo. |

## Thiết kế

**Lớp:**
- `data/` gồm `api/` (Dio, `ApiError`), `repositories/` và `storage/`.
- `domain/models` là DTO, tiền là `Money`.
- `presentation/` gồm `screens/`, `widgets/` và `state/` (Riverpod).
- Màn hình không gọi Dio trực tiếp mà đi qua repository.

**Tiền:**
- `Money` lưu `BigInt` theo đơn vị 1/10.000, khớp `NUMERIC(19,4)`. Không bao giờ dùng `double`.
- Gửi lên API dạng chuỗi `"1250000.0000"`.
- Hiển thị dạng `1.250.000 ₫`.

**Idempotency:**
- Mỗi *ý định* chuyển/nạp/rút có một UUID v4 (`IntentKey`).
- Vẫn giữ nguyên key đó khi bấm "Thử lại" sau timeout, và khi gửi lại kèm OTP.
- Key chỉ đổi khi giao dịch thành công, hoặc khi người dùng sửa người nhận, số tiền hay nội dung.
- Có test trong `test/state/idempotency_test.dart`.

**Kết quả không rõ:**
- Timeout hoặc mất mạng (`ApiError.outcomeUnknown`) nghĩa là server *có thể* đã xử lý xong.
- App giữ nguyên PIN/OTP và key, rồi hiện nút "Thử lại". Gửi lại thì server trả về kết quả đã lưu (replay), không trừ tiền lần hai.
- Lỗi 4xx thì kết quả đã rõ, nên app không tự retry.

**Phí (Task 18):**
- Màn chuyển tiền và nạp/rút lấy phí dự kiến từ `GET /api/v1/fees/quote`, nhưng chỉ khi người dùng ngừng gõ 300 ms (mixin `DebouncedFeeQuote`), nên mỗi số tiền chỉ gọi 1 request.
- Hiển thị "Phí … · Tổng trừ …" hoặc "Miễn phí giao dịch".
- Kiểm số dư với **số tiền + phí**. Nút Tiếp tục bị khóa cho tới khi biết phí.
- Sheet xác nhận và màn thành công hiện phí; phí thật lấy từ response (`feeAmount`).
- Lỗi `LIMIT_EXCEEDED` có thông báo riêng cho hạn mức mỗi giao dịch, ngày, tháng.

**Sheet xác nhận dùng chung (`widgets/secure_confirm_sheet.dart`):**
- Chuyển tiền, rút tiền và tạo lịch đều đi qua một luồng: PIN, rồi OTP nếu server trả `OTP_REQUIRED`, rồi kết quả.
- Mọi lần gửi trong một sheet (thử lại sau timeout, lần gửi kèm OTP, lần gửi lại sau `FEE_CHANGED`) dùng **cùng một idempotency key**.
- Gửi phí đã báo giá làm `expectedFee`. Gặp `FEE_CHANGED` thì báo giá lại, hiện phí mới, xin nhập lại PIN; OTP đã nhập vẫn được giữ.
- Có widget test cho cả hai luồng (`test/widgets/secure_confirm_sheet_test.dart`).

**Chống bấm hai lần:**
- `PrimaryButton` bị khóa trong lúc chờ.
- Bàn phím PIN bị tắt trong lúc gửi.
- Sheet xác nhận không đóng được trong lúc gửi (`PopScope`).

**PIN và OTP:**
- Backend kiểm tra PIN trước OTP, nên PIN sai không làm mất OTP.
- Vì vậy app giữ OTP đã nhập: người dùng chỉ cần nhập lại PIN, không phải xin OTP mới (mỗi 5 phút chỉ được xin 3 lần).

**Token:**
- Access token (JWT, 15 phút) và refresh token (7 ngày, dùng một lần) lưu trong `flutter_secure_storage`: Keychain trên iOS, Keystore trên Android, libsecret trên Linux. **Không** lưu trong SharedPreferences, vì đó là file thường.
- `ApiClient` tự làm mới phiên:
  - Access token còn dưới 30 giây thì refresh **trước** khi gửi.
  - Server trả 401 `TOKEN_EXPIRED` thì refresh rồi gửi lại **một lần** (cùng idempotency key, cùng body).
  - Nhiều request cùng lúc chỉ gửi **một** `/refresh` (single-flight).
- Lúc mở app: access token còn hạn thì vào thẳng. Hết hạn mà còn refresh token thì refresh trước. Refresh bị từ chối thì về màn đăng nhập với thông báo "phiên đã hết hạn". Mất mạng thì vẫn vào app, lần gọi sau thử lại.
- Refresh bị từ chối (401: token đã bị thu hồi, hết hạn hoặc bị dùng lại) thì xóa phiên và về `/login`. Lỗi 403 (ví dụ sai PIN) thì **không** đăng xuất.
- **Đăng xuất** gọi `/auth/logout` để thu hồi refresh token ở server (mất mạng thì vẫn đăng xuất trên máy). Menu có thêm **Đăng xuất mọi thiết bị** (`/auth/logout-all`), dùng khi mất điện thoại.

**Router guard (`app/router.dart`):**
- Chuyển hướng (redirect) dựa theo trạng thái đăng nhập: đang tải → `/splash`, chưa đăng nhập → `/login`, mới đăng ký → bắt buộc `/pin`.
- Guard này chỉ phục vụ trải nghiệm người dùng. Bảo mật thật nằm ở backend.

## Giới hạn đã biết

- **Linux desktop không có camera:** `mobile_scanner` không hỗ trợ Linux, nên dùng cách dán chuỗi mã.
- **Web:** `flutter_secure_storage` mã hóa dữ liệu bằng WebCrypto rồi lưu vào localStorage, nên yếu hơn Keychain/Keystore (XSS vẫn đọc được). Bản web chỉ để demo.
- **Chưa chạy trên điện thoại/emulator thật**: APK debug build được nhưng chưa cài lên máy nào, nên quét QR bằng camera chưa được thử. Đã kiểm thử bằng `flutter test` và bản web với backend thật (chuyển tiền, rút tiền có OTP, tạo/tạm dừng/hủy lịch, QR có hạn).
- **iOS** cần macOS + Xcode, máy dev là Linux nên không build được.
