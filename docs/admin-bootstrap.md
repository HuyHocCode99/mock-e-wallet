# Tạo tài khoản ADMIN đầu tiên

Repo **không chứa** mật khẩu hay hash nào. ADMIN đầu tiên được tạo lúc khởi động từ hai biến môi trường. Bước này chỉ chạy khi **chưa có ADMIN nào** trong DB.

## Cách làm
1. Sinh hash BCrypt. Mật khẩu được nhập ẩn: không hiện ra màn hình, không lưu vào lịch sử shell.
   ```bash
   scripts/bcrypt-hash.sh        # mặc định cost 10; ví dụ: scripts/bcrypt-hash.sh 12
   ```
2. Ghi vào `.env` (gitignored). **Bắt buộc dùng nháy đơn**, vì `set -a && . ./.env` sẽ coi `$2a`, `$10`... là biến shell và xóa mất chúng:
   ```
   ADMIN_BOOTSTRAP_PHONE=0900000001
   ADMIN_BOOTSTRAP_PASSWORD_HASH='$2a$10$....................................................'
   ```
3. Khởi động app. Log sẽ in `Admin bootstrap: created ADMIN 090****001`.
4. Đăng nhập bằng `POST /api/v1/auth/login`, rồi **xóa hai biến** khỏi `.env`. Để lại cũng vô hại, vì khi đã có ADMIN thì bước này bỏ qua.

## Vì sao cách này an toàn
- **Không có mật khẩu gốc ở đâu cả:** trong git, log hay env đều chỉ có hash. Hash vẫn nên coi là bí mật, vì có thể bị dò offline.
- **Chỉ chạy khi chưa có ADMIN**, nên khởi động lại hay chạy nhiều instance cũng không tạo thêm admin.
- **Không thăng cấp một tài khoản đã tồn tại** có cùng số điện thoại. Hệ thống không xác minh quyền sở hữu số (không có OTP), nên kẻ khác có thể đã đăng ký trước số đó.
- **Không giới hạn ở profile dev**, vì production cũng cần admin đầu tiên. Không có biến môi trường thì không có gì xảy ra.

## Các cách khác đã cân nhắc
| Cách | Lý do không chọn |
|---|---|
| Migration Flyway chứa sẵn tài khoản | Hash/mật khẩu nằm trong git **vĩnh viễn**, không xóa được khỏi lịch sử |
| Migration với placeholder từ env | Chỉ chạy một lần; thiếu biến lúc đó thì migration hỏng; không đổi được về sau |
| Đăng ký thường rồi thăng cấp số điện thoại qua env | Kẻ khác có thể đăng ký trước đúng số đó |
| SQL tay trên production | Không lặp lại được, không có dấu vết |

## Admin tiếp theo
Hiện chưa có API "tạo admin" (cố ý: mở rộng quyền là thao tác nhạy cảm). Nếu cần, nên thêm một endpoint riêng, chỉ ADMIN gọi được, có idempotency key và có dấu vết (bảng audit qua migration V2).
