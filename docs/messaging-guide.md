# Outbox + RabbitMQ: thông báo bất đồng bộ (Task 16)

## Luồng

```
TransferService / CashService / ReversalService     (MỘT transaction)
  ├─ trừ/cộng tiền, transactions, ledger_entries, idempotency_keys
  └─ INSERT outbox_events (PENDING)          ← cùng commit, cùng rollback
                    │  (sau commit)
OutboxRelay (@Scheduled 1s)
  1. claim:   UPDATE … SET PROCESSING WHERE id IN (SELECT … FOR UPDATE SKIP LOCKED LIMIT 50)   [tx ngắn]
  2. publish: RabbitTemplate + publisher confirms + mandatory                                  [KHÔNG tx]
  3. ghi kết quả: PUBLISHED | attempts+1, next_attempt_at = now + backoff | FAILED              [tx ngắn]
                    │
exchange topic  wallet.events  (durable)
  └─ "transaction.#" → queue  notification.transactions  (quorum, durable, x-delivery-limit 5)
                          └─ lỗi → wallet.events.dlx → notification.transactions.dlq
                    │
TransactionNotificationListener (ack thủ công)
  parse lỗi → reject → DLQ
  marker sự kiện ("notification", eventId) đã có → trùng: ack, bỏ qua
  với từng người nhận: marker ("notification:<userId>", eventId) đã có → bỏ qua
                       chưa có → gửi (log "[MOCK NOTIFICATION] …") rồi mới INSERT marker
  INSERT marker sự kiện → ack
```

- **Routing key:** `transaction.<type>.completed`, gồm `transfer`, `cash_in`, `cash_out`, `reversal`.
- **`event_type`:** `transaction.completed`.
- **Payload (envelope):** `eventId`, `eventType`, `aggregateType`, `aggregateId`, `occurredAt`, `data`.
  - `data` gồm `transactionId`, `transactionType`, `amount` (chuỗi), `currency`, `completedAt`, `reversalOfId` (chỉ có ở REVERSAL), và `recipients: [{userId, direction IN/OUT}]`.
  - **Không** có số dư, số điện thoại, nội dung chuyển khoản, id admin.

## Đảm bảo và đánh đổi

| Tình huống | Kết quả |
|---|---|
| Transaction rollback | Không có dòng outbox, nên không bao giờ có sự kiện |
| App chết sau commit, trước khi publish | Dòng vẫn PENDING, lần poll sau sẽ publish (không mất) |
| Broker confirm xong, app chết trước bước 3 | Dòng kẹt PROCESSING. Sau 2 phút job phục hồi trả về PENDING, rồi publish **lại** (trùng, consumer tự loại) |
| Message không vào được queue nào (unroutable) | Bị trả về (`mandatory`), tính là lỗi, thử lại theo backoff |
| Broker sập | Mỗi lô ghi 1 dòng WARN, thử lại theo backoff 2s, 4s, 8s … tối đa 10 phút (±20% jitter). Sau 15 lần thì FAILED |
| Consumer nhận trùng | `processed_events` đã có marker sự kiện: chỉ ack, không gửi lại |
| Gửi được cho A, lỗi ở B | `basicNack(requeue)`. A đã có marker riêng nên lần giao lại chỉ gửi B. Quá 5 lần giao lại thì queue chuyển sang DLQ |
| Consumer chết sau khi gửi, trước khi ghi marker người nhận | Lần giao lại gửi **lại** cho đúng người đó (at-least-once theo từng người nhận, không bao giờ mất). Provider thật cần nhận `eventId:userId` làm idempotency key để chặn nốt lần trùng này |
| Message hỏng | `basicReject(requeue=false)`, đi thẳng vào DLQ |

**Fencing:** bước 3 chỉ update khi `status = 'PROCESSING' AND attempts = <giá trị lúc claim>`. Job phục hồi luôn tăng `attempts`, nên kết quả đến muộn của một instance chậm không ghi đè được trạng thái mới.

## Chạy RabbitMQ

`.env` cần `RABBITMQ_USER` và `RABBITMQ_PASSWORD` (xem `.env.example`). PostgreSQL và Redis đang chạy trực tiếp trên máy, nên chỉ bật service `rabbitmq`, tránh trùng cổng 5432 và 6379:

```bash
docker compose up -d rabbitmq
```

Giao diện quản lý: http://localhost:15672, đăng nhập bằng `RABBITMQ_USER` / `RABBITMQ_PASSWORD`. Ở tab Queues sẽ thấy `notification.transactions` và DLQ.

Không có RabbitMQ thì app vẫn chạy. Sự kiện nằm lại trong outbox và được gửi khi broker lên, miễn là chưa quá 15 lần thử.

## Cài Docker (để chạy `OutboxRabbitMqTest` và `docker compose`)

Pop!_OS 24.04 dùng repo Ubuntu `noble`:

```bash
sudo apt-get update && sudo apt-get install -y ca-certificates curl
```
```bash
sudo install -m 0755 -d /etc/apt/keyrings && sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc && sudo chmod a+r /etc/apt/keyrings/docker.asc
```
```bash
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo "${UBUNTU_CODENAME:-$VERSION_CODENAME}") stable" | sudo tee /etc/apt/sources.list.d/docker.list
```
```bash
sudo apt-get update && sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
```
```bash
sudo usermod -aG docker $USER
```

Sau lệnh cuối, đăng xuất rồi đăng nhập lại, rồi kiểm tra bằng `docker run --rm hello-world`. Testcontainers dùng bản 1.21.4, chạy được với Docker Engine 29+.

Chạy test end-to-end:
```bash
set -a && . ./.env && set +a && mvn test -Dtest=OutboxRabbitMqTest
```
Không có Docker thì 5 test này được báo là *skipped*, không phải *passed*.

## Vận hành

**API admin** (role ADMIN, các API ghi cần `X-Idempotency-Key`). Gửi lại là an toàn vì consumer và merchant đều loại trùng theo event id:

| Method | Path | Kết quả |
|---|---|---|
| `GET` | `/api/v1/admin/outbox?status=FAILED&page=0&size=20` | Danh sách theo trạng thái (không kèm payload) |
| `GET` | `/api/v1/admin/outbox/summary` | Số dòng theo trạng thái và đích (RABBITMQ/WEBHOOK) |
| `POST` | `/api/v1/admin/outbox/{id}/requeue` | Đưa 1 dòng FAILED về PENDING (attempts = 0). `last_error` ghi lại admin nào và lỗi cũ |
| `POST` | `/api/v1/admin/outbox/requeue-failed` | Đưa tối đa 1000 dòng FAILED về PENDING |

Chỉ dòng FAILED mới gửi lại được (409 nếu không phải). Dòng PROCESSING thuộc về relay đang xử lý.

**DLQ:** xem message ở http://localhost:15672, tab Queues, chọn `notification.transactions.dlq`, dùng Get messages.

**Dọn dẹp tự động:**
- Dòng PUBLISHED cũ hơn 7 ngày bị xóa mỗi giờ, theo lô 1000, dùng `idx_outbox_created`.
- Marker trong `processed_events` cũ hơn 30 ngày cũng bị xóa.
- Dòng PENDING, PROCESSING và FAILED không bao giờ bị xóa tự động.

**Cấu hình:** xem `app.outbox.*` trong `application.yml`. App sẽ từ chối khởi động nếu `processing-timeout` nhỏ hơn 3 lần `confirm-timeout`, vì khi đó một lô publish chậm nhưng vẫn khỏe sẽ bị coi là kẹt và bị publish trùng.
