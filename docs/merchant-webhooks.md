# Webhook cho merchant (Task 17)

Khi một giao dịch liên quan tới ví merchant hoàn tất (nhận chuyển khoản, nạp/rút, hoàn tiền), ví sẽ `POST` một sự kiện JSON tới URL merchant đã đăng ký, kèm chữ ký HMAC-SHA256.

## 1. Trở thành merchant

ADMIN đổi role qua API. Chỉ đổi được giữa USER và MERCHANT, không cấp được ADMIN:

```bash
curl -X POST http://localhost:8080/api/v1/admin/users/<userId>/role \
  -H "Authorization: Bearer <admin token>" -H "X-Idempotency-Key: $(uuidgen)" \
  -H "Content-Type: application/json" -d '{"role":"MERCHANT"}'
```

Token cũ vẫn mang role cũ, nên merchant phải **đăng nhập lại** để có token role MERCHANT. API merchant cũng kiểm tra lại role trong DB ở mỗi request.

**Hạ MERCHANT → USER (hoặc khóa tài khoản):** endpoint vẫn được giữ, nhưng ví ngừng gửi webhook cho người này:
- Lúc ghi outbox (`WebhookEventService.enqueue`), endpoint của chủ không còn là MERCHANT đang ACTIVE thì bị bỏ qua.
- Dispatcher cũng kiểm tra lại trước khi gửi. Các lần gửi đã xếp hàng từ trước bị bỏ (FAILED, "owner no longer a merchant"), merchant không bị gọi.
- Nâng lại thành MERCHANT thì các giao dịch mới lại được gửi như cũ. Module auth không phải biết gì về module webhook.

## 2. API

Mọi API ghi đều cần `X-Idempotency-Key`. Base path: `/api/v1/merchant/webhooks`, bắt buộc role MERCHANT.

| Method | Path | Kết quả |
|---|---|---|
| `POST` | `/` body `{"url": "https://shop.example/hooks/wallet"}` | 201 `{endpoint, secret}`. **`secret` chỉ hiện một lần** |
| `GET` | `/` | Danh sách endpoint, không bao giờ có secret |
| `POST` | `/{id}/rotate-secret?graceHours=24` | 200 `{endpoint, secret}`. Secret cũ vẫn dùng được thêm `graceHours` giờ (0–72, mặc định 24), xem mục 4b. `graceHours=0`: secret cũ hết hiệu lực ngay (dùng khi bị lộ) |
| `POST` | `/{id}/enable` | Bật lại endpoint đã tự tắt (mục 5): URL được kiểm tra lại (DNS, SSRF), `consecutive_failures` về 0 |
| `DELETE` | `/{id}` | Xóa endpoint và các lần gửi còn đang chờ |

- Gửi lại cùng `X-Idempotency-Key` (retry) sẽ nhận lại response cũ nhưng `secret: null`, kèm `secretNote`. Lý do: bản response lưu để replay nằm ở dạng rõ trong `idempotency_keys` 24 giờ, nên không được chứa secret. Mất secret thì xoay secret mới.
- Mỗi merchant có tối đa 5 endpoint.

**Quy tắc URL (chống SSRF):**
- Chỉ `https`. Profile `dev` cho phép `http`.
- Không chứa `user:pass@`, không có `#fragment`.
- Mọi IP mà host resolve ra phải là IP công khai. Bị từ chối: loopback, private (10/8, 172.16/12, 192.168/16), link-local (169.254/16, gồm metadata cloud), CGNAT 100.64/10, IPv6 ULA fc00::/7, multicast, dải dành riêng.
- Kiểm tra **lúc đăng ký và lặp lại trước mỗi lần gửi**, vì DNS có thể bị đổi sau khi đăng ký (DNS rebinding).
- Không follow redirect: response 3xx được tính là lỗi.

## 3. Request ví gửi tới merchant

```
POST /hooks/wallet HTTP/1.1
Content-Type: application/json
User-Agent: MockWallet-Webhooks/1.0
X-Event-Id: 6f1c…          # id sự kiện, dùng để loại trùng
X-Timestamp: 1762160000     # unix giây
X-Signature: 3b9a…          # hex(HMAC-SHA256(secret, X-Timestamp + "." + body))

{"eventId": "6f1c…", "eventType": "transaction.completed", "aggregateType": "TRANSACTION",
 "aggregateId": "<transactionId>", "occurredAt": "…",
 "data": {"transactionId": "…", "transactionType": "TRANSFER", "direction": "IN",
          "amount": "250.0000", "currency": "VND", "completedAt": "…"}}
```

- `direction`: `IN` là tiền vào ví merchant, `OUT` là tiền ra.
- `amount` là **chuỗi**; không parse sang float.
- Payload không chứa số dư, số điện thoại hay id người dùng khác.

## 4. Merchant xác minh chữ ký

Merchant phải làm đủ 4 bước:
1. Dùng **body thô** (đúng các byte nhận được), không parse JSON rồi serialize lại.
2. Từ chối nếu `X-Timestamp` lệch quá 5 phút so với đồng hồ của mình (chống replay).
3. Tính lại HMAC rồi so sánh bằng **hàm thời gian cố định**. Không dùng `==` hay `equals`: các hàm này dừng ở byte sai đầu tiên, và kẻ tấn công đo thời gian phản hồi để đoán dần chữ ký.
4. Lưu `X-Event-Id` đã xử lý và bỏ qua request trùng. Ví có thể gửi lại một sự kiện (at-least-once).

**Java** (giống hệt `src/test/java/com/mockwallet/webhook/MerchantSignatureVerifier.java`, được test chạy với request thật):

```java
public static boolean verify(String secret, String timestampHeader, String signatureHeader, byte[] rawBody, Instant now) {
    if (secret == null || timestampHeader == null || signatureHeader == null || rawBody == null) return false;
    long timestamp;
    try { timestamp = Long.parseLong(timestampHeader); } catch (NumberFormatException e) { return false; }
    if (Math.abs(now.getEpochSecond() - timestamp) > Duration.ofMinutes(5).getSeconds()) return false; // replay
    byte[] expected;
    try {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        mac.update((timestampHeader + ".").getBytes(StandardCharsets.UTF_8));
        expected = mac.doFinal(rawBody);
    } catch (GeneralSecurityException e) { return false; }
    byte[] given;
    try { given = HexFormat.of().parseHex(signatureHeader); } catch (IllegalArgumentException e) { return false; }
    return MessageDigest.isEqual(expected, given);   // constant-time
}
```

**Node.js:**

```js
const crypto = require('crypto');
// app.use(express.raw({ type: 'application/json' }))  -> req.body là Buffer (body thô)
function verify(secret, req) {
  const ts = req.get('X-Timestamp'), sig = req.get('X-Signature');
  if (!ts || !sig || Math.abs(Date.now() / 1000 - Number(ts)) > 300) return false;
  const expected = crypto.createHmac('sha256', secret).update(ts + '.').update(req.body).digest();
  const given = Buffer.from(sig, 'hex');
  return given.length === expected.length && crypto.timingSafeEqual(given, expected);
}
```

Secret là toàn bộ chuỗi `whsec_…`, dùng dạng byte UTF-8.

## 4b. Đổi secret không gián đoạn

Sau `rotate-secret` với `graceHours > 0`, trong thời gian chuyển tiếp mỗi request mang **2 chữ ký** trên cùng `X-Timestamp` và body:

```
X-Signature:          hex(HMAC(secret MỚI, ts + "." + body))
X-Signature-Previous: hex(HMAC(secret CŨ,  ts + "." + body))   # chỉ có trong thời gian chuyển tiếp
```

Merchant chấp nhận nếu **một trong hai** khớp với secret mình đang cấu hình. Nhờ vậy có thể triển khai secret mới lúc nào cũng được mà không từ chối webhook nào:

```java
// MerchantSignatureVerifier.verifyAny (test sources)
return verify(secret, ts, xSignature, rawBody, now)
    || (xSignaturePrevious != null && verify(secret, ts, xSignaturePrevious, rawBody, now));
```

- Hết thời gian chuyển tiếp (`previousSecretExpiresAt` trong danh sách endpoint) thì header thứ hai biến mất.
- Xoay lần nữa trong lúc đang chuyển tiếp: secret "cũ" mới là secret vừa bị thay. Tại mọi thời điểm chỉ có tối đa 2 secret hợp lệ.
- Secret cũ được lưu mã hóa giống secret chính (AES-GCM, AAD = id endpoint, cột `previous_secret_encrypted`, V5).

## 5. Gửi lại và tự tắt

- **Thành công** chỉ khi merchant trả **2xx** trong 5 giây (timeout kết nối 3 giây).
- **Lỗi** (5xx, 4xx, 3xx, timeout, bị chặn SSRF): gửi lại với backoff 5s, 10s, 20s … tối đa 30 phút (±20%). Sau 15 lần thì `FAILED`.
- Admin xem và gửi lại các dòng FAILED qua `GET /api/v1/admin/outbox?status=FAILED` và `POST /api/v1/admin/outbox/{id}/requeue`.
- **10 lần thất bại liên tiếp** thì endpoint tự đặt `is_active = false`. Các lần gửi đang chờ bị bỏ (FAILED, "Endpoint disabled or deleted"). Giao dịch mới không tạo lần gửi cho endpoint đó nữa.
- Mỗi lần thành công thì `consecutive_failures` về 0.
- Merchant sửa xong phía mình thì gọi `POST /{id}/enable`. Các lần gửi đã bị bỏ trong lúc tắt vẫn ở FAILED; admin gửi lại được bằng API outbox.

## 6. Bảo mật phía ví

- Secret sinh bằng `SecureRandom` (256 bit) và lưu bằng **AES-256-GCM**:
  - Khóa là `WEBHOOK_ENC_KEY`, đúng 256 bit, tạo bằng `openssl rand -base64 32`.
  - Nonce ngẫu nhiên mỗi lần mã hóa; AAD là id endpoint.
  - Định dạng lưu: `v1:` + Base64(nonce ‖ ciphertext ‖ tag).
- Secret không nằm trong log, response danh sách hay bảng idempotency.
- Việc gửi chạy ngoài transaction DB và nằm sau outbox: giao dịch rollback thì không có webhook nào.
- Kiểm tra DNS lúc gửi dựa vào DNS cache của JVM (`networkaddress.cache.ttl`, mặc định 30 giây), nên kết nối dùng đúng IP vừa được kiểm tra. Môi trường thật nên thêm một egress proxy chặn IP nội bộ ở tầng socket.
