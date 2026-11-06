# Phí và hạn mức (Task 18)

## Phí: ledger 3 dòng

**Chính sách:** bên bị DEBIT trả **amount + fee**, bên được CREDIT nhận **amount**, ví `SYSTEM_FEE` nhận **fee**.

| Loại giao dịch | DEBIT (amount + fee) | CREDIT (amount) | CREDIT (fee) |
|---|---|---|---|
| TRANSFER | ví người gửi | ví người nhận | SYSTEM_FEE |
| CASH_IN | SYSTEM_CASH (tiền từ ngân hàng) | ví user | SYSTEM_FEE |
| CASH_OUT | ví user | SYSTEM_CASH | SYSTEM_FEE |
| REVERSAL | lật ngược từng dòng của giao dịch gốc, nên phí được hoàn lại |||

- SUM(DEBIT) = amount + fee = SUM(CREDIT), đúng theo cách dựng.
- `fee = 0` thì chỉ có 2 dòng, vì ledger không cho phép dòng có số tiền 0.
- `transactions.fee_amount` lưu phí. Với REVERSAL, `fee_amount` là phí được hoàn.

**Đối soát** có thêm check **(f)**: tổng DEBIT của mỗi giao dịch phải bằng `amount + fee_amount`.

## Tính phí: `FeeCalculator` (class thuần, không đụng DB)

**Chọn rule:** rule phải thỏa đủ các điều kiện sau:
- `is_active`;
- cùng `transaction_type` và `currency`;
- `effective_from ≤ now < effective_to`;
- `min_amount ≤ amount < max_amount`. Cận dưới tính vào, cận trên không. `max_amount` NULL nghĩa là không có cận trên.

Nếu nhiều rule cùng khớp: chọn khoảng cụ thể nhất (`min_amount` lớn nhất), rồi đến `effective_from` mới nhất. Không rule nào khớp thì phí = 0.

**Công thức:**

| `fee_type` | Phí thô |
|---|---|
| FLAT | `flat_amount` |
| PERCENT | `amount × percent_rate` |
| FLAT_PLUS_PERCENT | `flat_amount + amount × percent_rate` |

Phí thô được làm tròn scale 4 bằng **HALF_UP**, sau đó mới áp `min_fee` (sàn) và `max_fee` (trần). HALF_UP là cách người dùng đọc hóa đơn, và trùng cách PostgreSQL làm tròn `NUMERIC`, nên số dùng để kiểm số dư đúng bằng số được ghi.

**Rule mặc định (V3):**

| Loại | Từ | Cách tính | Tối thiểu | Tối đa |
|---|---|---|---|---|
| TRANSFER | 10.000.000 | 0,1% | 10.000 | 30.000 |
| CASH_OUT | 1.000.000 | 1.000 + 0,05% | 2.000 | 15.000 |
| CASH_IN | | miễn phí (không có rule) | | |

**Tính phí trước khi khóa:** phí là hàm thuần của amount, loại, rule và thời điểm; khóa ví không bảo vệ thứ gì trong số đó. Phải biết phí trước để đưa `SYSTEM_FEE` vào **cùng một lần** `lockInOrder` (thứ tự UUID toàn cục). Khóa nó sau các ví khác có thể phá thứ tự và gây deadlock.

`SYSTEM_FEE` là **điểm nóng** giống `SYSTEM_CASH`: mọi giao dịch có phí đều xếp hàng trên dòng này. Giao dịch miễn phí không khóa nó.

## Hạn mức: `LimitService`

**Loại hạn mức:**
- `PER_TRANSACTION`: amount ≤ `max_amount`.
- `DAILY` / `MONTHLY`: tổng amount (không tính phí) ≤ `max_amount`, và số giao dịch ≤ `max_count` (nếu có).
  - Ngày/tháng là lịch theo `app.limits.zone = Asia/Ho_Chi_Minh`.

**Lượng đã dùng** = `SUM(amount)`, `COUNT(*)` trên `transactions` thỏa:
- `initiated_by = user` và `status = 'COMPLETED'`;
- khoảng thời gian `[đầu ngày/tháng, kế tiếp)`, dùng index `idx_tx_initiated_by`.

Giao dịch đã bị hoàn (REVERSED) trả lại hạn mức.

**Áp rule:** với mỗi cặp (transaction_type, limit_type):
- Rule riêng của user **thay thế** rule mặc định.
- Rule của loại cụ thể và rule `ALL` đều được áp. `ALL` cộng dồn mọi loại user khởi tạo.

**Phải kiểm SAU khi khóa ví người gửi:** khóa này tuần tự hóa mọi giao dịch của user. Request đến sau chờ request trước commit, rồi câu truy vấn tổng (READ COMMITTED, snapshot mới) đã thấy request trước. Nếu kiểm trước khi khóa, hai request song song cùng đọc một con số "đã dùng", cùng qua, và cùng vượt hạn mức. Có test 30 request song song cho cả 2 trường hợp: đúng 10 thành công, 20 bị `LIMIT_EXCEEDED`.

**Hạn mức mặc định (V3):**

| Loại | Kiểu | Số tiền tối đa | Số lần tối đa |
|---|---|---|---|
| TRANSFER | PER_TRANSACTION | 50.000.000 | |
| TRANSFER | DAILY | 200.000.000 | 300 |
| CASH_IN | DAILY | 200.000.000 | |
| CASH_OUT | DAILY | 100.000.000 | |
| ALL | MONTHLY | 2.000.000.000 | 3.000 |

Vượt hạn mức trả **422 `LIMIT_EXCEEDED`**. `detail` nêu hạn mức nào và trần là bao nhiêu, không bao giờ nêu số dư.

## Thứ tự trong `transferMoney`

```
1 validate input
2 idempotency claim (replay -> trả kết quả đã lưu)
3 resolve: user active, wallet ids, đọc fee rules (không khóa)
4 TÍNH PHÍ -> tập khóa = {gửi, nhận} + {SYSTEM_FEE nếu fee > 0}
5 lockInOrder(tập khóa), theo UUID tăng dần
6 kiểm tra ví (trên dòng đã khóa)
7 KIỂM TRA HẠN MỨC
8 kiểm tra số dư >= amount + fee
9 ghi: tiền, transactions(fee_amount), 2 hoặc 3 dòng ledger, outbox
10 idempotency complete
```

Cash-in và cash-out đi theo cùng thứ tự: khóa ví user cùng SYSTEM_CASH (và SYSTEM_FEE nếu có phí).

## API

| Method | Path | Ai | Ghi chú |
|---|---|---|---|
| GET | `/api/v1/fees/quote?type=TRANSFER&amount=…&currency=VND` | user đã đăng nhập | Trả `{fee, total}`. Chỉ tính, không khóa, không giữ chỗ |
| GET | `/api/v1/admin/fee-rules` | ADMIN | |
| POST / PUT | `/api/v1/admin/fee-rules[/{id}]` | ADMIN | Cần `X-Idempotency-Key`; kiểm tra giống các CHECK của DB |
| GET | `/api/v1/admin/limit-rules[?userId=]` | ADMIN | Không có `userId` thì trả rule mặc định |
| POST / PUT | `/api/v1/admin/limit-rules[/{id}]` | ADMIN | Mỗi chỗ (user/mặc định + loại + kiểu + currency) chỉ có 1 rule đang bật; trùng thì 409 |

- Rule không bao giờ bị xóa: muốn tắt thì đặt `active=false`.
- Mỗi lần tạo/sửa rule được ghi vào `admin_audit_log` kèm giá trị trước/sau. Admin-web có trang `/rules` để làm việc này.

## Phí đổi giữa lúc xem và lúc xác nhận: `expectedFee`

`POST /transfers`, `/wallet/cash-in`, `/wallet/cash-out` nhận thêm `expectedFee` (tùy chọn), là phí người dùng đã thấy từ `/fees/quote`:

- Phí thật khác `expectedFee` (so sánh theo giá trị, `10000` = `10000.0000`) thì trả **409 `FEE_CHANGED`**. Lỗi xảy ra **trước khi khóa ví**, nên chưa có gì thay đổi; `detail` nêu phí mới (không bao giờ nêu số dư).
- `expectedFee` **không nằm trong request hash**. Nó là điều kiện, không phải nội dung request: client gửi lại cùng `X-Idempotency-Key` với phí mới là hợp lệ. OTP đã nhập vẫn qua được, vì backend đã đánh dấu `used:` cho chính key đó.
- Không gửi `expectedFee` thì giữ hành vi cũ: server áp phí đang có hiệu lực.
- Lệnh định kỳ không có `expectedFee`: đây là ủy quyền đứng, mỗi lần chạy áp phí đang có hiệu lực lúc đó (giống lệnh chuyển tiền định kỳ của ngân hàng).
- Mobile: sheet xác nhận gửi phí đã báo giá. Gặp `FEE_CHANGED` thì báo giá lại, hiện phí mới, xin nhập lại PIN; vẫn giữ OTP và key.
- Thay đổi rule có hiệu lực với các giao dịch đọc rule sau thời điểm commit.
