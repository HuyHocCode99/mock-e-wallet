# Kịch bản demo 10 phút

**Mục tiêu:** cho hội đồng **thấy** các bất biến về tiền đứng vững — không trừ tiền hai lần, không mất tiền khi có 100 request đồng thời, đối soát luôn khớp, hoàn tiền bằng bút toán ngược. Kèm theo là webhook có chữ ký và lệnh chuyển hẹn giờ.

**Cách dùng:**
- Mọi lệnh chạy trong **một** terminal bash, theo đúng thứ tự, vì biến (token, id) được giữ giữa các bước.
- Đã chạy thử toàn bộ trên máy dev (profile `dev`, DB test), xem mục cuối.

| Phút | Bước | Thông điệp chính |
|---|---|---|
| 0:00 | 1. Đăng ký, đăng nhập, đặt PIN | JWT 15 phút + refresh token; PIN băm BCrypt |
| 1:00 | 2. Nạp tiền | Kế toán kép: tiền vào từ ví `SYSTEM_CASH` |
| 1:45 | 3. Chuyển tiền + tạo lệnh hẹn giờ | PIN ngoài transaction; khóa ví theo thứ tự UUID |
| 3:00 | 4. Gửi trùng key | Replay đúng response cũ; khác nội dung thì 409 |
| 4:00 | 5. 100 request đồng thời | Không mất cập nhật; trùng key song song vẫn chỉ +1 |
| 5:30 | 6. Đối soát | 6 kiểm tra, tổng mọi ví = 0 |
| 6:15 | 7. Hoàn tiền | Bút toán ngược, không sửa dòng cũ; không hoàn hai lần |
| 7:30 | 8. Webhook merchant | Outbox, HMAC, gửi ngoài transaction |
| 9:00 | 9. Kiểm lệnh hẹn giờ | Đã tự chạy trong lúc demo |

## 0. Chuẩn bị (trước giờ demo)

1. **Chạy app với profile `dev`.** Profile này in OTP ra log, cho webhook dùng http, và bật Swagger UI. Chọn một trong hai cách:
   - **Docker:** đặt `SPRING_PROFILES_ACTIVE=dev` trong `.env`, rồi chạy `docker compose up -d --build --wait`.
   - **Native:** `set -a && . ./.env && set +a && SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run`.
2. **Tài khoản ADMIN đầu tiên** đã có ([admin-bootstrap.md](admin-bootstrap.md)). Nhớ số điện thoại và mật khẩu.
3. **Webhook:** mở https://webhook.site trên trình duyệt, chép **URL riêng** của bạn (`https://webhook.site/<uuid>`). Nếu không có internet, xem phương án thay thế ở bước 8.
4. **Công cụ:** cần `curl`, `jq`, `openssl`.
5. **Mở sẵn hai tab trình duyệt:** admin web (http://localhost:8081 hoặc 5173) và webhook.site.

**Khai báo hàm tiện ích** (dán một lần):

```bash
export BASE=http://localhost:8080
PIN=271828
uuid() { cat /proc/sys/kernel/random/uuid; }
# post PATH [TOKEN] [IDEMPOTENCY_KEY] JSON
post() { curl -s -X POST "$BASE$1" -H 'Content-Type: application/json' \
           ${2:+-H "Authorization: Bearer $2"} ${3:+-H "X-Idempotency-Key: $3"} -d "$4"; }
get()  { curl -s "$BASE$1" -H "Authorization: Bearer $2"; }
balance() { get /api/v1/wallet "$1" | jq -r .data.balance; }
export -f uuid
```

## 1. Đăng ký, đăng nhập, đặt PIN (1 phút)

```bash
ALICE=09$(shuf -i 10000000-99999999 -n1); BOB=03$(shuf -i 10000000-99999999 -n1)
post /api/v1/auth/register "" "" "{\"phone\":\"$ALICE\",\"password\":\"Demo1234\",\"fullName\":\"Alice\"}" | jq -c .data
BOB_ID=$(post /api/v1/auth/register "" "" "{\"phone\":\"$BOB\",\"password\":\"Demo1234\",\"fullName\":\"Bob\"}" | jq -r .data.userId)

A=$(post /api/v1/auth/login "" "" "{\"phone\":\"$ALICE\",\"password\":\"Demo1234\"}" | jq -r .data.accessToken)
B_LOGIN=$(post /api/v1/auth/login "" "" "{\"phone\":\"$BOB\",\"password\":\"Demo1234\"}")
B=$(jq -r .data.accessToken <<<"$B_LOGIN"); B_REFRESH=$(jq -r .data.refreshToken <<<"$B_LOGIN")
jq -c '.data | {tokenType, expiresIn, refreshExpiresAt}' <<<"$B_LOGIN"

post /api/v1/auth/pin "$A" "" "{\"newPin\":\"$PIN\"}" | jq -c '{code, message}'
post /api/v1/auth/pin "$B" "" '{"newPin":"123456"}' | jq -c '{status, code}'
```

**Nói:**
- Mật khẩu và PIN được băm BCrypt.
- Access token sống 15 phút; refresh token dùng một lần và đổi mới mỗi lần refresh.
- PIN `123456` bị từ chối (`WEAK_PIN`).

## 2. Nạp tiền (45 giây)

```bash
post /api/v1/wallet/cash-in "$A" "$(uuid)" '{"amount":"1000000"}' | jq -c '.data | {type, status, amount, balanceAfter}'
balance "$A"
```

**Nói:**
- Một giao dịch `CASH_IN` có 2 bút toán: DEBIT `SYSTEM_CASH`, CREDIT ví Alice.
- `SYSTEM_CASH` là ví đối ứng của "tiền từ bên ngoài", nên được phép âm. Tổng mọi ví luôn bằng 0.
- Tiền là chuỗi `"1000000.0000"`, không phải số thực.

## 3. Chuyển tiền và tạo lệnh hẹn giờ (1 phút 15 giây)

```bash
KEY=$(uuid)
T1=$(post /api/v1/transfers "$A" "$KEY" "{\"receiverPhone\":\"$BOB\",\"amount\":\"150000\",\"pin\":\"$PIN\"}")
jq -c '.data | {transactionId, status, amount, feeAmount, senderBalanceAfter}' <<<"$T1"
TX=$(jq -r .data.transactionId <<<"$T1")
echo "Alice: $(balance "$A")  Bob: $(balance "$B")"

# Lệnh chuyển 20.000 đ chạy sau 90 giây: sẽ tự chạy trong lúc demo các bước sau
RUN_AT=$(date -u -d '+90 seconds' +%Y-%m-%dT%H:%M:%SZ)
S=$(post /api/v1/scheduled-transfers "$A" "$(uuid)" \
    "{\"receiverPhone\":\"$BOB\",\"amount\":\"20000\",\"scheduleType\":\"ONCE\",\"runAt\":\"$RUN_AT\",\"pin\":\"$PIN\"}")
SID=$(jq -r .data.id <<<"$S"); jq -c '.data | {id, status, nextRunAt}' <<<"$S"
```

**Nói** (có thể mở [architecture.md](architecture.md) mục 3):
1. PIN được kiểm **ngoài** transaction, bằng BCrypt, sau khi đã tăng bộ đếm lượt thử trong Redis.
2. Trong một transaction: claim key idempotency → khóa hai ví `FOR UPDATE` theo thứ tự UUID → kiểm hạn mức và số dư → ghi giao dịch và 2 bút toán → ghi outbox → lưu response.
3. Lúc COMMIT, trigger kiểm DEBIT = CREDIT.
4. Lệnh hẹn giờ đã kiểm PIN **một lần** lúc tạo. Mỗi lần chạy vẫn qua phí, khóa, hạn mức và số dư như một lệnh chuyển bình thường.

## 4. Gửi trùng `X-Idempotency-Key` (1 phút)

Gửi lại **đúng** request ở bước 3 (giả lập client mất response rồi retry):

```bash
curl -s -D - -o /tmp/replay.json -X POST "$BASE/api/v1/transfers" -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $A" -H "X-Idempotency-Key: $KEY" \
  -d "{\"receiverPhone\":\"$BOB\",\"amount\":\"150000\",\"pin\":\"$PIN\"}" | grep -iE '^HTTP|x-idempotency-replayed'
echo "Cùng transactionId? $( [ "$(jq -r .data.transactionId /tmp/replay.json)" = "$TX" ] && echo có )"
echo "Alice vẫn là: $(balance "$A")"

# Cùng key nhưng khác số tiền
post /api/v1/transfers "$A" "$KEY" "{\"receiverPhone\":\"$BOB\",\"amount\":\"999\",\"pin\":\"$PIN\"}" | jq -c '{status, code}'
```

**Kết quả mong đợi:**
- `HTTP/1.1 201`, `X-Idempotency-Replayed: true`, cùng `transactionId`, số dư không đổi.
- Request khác số tiền nhận `{"status":409,"code":"IDEMPOTENCY_KEY_REUSED"}`.

**Nói:** key được ghi **trong cùng transaction** với tiền (`INSERT … ON CONFLICT DO NOTHING`), nên không có trạng thái "đã trừ tiền nhưng chưa lưu key".

## 5. 100 request đồng thời (1 phút 30 giây)

**100 lần nạp 1.000 đ song song vào ví Bob,** mỗi lần một key khác nhau:

```bash
export BASE B
cashin() { curl -s -o /dev/null -w '%{http_code}\n' -X POST "$BASE/api/v1/wallet/cash-in" \
  -H 'Content-Type: application/json' -H "Authorization: Bearer $B" -H "X-Idempotency-Key: $(uuid)" \
  -d '{"amount":"1000"}'; }
export -f cashin
BEFORE=$(balance "$B")
seq 100 | xargs -P 100 -I{} bash -c cashin | sort | uniq -c
echo "Bob: $BEFORE -> $(balance "$B")   (phải tăng đúng 100000)"
```

**20 request song song với CÙNG một key:**

```bash
export DUP=$(uuid)
dup() { curl -s -D - -o /dev/null -X POST "$BASE/api/v1/wallet/cash-in" -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $B" -H "X-Idempotency-Key: $DUP" -d '{"amount":"5000"}' \
  | grep -qi 'x-idempotency-replayed: true' && echo replay || echo "chạy thật"; }
export -f dup
BEFORE=$(balance "$B")
seq 20 | xargs -P 20 -I{} bash -c dup | sort | uniq -c
echo "Bob: $BEFORE -> $(balance "$B")   (phải tăng đúng 5000)"
```

**Kết quả mong đợi:**
- `100 201` và số dư tăng **đúng** 100.000 đ: không mất lần cập nhật nào, dù cả 100 request cùng ghi vào ví Bob và ví `SYSTEM_CASH`.
- `1 chạy thật`, `19 replay`, số dư tăng đúng 5.000 đ.

**Nói:**
- Khóa bi quan xếp hàng các request trên cùng một hàng.
- Request trùng key chờ ở ràng buộc UNIQUE, rồi đọc response đã lưu.
- Load test với 200–500 luồng (JMeter) cho cùng kết quả: [performance.md](performance.md).

**Phần thêm (nếu còn thời gian): giới hạn thử PIN dưới tải.** 20 lệnh chuyển song song từ ví Alice chỉ được kiểm PIN **5** lần, vì lượt thử được đếm trước khi chạy BCrypt:

```bash
export A BOB PIN
xfer() { curl -s -o /dev/null -w '%{http_code}\n' -X POST "$BASE/api/v1/transfers" -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $A" -H "X-Idempotency-Key: $(uuid)" \
  -d "{\"receiverPhone\":\"$BOB\",\"amount\":\"1\",\"pin\":\"$PIN\"}"; }
export -f xfer
seq 20 | xargs -P 20 -I{} bash -c xfer | sort | uniq -c
```

Kết quả mong đợi: `5 201` và `15 429`.

## 6. Đối soát (45 giây)

Đăng nhập ADMIN. Mật khẩu không hiện trên màn hình và không nằm trong lịch sử shell:

```bash
read -rp 'Admin phone: ' ADMIN_PHONE; read -rsp 'Admin password: ' ADMIN_PW; echo
ADM=$(jq -n --arg p "$ADMIN_PHONE" --arg w "$ADMIN_PW" '{phone:$p,password:$w}' \
      | curl -s -X POST "$BASE/api/v1/auth/login" -H 'Content-Type: application/json' --data @- | jq -r .data.accessToken)
unset ADMIN_PW
get /api/v1/admin/reconciliation "$ADM" | jq -c '.data | {ok, isolationLevel, walletsChecked, transactionsChecked, ledgerEntriesChecked, issues: (.issues | length)}'
```

**Kết quả mong đợi:** `"ok": true`, `"issues": 0`.

**Nói:**
- 6 kiểm tra chạy trong một snapshot `REPEATABLE READ`. Ví dụ: mỗi ví có `balance = SUM(CREDIT) − SUM(DEBIT)`; tổng DEBIT = tổng CREDIT; tổng DEBIT của mỗi giao dịch = amount + fee.
- Job chạy lúc 02:30 mỗi đêm. Admin web có trang "Đối soát".

## 7. Hoàn tiền (1 phút 15 giây)

```bash
echo "Trước:  Alice $(balance "$A")  Bob $(balance "$B")"
post /api/v1/admin/transactions/$TX/reverse "$ADM" "$(uuid)" '{"reason":"Demo: khách báo chuyển nhầm"}' \
  | jq -c '.data | {reversalTransactionId, originalTransactionId, originalStatus, amount}'
echo "Sau:    Alice $(balance "$A")  Bob $(balance "$B")"
get /api/v1/admin/transactions/$TX "$ADM" | jq -c '.data | {status: .transaction.status, reversedBy: .reversedByTransactionId, ledger: [.ledger[] | {direction, amount}]}'

# Hoàn lần hai, key mới
post /api/v1/admin/transactions/$TX/reverse "$ADM" "$(uuid)" '{"reason":"lần hai"}' | jq -c '{status, code}'
```

**Kết quả mong đợi:**
- Bob −150.000, Alice +150.000. Giao dịch gốc chuyển sang `REVERSED`.
- Lần hai nhận `409 TRANSACTION_ALREADY_REVERSED`.
- Mở admin web, trang **Nhật ký**: có dòng `TRANSACTION_REVERSE` kèm lý do.

**Nói:**
- Không sửa hay xóa dòng ledger cũ (trigger chặn). Thay vào đó ghi giao dịch `REVERSAL` với các bút toán ngược chiều.
- Khóa dòng giao dịch gốc **trước**, rồi mới khóa ví.
- Index UNIQUE `uq_tx_reversal_of` là lớp chặn cuối.

## 8. Webhook merchant (1 phút 30 giây)

Admin đổi Bob thành MERCHANT. Bob **refresh** token để nhận role mới, vì role được đọc lại từ DB:

```bash
post /api/v1/admin/users/$BOB_ID/role "$ADM" "$(uuid)" '{"role":"MERCHANT","reason":"Demo webhook"}' | jq -c '.data | {role}'
B_LOGIN=$(post /api/v1/auth/refresh "" "" "{\"refreshToken\":\"$B_REFRESH\"}")
B=$(jq -r .data.accessToken <<<"$B_LOGIN")
cut -d. -f2 <<<"$B" | tr '_-' '/+' | base64 -d 2>/dev/null | jq -c '{role}'
```

Đăng ký URL webhook. **Thay bằng URL webhook.site của bạn:**

```bash
HOOK_URL=https://webhook.site/your-unique-id
W=$(post /api/v1/merchant/webhooks "$B" "$(uuid)" "{\"url\":\"$HOOK_URL\"}")
SECRET=$(jq -r .data.secret <<<"$W"); jq -c '.data.endpoint | {id, url, active}' <<<"$W"
post /api/v1/transfers "$A" "$(uuid)" "{\"receiverPhone\":\"$BOB\",\"amount\":\"30000\",\"pin\":\"$PIN\"}" | jq -r .data.transactionId
```

**Trong khoảng 2 giây, webhook.site nhận một `POST`** có các header `X-Event-Id`, `X-Timestamp`, `X-Signature`.

Kiểm chữ ký: chép `X-Timestamp` và **nguyên văn** body từ webhook.site:

```bash
TS=1762500000                  # thay bằng X-Timestamp
BODY='{"...":"..."}'           # thay bằng raw body
printf '%s.%s' "$TS" "$BODY" | openssl dgst -sha256 -hmac "$SECRET" | awk '{print $2}'
```

Chuỗi hex in ra phải trùng `X-Signature`.

**Nói:**
- Sự kiện được ghi vào `outbox_events` **trong cùng transaction** với tiền.
- `WebhookDispatcher` gửi **ngoài** transaction, ký HMAC-SHA256 trên `timestamp.body`.
- Lỗi thì retry với backoff mũ; lỗi 10 lần liên tiếp thì endpoint bị tắt.
- Secret lưu mã hóa AES-256-GCM và chỉ hiện một lần.
- URL bị chặn nếu trỏ tới IP nội bộ (chống SSRF).

**Không có internet:** `webhook.site` cần mạng, và bộ chặn SSRF không cho URL nội bộ. Thay vào đó, chạy test tích hợp dùng một server merchant cục bộ, kiểm chữ ký bằng code mẫu trong [merchant-webhooks.md](merchant-webhooks.md):

```bash
set -a && . ./.env && set +a && mvn -q test -Dtest=WebhookIntegrationTest
```

## 9. Kiểm lệnh hẹn giờ (30 giây)

Lệnh tạo ở bước 3 đã tới giờ. Bộ chạy lịch quét mỗi 15 giây:

```bash
until [ "$(get /api/v1/scheduled-transfers/$SID "$A" | jq -r .data.status)" != ACTIVE ]; do sleep 5; done
get /api/v1/scheduled-transfers/$SID "$A" | jq -c '.data | {status, runCount, lastRunAt, lastError}'
get "/api/v1/wallet/transactions?limit=3" "$B" | jq -c '.data.items[] | {type, direction, amount, createdAt}'
```

**Kết quả mong đợi:** `"status":"COMPLETED","runCount":1`, và lịch sử của Bob có khoản `+20000.0000`.

**Nói:**
- Key idempotency của mỗi lần chạy là `sched:{id}:{epochSecond}`, kèm ràng buộc `uq_tx_sched_run`. Nhờ vậy dù hai instance cùng quét, hoặc app chết giữa chừng, một lần chạy không bao giờ trừ tiền hai lần.

**Kết thúc:** chạy lại đối soát ở bước 6 → vẫn `ok: true`.

## Nếu có câu hỏi thêm

- **Kiến trúc và lý do thiết kế:** [architecture.md](architecture.md), [design-decisions.md](design-decisions.md).
- **Số liệu tải:** [performance.md](performance.md).
- **Swagger UI:** http://localhost:8080/swagger-ui.html (profile `dev`).

## Đã chạy thử

Toàn bộ các lệnh trên đã chạy ngày 2026-11-07 trên app thật (profile `dev`, DB `mock_ewallet_test`). Kết quả khớp với mục "Kết quả mong đợi". Hai điểm khác lúc chạy thử:
- **Bước 6:** dùng một ADMIN test, không phải ADMIN bootstrap.
- **Bước 8:** URL webhook trỏ tới một server nhận cục bộ (được miễn chặn SSRF **chỉ trong lần chạy thử đó**) thay cho webhook.site. Chữ ký tính bằng lệnh `openssl` ở trên trùng với `X-Signature` nhận được.
