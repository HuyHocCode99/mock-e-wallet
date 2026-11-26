# Báo cáo hiệu năng và tính đúng đắn dưới tải

> Mọi số liệu trong file này là số đo thật (nguồn ghi rõ ở từng mục). Mục 4–6: JMeter chạy ngày 2026-11-07.
> Cách chạy: [loadtest-guide.md](loadtest-guide.md).

## 1. Môi trường (đo ngày 2026-11-02, JMeter ngày 2026-11-07)

| Thành phần | Giá trị |
|---|---|
| CPU / RAM | 12 core / 13 GB (Pop!_OS) |
| JDK / Spring Boot | OpenJDK 25 (biên dịch `release 17`) / 3.3.5 |
| PostgreSQL | 16.15, `max_connections = 100` |
| Redis | 7.0.15 (bộ đếm rate limit; PIN fail-closed) |
| Hikari mặc định | `maximum-pool-size = 20`, `minimum-idle = 5`, `connection-timeout = 30000 ms` |
| `lock_timeout` | 5 s (mỗi connection) |
| Tomcat mặc định | `threads.max = 200`, `accept-count = 100` |
| JMeter | 5.6.3, non-GUI, **cùng máy** với app, PostgreSQL và Redis. Heap JMeter 768 MB, app `-Xmx1g` |
| `SEED_USERS` / `PIN_BCRYPT_COST` | 1000 / 10 (giống production) ở bảng chính; 1000 / 4 ở bảng phụ và mục 6 |
| Giới hạn thử PIN | Nới trong profile `loadtest`. Lý do ở mục 4: với giá trị production, C/D chỉ đo được cơ chế chặn |

## 2. Số câu SQL mỗi thao tác (Hibernate statistics, `SqlStatementCountTest`)

| Thao tác | Số câu SQL |
|---|---|
| Nạp tiền (CashService) | 15 |
| Chuyển tiền (TransferService, chưa tính PIN) | 17 |
| Chuyển tiền lần 2 (cùng hai người) | 17 |
| Replay cùng idempotency key | 2 |
| Một trang lịch sử, `limit = 20` | 1 |
| Một trang lịch sử, `limit = 100` | 1 |
| Xem số dư | 1 |

**Kết luận:** không có N+1. Số câu không tăng theo kích thước dữ liệu hay `limit`. Test sẽ fail nếu điều này thay đổi.

Số liệu đo lại ngày 26/11/2026. Lần đo đầu (nạp tiền 9, chuyển tiền 11) có trước khi thêm phí, hạn mức và webhook (Task 17, 18). Các câu thêm vào gồm: đọc `fee_rules`, đọc `limit_rules` và hai câu tính lượng đã dùng, ghi `outbox_events`, tìm endpoint webhook, kiểm lại trạng thái người khởi tạo. Thành phần từng câu: [project-review-2026-11-26.md](project-review-2026-11-26.md), mục 4.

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

**Nguồn số liệu:**
- `loadtest/reports/<kịch bản>-20261107-*/statistics.json`: chỉ sampler chính, không tính request đối soát ở tearDown.
- `verify.txt` và `reconciliation.json` của từng lần chạy.
- Các bất biến được kiểm trên **toàn bộ DB** sau mỗi lần chạy.

Pool mặc định (20), BCrypt cost 10:

| | A: nhiều → nhiều | B: nhiều → 1 (hot) | C: drain 1 nguồn | D: trùng key |
|---|---|---|---|---|
| Luồng / thời gian | 500 / 60 s | 300 / 60 s | 200 / 1 lượt | 50 / 1 lượt |
| Tổng request | 8.260 | 7.885 | 200 | 50 |
| Throughput (req/s) | 130,9 | 127,5 | 58,7 (một đợt) | 91,7 (một đợt) |
| Latency trung bình (ms) | 3.447 | 2.137 | 2.775 | 386 |
| p50 / p95 / p99 (ms) | 3.608 / 4.938 / 5.452 | 2.115 / 3.468 / 4.116 | 2.931 / 3.350 / 3.381 | 390 / 543 / 545 |
| HTTP status (số lượng) | 201 × 8.247, 503 × 13 | 201 × 7.885 | 201 × 100, 422 × 100 | 201 × 50 |
| % lỗi theo JMeter | 0,16 % | 0 % | 50 % (là 422 hợp lệ, xem ghi chú) | 0 % |
| **Đối soát `ok`** | true | true | true | true |
| **Ví USER âm** (kỳ vọng 0) | 0 | 0 | 0 | 0 |
| **Ví lệch ledger** (kỳ vọng 0) | 0 | 0 | 0 | 0 |
| **Tổng mọi ví** (kỳ vọng 0) | 0,0000 | 0,0000 | 0,0000 | 0,0000 |
| Kỳ vọng riêng | – | `hot_balance` = số giao dịch nhận | **đúng 100** thành công, nguồn = 0 | **đúng +1** giao dịch |
| Kết quả riêng | – | 7.885 = 7.885 | 100 thành công, nguồn 0,0000 | +1 giao dịch |

- **% lỗi của C:** JMeter tính mọi 4xx là lỗi, vì assertion "201 hoặc 422" không bật *Ignore Status*. 100 response `422 INSUFFICIENT_FUNDS` chính là kết quả mong đợi.
- **C với giới hạn PIN của production:** lần chạy đầu, trước khi nới giới hạn (`C-20261107-121636`):
  - Kết quả: **5 × `201`** và **195 × `429`**, p50 1.358 ms, đối soát OK.
  - Lý do: PIN được đếm trước khi chạy BCrypt (Task 20, F2), nên 200 request song song từ một ví chỉ được kiểm PIN đúng 5 lần.
  - Cơ chế chặn đúng dưới tải, nhưng nó che mất phần khóa ví mà C muốn đo. Vì vậy profile `loadtest` nới giới hạn này (`LOADTEST_PIN_MAX_FAILURES`).

Chạy lại với `PIN_BCRYPT_COST=4` (seed lại, pool 20) để tách phần CPU (BCrypt) khỏi phần DB:

| | A (cost 4) | B (cost 4) |
|---|---|---|
| Tổng request / status | 46.174 × 201 | 17.418 × 201 |
| Throughput (req/s) | 763,3 | 285,2 |
| Latency trung bình (ms) | 599 | 959 |
| p95 / p99 (ms) | 738 / 898 | 1.132 / 1.329 |
| Đối soát / ví âm / lệch / tổng | true / 0 / 0 / 0,0000 | true / 0 / 0 / 0,0000 (`hot_balance` = 17.418 = số giao dịch) |

## 5. Phân tích

**A: giới hạn là CPU.**
- **Hai mức cost:** cost 10 đạt 131 req/s; cost 4 đạt 763 req/s (gấp 5,8 lần) trên cùng phần cứng và cùng DB.
- **Trần lý thuyết ở cost 10:** BCrypt cost 10 tốn khoảng 55 ms CPU mỗi request, nên 12 core có trần khoảng 12 / 0,055 ≈ 218 req/s khi không làm gì khác. Thực tế còn phải chia CPU cho 500 luồng JMeter, PostgreSQL và Redis. Load average đo ở giây thứ 45 là **92**.
- **Latency khớp định luật Little:** 500 luồng / 131 req/s ≈ 3,8 s, gần bằng latency trung bình 3,4 s. Thời gian chủ yếu là xếp hàng chờ CPU, không phải chờ DB.
- **13 lỗi `503 SECURITY_CHECK_UNAVAILABLE`:**
  - Cả 13 lỗi (và 15 dòng "counter not reset") xảy ra trong cùng **khoảng 20 ms** (12:19:20,99–21,01).
  - Giải thích: client Redis (Lettuce, một kết nối dùng chung) bị đói CPU lâu hơn `timeout: 500ms`, nên mọi lệnh đang chờ cùng hết hạn một lúc. Bộ đếm PIN fail-closed đúng thiết kế: không chuyển tiền khi không kiểm được số lần thử.
  - Không có `500` nào và không request nào bị treo.
  - Trên hạ tầng thật (JMeter ở máy khác, Redis không tranh CPU) hiện tượng này khó xảy ra. Không nên nới timeout chỉ để đẹp số liệu.

**B: hot row chỉ lộ ra khi bỏ được phần CPU.**
- **Cost 10:** B đạt 127,5 req/s, gần bằng A, nên vẫn là giới hạn CPU.
- **Cost 4:** A lên 763 req/s nhưng B dừng ở **285 req/s**. Đây là trần của một khóa hàng: 1 / 285 ≈ **3,5 ms** giữ khóa cho mỗi giao dịch (khóa 2 ví, kiểm hạn mức, ghi giao dịch và ledger, commit). Con số này nhỏ hơn mức khoảng 7 ms đo tuần tự ở Task 8, vì khi đó còn tính cả thời gian ngoài khóa.
- **Không chạm `lock_timeout`:** p99 của B là 4,1 s (cost 10) và 1,3 s (cost 4), đều dưới 5 s. Không có `409 RESOURCE_BUSY` hay `503 SERVICE_BUSY`.
- **Không mất tiền:** `hot_balance` đúng bằng số giao dịch nhận (7.885 và 17.418).

**C: đúng 100 × `201` và 100 × `422`.** Nguồn về 0,0000 và không bao giờ âm. 200 request xếp hàng trên một khóa hàng (cộng BCrypt), nên mọi request mất khoảng 2,8 s.

**D: 50 response đều là `201`, DB chỉ có đúng +1 giao dịch.**
- Vậy 1 request chạy thật và 49 request là replay.
- Cơ chế: các request trùng key chờ ở INSERT key idempotency, vì key nằm trong cùng transaction với tiền. Sau khi request đầu commit, chúng đọc response đã lưu.
- `results.jtl` không lưu header, nên số replay suy ra từ số giao dịch trong DB, không đếm trực tiếp header `X-Idempotency-Replayed`.

**Lỗi khác:** không có `500`, không timeout phía JMeter, không có giao dịch `PENDING` sót lại.

## 6. Tinh chỉnh Hikari: đề xuất và thí nghiệm

Lý do của từng đề xuất (dựa trên mục 1–3):

| Tham số | Hiện tại | Đề xuất ban đầu | Lý do |
|---|---|---|---|
| `maximum-pool-size` | 20 | **24**, thử 12 / 24 / 48 | Công thức HikariCP: (12 core × 2) + 1 ≈ 25. Mỗi request chuyển tiền chỉ giữ connection cho 17 câu SQL, vì PIN đã được kiểm tra ngoài transaction. Pool lớn hơn **không** giúp kịch bản B: các connection thêm vào chỉ đứng chờ cùng một khóa hàng và bỏ đói các API khác. Không nên vượt khoảng 40, vì `max_connections = 100` dùng chung cho test và psql |
| `minimum-idle` | 5 | = `maximum-pool-size` | Khuyến nghị của HikariCP khi tải ổn định: pool cố định, tránh tạo connection mới đúng lúc tải tăng vọt |
| `connection-timeout` | 30000 ms | **3000 ms** | Chờ 30 giây để lấy connection đồng nghĩa request đó đã hỏng về trải nghiệm, trong khi luồng Tomcat bị giữ, gây hiệu ứng dây chuyền. Fail nhanh trả **503 `SERVICE_BUSY` kèm `Retry-After`** (handler đã có). Giá trị này phải lớn hơn thời gian chờ trong hàng đợi ở mức tải bình thường: kiểm bằng p95 của A |
| `leak-detection-threshold` | tắt | 10000 ms (chỉ khi load test) | Phát hiện connection bị giữ quá lâu, ví dụ ai đó đặt I/O trong `@Transactional` |
| `server.tomcat.threads.max` | 200 | giữ, ghi nhận | 500 luồng JMeter > 200 luồng Tomcat + 100 hàng chờ. Phần dư sẽ chờ hoặc bị từ chối ở tầng TCP; cần đọc đúng khi phân tích A |

Thí nghiệm: kịch bản A rồi B trên cùng một instance; mỗi cỡ pool khởi động lại app và seed 1000 user mới.

**Điều kiện chung:**
- `PIN_BCRYPT_COST=4`, để phần DB không bị BCrypt che khuất.
- `DB_CONNECTION_TIMEOUT=3000`, `minimum-idle = 5`.
- Đổi cỡ pool bằng biến môi trường `DB_POOL_SIZE`, không sửa code.

| Pool | A: req/s | A: p95 / p99 (ms) | B: req/s | B: p95 / p99 (ms) | 503 / 409 | Đối soát |
|---|---|---|---|---|---|---|
| 12 | 666,1 | 916 / 1.080 | 195,2 | 1.690 / 2.006 | 0 / 0 | OK (A, B) |
| 20 | 751,1 | 868 / 1.042 | 204,3 | 1.608 / 1.874 | 0 / 0 | OK (A, B) |
| 24 | 682,0 | 1.019 / 1.243 | 200,8 | 1.685 / 1.887 | 0 / 0 | OK (A, B) |
| 48 | 769,4 | 798 / 945 | 191,0 | 1.737 / 1.968 | 0 / 0 | OK (A, B) |

- **Độ nhiễu:** cùng cấu hình pool 20 (cost 4), A đo được 763 req/s ở mục 4 và 751 req/s ở đây. Chênh lệch dưới khoảng 10 % nên coi là nhiễu, vì JMeter tranh CPU với app trên cùng máy.
- **B ở mục 4 là ngoại lệ:** lần chạy B cost 4 ở mục 4 đạt 285 req/s. Đó là lần đầu, trên DB còn nhỏ. Năm lần chạy B sau, kể cả lần chạy lại với pool 20, đều nằm trong khoảng 191–204 req/s. Nguyên nhân chưa được đo riêng.
- **Outbox relay chạy suốt các lần đo:** 5–17 nghìn sự kiện/phút đẩy sang RabbitMQ, tức đây là tải nền thật của hệ thống.

**Kết luận chọn pool:**
- **B không phụ thuộc cỡ pool** (191–204 req/s từ 12 tới 48 connection), đúng dự đoán: giới hạn là một khóa hàng, connection thêm vào chỉ đứng chờ.
- **A:** pool 12 thấp nhất (666 req/s). Từ 20 tới 48 thì nằm trong vùng nhiễu.
- **Giữ `maximum-pool-size = 20`:** pool 48 không đem lại lợi ích đo được, mà chiếm gần một nửa `max_connections = 100`.
- **`connection-timeout = 3000` an toàn ở mức tải này:** không có `503 SERVICE_BUSY` nào trong 8 lần chạy (500 luồng). Nên dùng giá trị này cho môi trường thật để fail nhanh thay vì giữ luồng Tomcat 30 giây.
  - Chưa đổi mặc định trong `application.yml`, vì chưa đo ở cost 10 với timeout 3000.
  - Áp dụng bằng `DB_CONNECTION_TIMEOUT=3000`.
- **Chưa đo `minimum-idle = maximum-pool-size`:** pool đã đầy ngay từ giây đầu dưới tải này, nên khác biệt chỉ thấy được khi tải tăng đột ngột từ trạng thái nhàn rỗi.

## 7. Hạn chế đã biết
- **Hot row:** mọi giao dịch vào cùng một ví (B) và mọi cash-in/out (SYSTEM_CASH) chạy tuần tự trên một khóa hàng. Đo ở Task 8: khoảng 7 ms mỗi giao dịch, tức trần khoảng 140 giao dịch/giây cho một ví.
- **BCrypt cho PIN chiếm CPU** ở mọi request chuyển tiền (cost 10 khoảng 55 ms). Đây là chi phí bảo mật có chủ đích.
- **JMeter chạy cùng máy với app và DB** làm méo số liệu CPU. Ở cost 10, load average lên tới 92 trên 12 core. Nhiễu giữa các lần chạy khoảng ±10 %.
- **Redis bị đói CPU thì PIN fail-closed:** 13 / 8.260 request (0,16 %) ở A cost 10 nhận `503`. Thiết kế chấp nhận điều này: an toàn quan trọng hơn khả dụng.
