# Chạy dự án trong VS Code (backend + admin-web + mobile)

Hướng dẫn cho máy dev hiện tại: Pop!_OS, VS Code cài bằng **Flatpak**, PostgreSQL và Redis cài native,
RabbitMQ chạy bằng Docker. Cách chạy bằng Docker Compose cho cả hệ thống: xem [deployment.md](deployment.md).

## 0. Vì sao cần cấu hình terminal riêng

VS Code Flatpak chạy trong sandbox. Terminal mặc định của nó **không thấy** `java`, `mvn`, `npm`, `flutter`
(chúng nằm trong sdkman, nvm, `~/development/flutter` của máy thật). File `.vscode/settings.json` (chỉ có trên
máy, `.vscode/` nằm trong `.gitignore`) đặt terminal và task chạy qua:

```
/usr/bin/flatpak-spawn --host bash -i
```

tức là bash của máy thật, có nạp `~/.bashrc`. Sau khi sửa cấu hình: `Ctrl+Shift+P` → **Developer: Reload Window**,
rồi mở terminal mới (`` Ctrl+` ``). Kiểm tra: `which java mvn npm flutter` phải ra đủ 4 đường dẫn.

## 1. Chuẩn bị (một lần)

| Việc | Lệnh / cách làm |
|---|---|
| File môi trường backend | `.env` ở thư mục gốc (mẫu: `.env.example`). Không commit. |
| File môi trường admin-web | `admin-web/.env.local` với `VITE_API_URL=http://localhost:8080` (mẫu: `admin-web/.env.example`). |
| Tài khoản ADMIN đầu tiên | `ADMIN_BOOTSTRAP_PHONE` + `ADMIN_BOOTSTRAP_PASSWORD_HASH` trong `.env`, xem [admin-bootstrap.md](admin-bootstrap.md). |
| Extension (tùy chọn) | **Flutter** (Dart-Code) nếu muốn tô màu/gợi ý Dart. Chạy app thì dùng task bên dưới là đủ. |

## 2. Thứ tự chạy

Mọi bước đều có sẵn task: `Ctrl+Shift+P` → **Tasks: Run Task** → chọn theo số. Mỗi task chạy trong một tab
terminal riêng; dừng bằng `Ctrl+C` trong tab đó (hoặc biểu tượng thùng rác).

| # | Task | Làm gì | Xong khi |
|---|---|---|---|
| 1 | Hạ tầng: RabbitMQ | `docker compose ... up -d rabbitmq`, kiểm PostgreSQL/Redis đang chạy | in `active` 2 lần |
| 2a | Backend (DB dev) | `mvn spring-boot:run`, profile `dev`, DB `mock_ewallet` | log có `Started EWalletApplication` |
| 2b | Backend (DB test) | như 2a nhưng DB `mock_ewallet_test` (dữ liệu demo đã có sẵn) | như trên |
| 3 | Admin web | `npm install && npm run dev` | mở http://localhost:5173 |
| 4a | adb reverse | chuyển cổng 8080 của điện thoại về máy tính | in `tcp:8080 tcp:8080` |
| 4b | Mobile trên điện thoại | `flutter run` (tự chạy 4a trước) | app mở trên điện thoại |
| 4c | Mobile bản web | `flutter run -d web-server --web-port 5174` | mở http://localhost:5174 |

Chỉ chạy **một** trong 2a/2b (cùng cổng 8080). Profile `dev` bật Swagger (http://localhost:8080/swagger-ui.html)
và in mã OTP ra log backend: tìm dòng `[MOCK SMS]` trong tab của task 2a/2b.

Lệnh tương đương nếu gõ tay trong terminal (thư mục gốc dự án):

```bash
set -a && . ./.env && set +a && SPRING_PROFILES_ACTIVE=dev ALLOWED_ORIGINS=http://localhost:5173,http://localhost:5174 mvn spring-boot:run
```

```bash
cd admin-web && npm run dev
```

```bash
~/Android/Sdk/platform-tools/adb reverse tcp:8080 tcp:8080 && cd mobile && flutter run --dart-define=API_BASE_URL=http://localhost:8080
```

## 3. Mobile trên điện thoại thật

1. Bật **Tùy chọn nhà phát triển** → **Gỡ lỗi USB** (Xiaomi: bật thêm **Gỡ lỗi USB (Cài đặt bảo mật)** và
   **Cài đặt qua USB**). Cắm cáp, chấp nhận hộp thoại "Cho phép gỡ lỗi USB".
2. `~/Android/Sdk/platform-tools/adb devices` phải thấy máy ở trạng thái `device`.
3. Chạy task **4b**. Trong tab đó: `r` = hot reload, `R` = hot restart, `q` = thoát.

Vì sao `localhost` mà không phải IP của máy tính: bản debug chỉ cho HTTP không mã hóa tới `localhost`,
`127.0.0.1`, `10.0.2.2` (`mobile/android/app/src/debug/res/xml/network_security_config.xml`). `adb reverse` làm
`localhost:8080` trên điện thoại trỏ về backend trên máy tính.

**Rút/cắm lại cáp sẽ xóa `adb reverse`**: chạy lại task 4a (app báo không kết nối được server là dấu hiệu).

Không dùng cáp: Wi-Fi debugging chỉ được khi máy tính và điện thoại "thấy" nhau trong mạng (thử
`ping <IP điện thoại>`). Router có bật cách ly máy khách (AP isolation) thì không được; dùng hotspot của điện
thoại cho máy tính. Sau khi đã thử `adb tcpip`, quay lại USB bằng `~/Android/Sdk/platform-tools/adb usb`.

## 4. Kiểm thử

| Task | Ghi chú |
|---|---|
| Test: backend | `mvn test` trên DB test (`mock_ewallet_test`), không bao giờ trên DB dev. Test E2E/RabbitMQ cần Docker, tự bỏ qua nếu không có. |
| Test: mobile | `flutter analyze && flutter test`. |
| admin-web | `cd admin-web && npm run lint && npm run build`. |

## 5. Lỗi thường gặp

| Triệu chứng | Nguyên nhân / cách xử lý |
|---|---|
| `java: command not found` trong terminal VS Code | Terminal còn là shell sandbox: Reload Window, mở terminal mới (profile `host-bash`). |
| `Port 8080 was already in use` | Đang có backend khác chạy (task khác hoặc `java -jar`). `ss -ltnp \| grep 8080` để tìm, dừng nó rồi chạy lại. |
| `NoClassDefFoundError` / `NoSuchFileException` trong `target/` khi `mvn test` | Red Hat Java đang biên dịch cùng `target/classes`: đợi nó xong rồi chạy lại. |
| Admin web báo "Không kết nối được tới máy chủ API" | Backend chưa chạy, hoặc `ALLOWED_ORIGINS` thiếu `http://localhost:5173`. |
| App điện thoại không kết nối được | `adb reverse --list` rỗng → chạy task 4a. |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | App cũ ký bằng khóa debug khác (vd. cài từ Android Studio). `flutter run` tự gỡ và cài lại; dữ liệu đăng nhập trên máy bị xóa. |
| Backend báo không kết nối RabbitMQ | Chưa chạy task 1. App vẫn chạy (outbox chờ broker), nhưng thông báo sẽ không gửi. |
