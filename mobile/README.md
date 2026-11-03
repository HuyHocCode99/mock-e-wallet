# Mock E-Wallet: ứng dụng mobile (Flutter)

App ví cho người dùng cuối: đăng ký/đăng nhập, xem số dư và lịch sử, chuyển tiền (PIN, OTP khi số tiền lớn), QR nhận tiền, quét QR, nạp/rút tiền.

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
| **Linux desktop** | `flutter run -d linux` | Lần đầu cần `sudo apt install libsecret-1-dev libjsoncpp-dev`, vì `flutter_secure_storage` dùng libsecret. Cửa sổ mặc định 430×900 cho giống điện thoại. |
| **Web (Chrome)** | `flutter run -d chrome --web-port 5174` | Cần thêm origin vào CORS (xem trên). |
| **Android emulator** | `flutter run -d emulator-5554` | App tự gọi `http://10.0.2.2:8080`. Từ emulator, địa chỉ này trỏ về máy host. |
| **Điện thoại Android thật** | `adb reverse tcp:8080 tcp:8080`<br>`flutter run --dart-define=API_BASE_URL=http://localhost:8080` | |

- Đổi địa chỉ API: `--dart-define=API_BASE_URL=http://...`. Giá trị được nhúng lúc build, xem `lib/app/config.dart`.
- Chỉ bản **debug** Android được gọi HTTP thường (cleartext), và chỉ tới `10.0.2.2`, `localhost`, `127.0.0.1` (xem `android/app/src/debug/res/xml/network_security_config.xml`). Bản release chỉ cho HTTPS.
- Máy dev hiện chưa có Android SDK đầy đủ. Muốn chạy Android: cài `cmdline-tools`, chạy `flutter doctor --android-licenses`, rồi tạo AVD trong Android Studio.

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
| `/qr` | QR nhận tiền do server ký số. Có thể thêm số tiền và nội dung, hoặc sao chép chuỗi mã. |
| `/scan` | Quét bằng camera (Android/iOS/macOS/web), hoặc dán chuỗi mã. Server kiểm tra chữ ký rồi điền sẵn form chuyển tiền. |
| `/cash` | Nạp tiền (không cần PIN) và rút tiền (cần PIN), mô phỏng qua "ngân hàng liên kết". |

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

**Chống bấm hai lần:**
- `PrimaryButton` bị khóa trong lúc chờ.
- Bàn phím PIN bị tắt trong lúc gửi.
- Sheet xác nhận không đóng được trong lúc gửi (`PopScope`).

**PIN và OTP:**
- Backend kiểm tra PIN trước OTP, nên PIN sai không làm mất OTP.
- Vì vậy app giữ OTP đã nhập: người dùng chỉ cần nhập lại PIN, không phải xin OTP mới (mỗi 5 phút chỉ được xin 3 lần).

**Token:**
- JWT lưu trong `flutter_secure_storage`: Keychain trên iOS, Keystore trên Android, libsecret trên Linux. **Không** lưu trong SharedPreferences, vì đó là file thường.
- Lúc mở app, nếu token đã hết hạn thì xóa token và chuyển về màn đăng nhập.
- Khi nhận 401: xóa token, rồi router tự chuyển về `/login` với thông báo "phiên đã hết hạn". Lỗi 403 (ví dụ sai PIN) thì **không** đăng xuất.

**Router guard (`app/router.dart`):**
- Chuyển hướng (redirect) dựa theo trạng thái đăng nhập: đang tải → `/splash`, chưa đăng nhập → `/login`, mới đăng ký → bắt buộc `/pin`.
- Guard này chỉ phục vụ trải nghiệm người dùng. Bảo mật thật nằm ở backend.

## Giới hạn đã biết

- **Linux desktop không có camera:** `mobile_scanner` không hỗ trợ Linux, nên dùng cách dán chuỗi mã.
- **Web:** `flutter_secure_storage` mã hóa dữ liệu bằng WebCrypto rồi lưu vào localStorage, nên yếu hơn Keychain/Keystore (XSS vẫn đọc được). Bản web chỉ để demo.
- **Không có refresh token:** token sống 15 phút, hết hạn thì phải đăng nhập lại (đúng thiết kế backend).
- **Chưa kiểm thử trên Android/iOS thật**, vì máy dev chưa có SDK và emulator. Đã kiểm thử bằng `flutter test` và bản web với backend thật.
