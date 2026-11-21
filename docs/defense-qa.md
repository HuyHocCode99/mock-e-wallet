# Câu hỏi bảo vệ đồ án và gợi ý trả lời

**Cách dùng:**
- Mỗi câu gồm **gợi ý trả lời ngắn** (nói trong khoảng 1 phút) và **bằng chứng** (file, test, số đo) để mở ra khi hội đồng hỏi sâu.
- Đừng học thuộc. Hãy tự nói lại bằng lời của mình, rồi tự kiểm bằng 5 câu hỏi ở cuối.

## A. Transaction, isolation và khóa

### 1. ACID được đảm bảo như thế nào trong một lần chuyển tiền?

- **Atomicity:** số dư hai ví, dòng giao dịch, 2–3 bút toán, sự kiện outbox và key idempotency được ghi trong **một** transaction PostgreSQL. Lỗi ở bất kỳ bước nào thì rollback toàn bộ.
- **Consistency:** có ràng buộc trong DB:
  - `CHECK (balance >= 0)` cho ví USER.
  - Trigger kiểm DEBIT = CREDIT lúc COMMIT.
  - Các UNIQUE: key idempotency, hoàn tiền một lần, mỗi lần chạy lịch một lần.
- **Isolation:** khóa hàng `SELECT … FOR UPDATE` trên các ví, theo thứ tự UUID.
- **Durability:** WAL của PostgreSQL. Response chỉ trả về sau khi COMMIT.

*Bằng chứng:* [architecture.md](architecture.md) mục 3 (sơ đồ tuần tự), `LedgerTriggerTest`.

### 2. Dự án dùng isolation level nào? Vì sao không dùng SERIALIZABLE?

- **Phía ghi dùng READ COMMITTED** (mặc định của PostgreSQL) **cộng khóa hàng tường minh.** Khi mọi chỗ ghi số dư đều khóa ví trước, READ COMMITTED đã đủ đúng: sau khi lấy khóa, câu đọc kế tiếp thấy bản mới nhất.
- **SERIALIZABLE cũng đúng, nhưng:**
  - Báo xung đột bằng lỗi `40001`, nên mọi chỗ phải retry.
  - Trên ví nóng, tỉ lệ thất bại sẽ cao.
- **Phía đọc cần ảnh chụp nhất quán thì dùng REPEATABLE READ:** đối soát và thống kê, để 6 kiểm tra cùng nhìn một snapshot.

### 3. Vì sao không chỉ viết `UPDATE wallets SET balance = balance - ? WHERE balance >= ?`?

- **Câu đó chỉ bảo vệ được số dư.** Nó không áp được hạn mức theo ngày (cần đếm các giao dịch đã commit của người gửi), không biết phí, và không ghi được `balance_after` cho từng bút toán một cách nhất quán.
- **Khóa hàng trước thì mọi kiểm tra chạy trên dữ liệu không đổi** cho tới lúc COMMIT.

### 4. Deadlock xảy ra thế nào và dự án tránh ra sao?

- **Cách deadlock xảy ra:** T1 (A→B) khóa A rồi chờ B; T2 (B→A) khóa B rồi chờ A.
- **Cách tránh:** `WalletService.lockInOrder` luôn khóa theo **thứ tự UUID tăng dần** (so theo `toString()` để khớp thứ tự `uuid` của PostgreSQL). Không có thứ tự vòng thì không có chờ vòng.
- **Ví thứ ba cũng nằm trong cùng thứ tự:** `SYSTEM_FEE` được đưa vào cùng lần khóa, nên phí phải tính **trước** khi khóa.
- **Nếu vẫn xảy ra** (ví dụ SQL tay): PostgreSQL hủy một bên; app trả `409 RESOURCE_BUSY` và client retry **cùng key**.

*Bằng chứng:* `TransferConcurrencyTest.opposingTransfersDoNotDeadlockAndConserveMoney`: 100 lệnh A→B cùng 100 lệnh B→A, không có lỗi nào.

### 5. `Wallet` có cột `version`. Vì sao không dùng `@Version` (optimistic locking) làm cơ chế chính?

- **Ví nóng có tỉ lệ xung đột cao.** Với optimistic, request thua phải làm lại cả chuỗi (đọc, tính phí, kiểm hạn mức) và có thể thua tiếp (retry storm).
- **Pessimistic xếp hàng các request,** nên chúng thành công theo thứ tự. Đo được: 300 luồng vào một ví, **0 lỗi**.
- **`@Version` vẫn được giữ làm lưới an toàn thứ hai:** nếu có code lỡ nạp `Wallet` không khóa rồi ghi, xung đột version bị phát hiện và trả `409 RESOURCE_BUSY` (Task 20, F5).

### 6. `lock_timeout = 5s` để làm gì?

- **Chặn chờ vô hạn.** Request chờ khóa quá 5 giây thì bị hủy và trả `409 RESOURCE_BUSY`, thay vì giữ luồng Tomcat và connection mãi.
- **Thực tế khóa giữ rất ngắn:** p99 ở ví nóng là 1,3–4,1 s và chưa lần nào chạm 5 s (performance.md mục 5).
- **Cấu hình theo connection** trong `application.yml`.

## B. Idempotency

### 7. Idempotency hoạt động thế nào?

1. Client gửi `X-Idempotency-Key` (UUID) cho mỗi thao tác ghi.
2. Bước đầu tiên trong transaction là `INSERT INTO idempotency_keys … ON CONFLICT (user_id, idempotency_key) DO NOTHING`.
   - Chèn được: đây là lần đầu, xử lý tiếp. Cuối transaction lưu status và body của response.
   - Không chèn được: đọc dòng đã có. Cùng `request_hash` thì trả lại **đúng** response cũ kèm `X-Idempotency-Replayed: true`. Khác hash thì `409 IDEMPOTENCY_KEY_REUSED`.

### 8. Vì sao key phải nằm trong **cùng** transaction với tiền?

- **Cùng commit hoặc cùng rollback,** nên không có trạng thái "đã trừ tiền mà chưa lưu key" (retry sẽ trừ lần hai) hay "đã lưu key mà chưa trừ tiền" (retry nhận response rỗng).
- **Lưu key ở Redis, hoặc trong transaction `REQUIRES_NEW` riêng,** đều để lại khe hở khi tiến trình chết giữa hai bước.

### 9. Hai request cùng key đến cùng lúc thì sao?

- **Request sau chờ ngay ở câu INSERT,** vì ràng buộc UNIQUE gặp một dòng chưa commit.
- **Request đầu commit:** câu INSERT của request sau "không chèn được", nó đọc response đã lưu và replay.
- **Request đầu rollback:** request sau chèn được và tự xử lý.

*Bằng chứng:*
- Demo bước 5: 20 request song song cùng key → 1 chạy thật, 19 replay, số dư chỉ +5.000.
- JMeter D: 50 luồng → đúng +1 giao dịch.

### 10. Có endpoint ghi nào không cần idempotency key không?

Có, và đều có chủ đích:
- `/auth/register`: chưa có user.
- `/auth/pin`: request hash chứa PIN, có thể bị dò ngược.
- `/otp/request`.
- `/auth/login`, `/refresh`, `/logout`.

`OpenApiContractTest` kiểm rằng **mọi** endpoint ghi khác đều khai báo header này là bắt buộc.

## C. Sổ cái, tiền và đối soát

### 11. Vì sao dùng `BigDecimal` mà không dùng `double`?

- **`double` là số nhị phân:** `0.1 + 0.2 = 0.30000000000000004`, cộng dồn hàng triệu lần thì lệch tiền.
- **`BigDecimal` / `NUMERIC(19,4)` là số thập phân chính xác,** có quy tắc làm tròn tường minh (phí làm tròn `HALF_UP` ở scale 4).
- **Trong JSON, tiền là chuỗi,** vì JavaScript làm tròn số lớn hơn 2^53. Admin web tính bằng `BigInt`; mobile dùng lớp `Money` tự viết.
- **Database cũng chặn:** cột `NUMERIC(19,4)` và `CHECK amount > 0`.

### 12. Double-entry là gì? Kiểm tra bằng cách nào?

- **Mỗi giao dịch có các bút toán DEBIT và CREDIT có tổng bằng nhau.** Số dư ví là bản cache: `balance = SUM(CREDIT) − SUM(DEBIT)`.
- **Tiền "từ ngoài vào"** ghi DEBIT vào ví `SYSTEM_CASH`, nên ví này được phép âm. Nhờ vậy tổng mọi ví luôn = 0.
- **Đối soát có 6 kiểm tra:**
  - (a) Số dư từng ví khớp ledger.
  - (b) Toàn sổ cân bằng.
  - (c) Từng giao dịch cân bằng.
  - (d) Không ví USER nào âm.
  - (e) `balance_after` của bút toán cuối khớp số dư.
  - (f) Tổng DEBIT = amount + fee.

### 13. Chuyển nhầm thì sửa thế nào, khi ledger không cho UPDATE?

- **Hoàn tiền (reversal):** tạo giao dịch `REVERSAL` mới, nhân bản từng bút toán gốc theo chiều ngược (gồm cả dòng phí). Giao dịch gốc chuyển `COMPLETED → REVERSED`. Lịch sử không bao giờ bị viết lại.
- **Chỉ ADMIN được hoàn.** Khóa dòng giao dịch gốc trước, rồi mới khóa ví.
- **Không hoàn hai lần:** kiểm trạng thái, cộng index UNIQUE `uq_tx_reversal_of`.
- **Không để âm tiền:** ví USER không đủ tiền thì `422 REVERSAL_INSUFFICIENT_FUNDS`.
- **Có dấu vết:** mọi hành động được ghi `admin_audit_log`.

### 14. Trigger trong DB có cần thiết không, khi code đã kiểm rồi?

- **Đó là phòng thủ nhiều lớp.** Code có thể có bug; migration hay câu SQL tay thì bỏ qua code. Trigger chặn UPDATE/DELETE/TRUNCATE trên ledger, và kiểm DEBIT = CREDIT lúc COMMIT (CONSTRAINT TRIGGER `DEFERRABLE INITIALLY DEFERRED`).
- **Chi phí nhỏ:** một câu SUM trên 2–3 dòng, có index.

*Bằng chứng:* `LedgerTriggerTest`.

### 15. Phí được ghi thế nào?

- **Một giao dịch, 3 bút toán:** DEBIT người gửi `amount + fee`, CREDIT người nhận `amount`, CREDIT `SYSTEM_FEE` `fee`.
- **Phí tính trước khi khóa,** để `SYSTEM_FEE` nằm trong cùng thứ tự khóa.
- **Client gửi `expectedFee`;** phí đã đổi thì `409 FEE_CHANGED`, không âm thầm thu phí mới.

## D. Tích hợp và bất đồng bộ

### 16. Outbox giải quyết vấn đề gì?

- **Vấn đề "dual write":**
  - Gửi RabbitMQ **trong** transaction: broker nhận tin rồi DB rollback, nên gửi đi một thông báo sai; broker chậm thì giữ khóa ví lâu.
  - Gửi **sau** commit: tiến trình chết đúng lúc đó thì mất sự kiện.
- **Cách giải:** ghi sự kiện vào bảng `outbox_events` **trong** transaction tiền. `OutboxRelay` đọc bảng (`SKIP LOCKED`) và gửi **ngoài** transaction, có publisher confirms, retry với backoff mũ, 15 lần thì `FAILED`.

### 17. Outbox là at-least-once. Consumer xử lý trùng thế nào?

- **Consumer `TransactionNotificationListener`** chống trùng bằng `processed_events` (khóa chính `consumer + event_id`) ở hai mức: cả sự kiện (`notification`) và từng người nhận (`notification:<userId>`). Với mỗi người nhận: gửi xong **rồi** mới ghi marker.
- **Gửi lỗi giữa chừng** thì nack để nhận lại; người đã nhận có marker nên không bị gửi lại.
- **Đánh đổi:** chết sau khi gửi, trước khi ghi marker thì người đó nhận trùng một lần, nhưng thông báo không bao giờ mất. Không có exactly-once cho I/O ngoài; provider thật chặn trùng bằng idempotency key `eventId:userId`.
- **Message hỏng** thì vào dead-letter queue.
- **Merchant** nhận `X-Event-Id` để tự chống trùng.

### 18. Webhook có an toàn không?

- **Chữ ký HMAC-SHA256** trên `timestamp.body`. Merchant kiểm chữ ký bằng hàm so sánh thời gian cố định, và từ chối timestamp lệch quá 5 phút (chống replay).
- **Secret** sinh ngẫu nhiên, lưu mã hóa AES-256-GCM, chỉ hiện một lần; xoay secret có thời gian ân hạn.
- **Chống SSRF:** chỉ cho https và IP công khai, kiểm **cả lúc đăng ký lẫn trước mỗi lần gửi** (chống DNS rebinding), không theo redirect.

### 19. Lệnh chuyển hẹn giờ: làm sao không chạy hai lần khi có hai instance?

- **Ba lớp chặn:**
  1. Claim lệnh tới hạn bằng `FOR UPDATE SKIP LOCKED`.
  2. Key idempotency tất định `sched:{id}:{epochSecond(runAt)}`.
  3. Ràng buộc UNIQUE `uq_tx_sched_run (scheduled_transfer_id, scheduled_run_at)`.
- **Mỗi lần chạy là một transaction riêng.** Lỗi tạm thời thì thử lại ở lần quét sau. ONCE trễ quá 6 giờ thì `FAILED` thay vì trừ tiền muộn.

## E. Bảo mật

### 20. JWT không thu hồi được, vậy khóa tài khoản thì sao?

- **Access token chỉ sống 15 phút.**
- **Refresh token dùng một lần, xoay vòng.** Bị dùng lại sau 10 giây thì cả "họ" token bị thu hồi (nghi bị đánh cắp). Admin khóa user thì mọi refresh token của user đó bị thu hồi ngay trong cùng transaction.
- **Mọi thao tác ghi kiểm lại `status` trong DB,** nên tài khoản bị khóa không chuyển được tiền dù access token còn hạn.
- **Hướng cải tiến:** `token_version` trong JWT ([known-limitations.md](known-limitations.md)).

### 21. Chống dò PIN thế nào? Vì sao sai PIN là 403 mà không phải 401?

- **Tối đa 5 lượt thử trong 30 phút,** đếm bằng Lua (INCR + PEXPIRE nguyên tử) **trước** khi chạy BCrypt. Nếu kiểm xong mới đếm, N request song song đều được kiểm trước khi bộ đếm kịp tăng. Đo được: 200 request song song từ một ví chỉ được kiểm 5 lần.
- **Redis lỗi thì từ chối** (fail-closed, `503`).
- **403 vì danh tính đã xác thực** (token hợp lệ), chỉ là không được phép làm thao tác này. 401 sẽ khiến client đăng xuất người dùng.

### 22. Vì sao kiểm PIN nằm ngoài transaction?

- **BCrypt tốn khoảng 55 ms CPU.** Làm trong transaction thì giữ connection và có thể cả khóa ví trong 55 ms, nên throughput của ví nóng giảm hàng chục lần.
- **`*Facade` (không `@Transactional`)** kiểm PIN/OTP xong mới gọi service có transaction.
- **ArchUnit chặn** việc gắn `@Transactional` lên Facade; Facade còn tự assert không có transaction đang chạy.

## F. Kiến trúc, hiệu năng và kiểm thử

### 23. Vì sao Modular Monolith mà không microservices?

- **Chuyển tiền cần một transaction ACID** đụng tới 5 bảng. Microservices sẽ biến nó thành saga có bù trừ, thêm trạng thái trung gian và lỗi phân tán, trong khi đồ án do một người làm trong 45 ngày.
- **Ranh giới module vẫn được cưỡng chế bằng ArchUnit:** không dùng repository hay entity của module khác; tham chiếu bằng UUID; chỉ `DoubleEntryBooker` và `ReversalService` được ghi ledger. Muốn tách service sau này thì đổi lời gọi interface thành lời gọi mạng.

### 24. Hệ thống chịu tải được bao nhiêu? Nút thắt ở đâu?

- **Máy dev 12 core, JMeter chạy cùng máy:**
  - BCrypt cost 10 (như production): khoảng 130 req/s cho cả nhiều ví (A) lẫn một ví nóng (B). Giới hạn là **CPU**; load average đo được là 92.
  - Cost 4: A đạt khoảng 760 req/s, còn B dừng ở khoảng 200–285 req/s. Giới hạn là **khóa của một hàng**, khoảng 3,5 ms mỗi giao dịch.
- **Cỡ pool kết nối 12–48** không làm B nhanh hơn.
- **Mọi lần chạy:** đối soát `ok`, không ví âm, không lệch ledger.

*Bằng chứng:* [performance.md](performance.md).

### 25. Làm sao chứng minh hệ thống đúng khi chạy đồng thời?

- **Test đồng thời:**
  - 100 lệnh hai chiều không deadlock.
  - 50 lệnh từ ví chỉ đủ cho 10 lệnh: đúng 10 thành công.
  - Retry trùng key song song: tiền chỉ chuyển một lần.
- **Test E2E với Testcontainers:** PostgreSQL, Redis, RabbitMQ thật, job nền chạy thật.
- **ArchUnit** cho kiến trúc; **test contract** cho API.
- **JMeter 4 kịch bản**, mỗi lần chạy kết thúc bằng kiểm SQL trực tiếp và đối soát.
- **Tổng cộng:** 336 test backend, 50 test mobile.

---

## Tự kiểm tra: 5 câu hỏi

Trả lời bằng lời của mình trước, rồi mới mở đáp án.

**1.** Nếu bỏ bước sắp xếp UUID trong `lockInOrder`, hai lệnh A→B và B→A gửi cùng lúc sẽ ra sao? Người dùng nhận mã lỗi gì, và tiền có bị sai không?

<details><summary>Đáp án gợi ý</summary>

- Có thể deadlock: mỗi bên giữ một ví và chờ ví kia.
- PostgreSQL phát hiện sau `deadlock_timeout` và hủy một transaction. App trả `409 RESOURCE_BUSY`.
- **Tiền không sai**, vì transaction bị hủy rollback toàn bộ, kể cả key idempotency. Client retry cùng key là an toàn.
- Cái giá là **khả dụng và độ trễ**, không phải tính đúng đắn. Đó là lý do khóa theo thứ tự là tối ưu, chứ không phải điều kiện để đúng.
</details>

**2.** Nếu tách `IdempotencyService.claim()` ra một transaction `REQUIRES_NEW` (commit key trước rồi mới chuyển tiền), hãy kể một kịch bản cụ thể làm hệ thống sai.

<details><summary>Đáp án gợi ý</summary>

1. Key được commit ở trạng thái `IN_PROGRESS`.
2. Transaction chuyển tiền thất bại hoặc tiến trình chết, nên tiền không chuyển nhưng key vẫn `IN_PROGRESS`.
3. Client retry cùng key, gặp `IDEMPOTENCY_IN_PROGRESS` mãi mãi, hoặc phải có job dọn key mồ côi với timeout. Nếu dọn quá sớm khi request đầu vẫn đang chạy, request retry chạy song song và có thể trừ tiền hai lần.

Ghi key trong cùng transaction loại bỏ cả hai trường hợp.
</details>

**3.** Trong demo, 20 request song song cùng key: vì sao 19 request kia nhận `201` chứ không nhận lỗi? Chúng chờ ở đâu, và nếu request đầu thất bại vì thiếu tiền thì chúng nhận gì?

<details><summary>Đáp án gợi ý</summary>

- Chúng chờ ở câu `INSERT … ON CONFLICT DO NOTHING`: ràng buộc UNIQUE gặp dòng chưa commit của request đầu, nên PostgreSQL bắt chúng chờ transaction đó kết thúc.
- **Request đầu commit:** INSERT trả 0 dòng; chúng đọc response `COMPLETED` và replay `201`.
- **Request đầu rollback (thiếu tiền):** dòng key biến mất. Một request đang chờ chèn được và tự xử lý (cũng nhận `422`). Các request khác lại chờ request này.

Không bao giờ có response "thành công" cho một giao dịch không tồn tại.
</details>

**4.** Kịch bản B (300 luồng vào một ví) dừng ở khoảng 200–285 req/s dù tăng pool lên 48 connection. Vì sao? Muốn tăng thì làm gì?

<details><summary>Đáp án gợi ý</summary>

- Mọi giao dịch phải giữ **cùng một khóa hàng** khoảng 3,5 ms, nên trần là khoảng 1 / 0,0035 ≈ 285 giao dịch/giây, bất kể có bao nhiêu connection. Connection thêm vào chỉ đứng chờ khóa.
- **Muốn tăng:**
  - Rút ngắn thời gian giữ khóa (ít câu SQL hơn trong vùng khóa).
  - Chia ví nóng thành nhiều ví con (sharding: `SYSTEM_CASH_0..N`, nhiều ví thu của merchant).
  - Ghi phía hệ thống theo lô (netting).
</details>

**5.** Merchant nhận **hai lần** cùng một webhook. Điều đó có thể xảy ra không? Vì sao, và merchant phải làm gì?

<details><summary>Đáp án gợi ý</summary>

- **Có thể.** Outbox giao **ít nhất một lần** (at-least-once). Ví dụ: dispatcher gửi thành công nhưng instance chết trước khi đánh dấu `PUBLISHED`; dòng `PROCESSING` quá 2 phút được trả về `PENDING` và gửi lại. Hoặc merchant xử lý xong nhưng trả lời quá 5 giây, nên bị coi là lỗi và gửi lại.
- **Merchant phải idempotent:** lưu `X-Event-Id` đã xử lý (khóa duy nhất) và bỏ qua lần trùng; kiểm chữ ký và timestamp trước.
- Phía ví cũng làm đúng như vậy với consumer RabbitMQ (`processed_events`).
</details>
