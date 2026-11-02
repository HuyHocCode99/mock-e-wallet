# Báo cáo hiệu năng và tính đúng đắn dưới tải

> Trạng thái: **khung báo cáo**. Mục 1–3 và 6 là số liệu đã đo thật (nguồn ghi rõ ở từng mục).
> Mọi ô `…` ở mục 4–5 chờ kết quả JMeter thật. Không điền số ước lượng vào đó.
> Cách chạy: [loadtest-guide.md](loadtest-guide.md).

## 1. Môi trường (đo ngày 2026-11-02)

| Thành phần | Giá trị |
|---|---|
| CPU / RAM | 12 core / 13 GB (Pop!_OS) |
| JDK / Spring Boot | OpenJDK 25 (biên dịch `release 17`) / 3.3.5 |
| PostgreSQL | 16.15, `max_connections = 100` |
| Redis | 7.0.15 (bộ đếm rate limit; PIN fail-closed) |
| Hikari mặc định | `maximum-pool-size = 20`, `minimum-idle = 5`, `connection-timeout = 30000 ms` |
| `lock_timeout` | 5 s (mỗi connection) |
| Tomcat mặc định | `threads.max = 200`, `accept-count = 100` |
| JMeter | … (phiên bản, chạy cùng máy hay máy khác) |
| `SEED_USERS` / `PIN_BCRYPT_COST` | … / … |

## 2. Số câu SQL mỗi thao tác (Hibernate statistics, `SqlStatementCountTest`)

| Thao tác | Số câu SQL |
|---|---|
| Nạp tiền (CashService) | 9 |
| Chuyển tiền (TransferService, chưa tính PIN) | 11 |
| Chuyển tiền lần 2 (cùng hai người) | 11 |
| Replay cùng idempotency key | 2 |
| Một trang lịch sử, `limit = 20` | 1 |
| Một trang lịch sử, `limit = 100` | 1 |
| Xem số dư | 1 |

**Kết luận:** không có N+1. Số câu không tăng theo kích thước dữ liệu hay `limit`. Test sẽ fail nếu điều này thay đổi.

## 3. `EXPLAIN ANALYZE` truy vấn lịch sử (DB `mock_ewallet_test`)

**Trước khi tối ưu** (JOIN `wallets` theo `user_id`):
- Ví 201 dòng: planner dùng `Bitmap Index Scan on idx_ledger_wallet_dir`, **JOIN cả 201 dòng** (`loops=201`) rồi mới `top-N heapsort` lấy 21 dòng. Execution khoảng 1,1 ms.
- Ví 50.000 dòng (chèn tạm trong transaction rồi ROLLBACK): planner đổi sang `Index Scan Backward using idx_ledger_created_at`, tức index **toàn bảng**, rồi lọc theo ví. Lần đo này chạy nhanh chỉ vì ví đó chiếm phần lớn dòng mới nhất. Với một user bình thường giữa nhiều user khác, cách này sẽ phải quét qua dòng của mọi người.

**Sau khi tối ưu** (`le.wallet_id = (SELECT id FROM wallets WHERE user_id = ? AND currency = ?)`):
- Mọi trường hợp: `Index Scan using idx_ledger_wallet_time`, đọc **22 dòng** (`limit + 1`), rồi `Incremental Sort` cho phần trùng `created_at`. Chỉ JOIN 22 dòng.
- Ví 50.000 dòng: trang đầu 0,12 ms, trang giữa (có cursor) 0,15 ms. Ví 201 dòng: 0,73 ms (`loops=22`).
- Chi tiết giao dịch: `transactions_pkey` + `uq_wallets_id_ccy`, 0,16 ms.

**Kết luận:** chi phí một trang giờ tỉ lệ với `limit`, không còn tỉ lệ với độ dài lịch sử, và không phụ thuộc vào thống kê của planner. Không cần index mới.

## 4. Kết quả các kịch bản (JMeter)

Điền theo `index.html` (Statistics) cùng `verify.txt` / `reconciliation.json` của từng lần chạy.

| | A: nhiều → nhiều | B: nhiều → 1 (hot) | C: drain 1 nguồn | D: trùng key |
|---|---|---|---|---|
| Luồng / thời gian | 500 / 60 s | 300 / 60 s | 200 / 1 lượt | 50 / 1 lượt |
| Tổng request | … | … | … | … |
| Throughput (req/s) | … | … | … | … |
| Latency trung bình (ms) | … | … | … | … |
| p50 / p95 / p99 (ms) | … / … / … | … / … / … | … / … / … | … / … / … |
| HTTP status (số lượng) | … | … | … | … |
| % lỗi theo JMeter | … | … | … | … |
| **Đối soát `ok`** | … | … | … | … |
| **Ví USER âm** (kỳ vọng 0) | … | … | … | … |
| **Ví lệch ledger** (kỳ vọng 0) | … | … | … | … |
| **Tổng mọi ví** (kỳ vọng 0) | … | … | … | … |
| Kỳ vọng riêng | – | `hot_balance` = số giao dịch nhận | **đúng 100** thành công, nguồn = 0 | **đúng +1** giao dịch |
| Kết quả riêng | – | … | … | … |

Chạy lại với `PIN_BCRYPT_COST=4` để tách phần CPU (BCrypt) khỏi phần DB:

| | A (cost 4) | B (cost 4) |
|---|---|---|
| Throughput (req/s) | … | … |
| p95 / p99 (ms) | … / … | … / … |

## 5. Phân tích (điền sau khi có số liệu)

- **A:** giới hạn là CPU (BCrypt + JMeter cùng máy) hay DB? So sánh cost 10 và cost 4: …
- **B:** throughput có chững lại quanh `1 / thời gian giữ khóa` không? p99 có tiến tới `lock_timeout` (5 s) và có `409 RESOURCE_BUSY` hoặc `503 SERVICE_BUSY` không? …
- **C:** số `201` có đúng 100 và số `422` đúng 100 không? …
- **D:** trong 50 response có bao nhiêu `201` mới và bao nhiêu replay (header `X-Idempotency-Replayed`)? DB có đúng +1 giao dịch không? …
- Lỗi khác (timeout, `500`): …

## 6. Tinh chỉnh Hikari: đề xuất và thí nghiệm

Lý do của từng đề xuất (dựa trên mục 1–3):

| Tham số | Hiện tại | Đề xuất ban đầu | Lý do |
|---|---|---|---|
| `maximum-pool-size` | 20 | **24**, thử 12 / 24 / 48 | Công thức HikariCP: (12 core × 2) + 1 ≈ 25. Mỗi request chuyển tiền chỉ giữ connection cho 11 câu SQL, vì PIN đã được kiểm tra ngoài transaction. Pool lớn hơn **không** giúp kịch bản B: các connection thêm vào chỉ đứng chờ cùng một khóa hàng và bỏ đói các API khác. Không nên vượt khoảng 40, vì `max_connections = 100` dùng chung cho test và psql |
| `minimum-idle` | 5 | = `maximum-pool-size` | Khuyến nghị của HikariCP khi tải ổn định: pool cố định, tránh tạo connection mới đúng lúc tải tăng vọt |
| `connection-timeout` | 30000 ms | **3000 ms** | Chờ 30 giây để lấy connection đồng nghĩa request đó đã hỏng về trải nghiệm, trong khi luồng Tomcat bị giữ, gây hiệu ứng dây chuyền. Fail nhanh trả **503 `SERVICE_BUSY` kèm `Retry-After`** (handler đã có). Giá trị này phải lớn hơn thời gian chờ trong hàng đợi ở mức tải bình thường: kiểm bằng p95 của A |
| `leak-detection-threshold` | tắt | 10000 ms (chỉ khi load test) | Phát hiện connection bị giữ quá lâu, ví dụ ai đó đặt I/O trong `@Transactional` |
| `server.tomcat.threads.max` | 200 | giữ, ghi nhận | 500 luồng JMeter > 200 luồng Tomcat + 100 hàng chờ. Phần dư sẽ chờ hoặc bị từ chối ở tầng TCP; cần đọc đúng khi phân tích A |

Thí nghiệm (kịch bản A và B, cùng điều kiện; đổi bằng `DB_POOL_SIZE` và `DB_CONNECTION_TIMEOUT`):

| Pool | A: req/s | A: p95 / p99 | B: req/s | B: p95 / p99 | 503 / 409 | Đối soát |
|---|---|---|---|---|---|---|
| 12 | … | … | … | … | … | … |
| 24 | … | … | … | … | … | … |
| 48 | … | … | … | … | … | … |

**Kết luận chọn pool:** …

## 7. Hạn chế đã biết
- **Hot row:** mọi giao dịch vào cùng một ví (B) và mọi cash-in/out (SYSTEM_CASH) chạy tuần tự trên một khóa hàng. Đo ở Task 8: khoảng 7 ms mỗi giao dịch, tức trần khoảng 140 giao dịch/giây cho một ví.
- **BCrypt cho PIN chiếm CPU** ở mọi request chuyển tiền (cost 10 khoảng 55 ms). Đây là chi phí bảo mật có chủ đích.
- **JMeter chạy cùng máy với app và DB** làm méo số liệu CPU.
