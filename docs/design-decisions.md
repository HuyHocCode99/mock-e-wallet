# Các quyết định thiết kế

**Cấu trúc mỗi quyết định:** vấn đề → các phương án → lý do chọn → đánh đổi (cái giá phải trả).

**Bằng chứng:** mỗi mục có dòng "Kiểm chứng" chỉ tới test hoặc số đo. Số liệu tải lấy từ [performance.md](performance.md); kiến trúc tổng thể ở [architecture.md](architecture.md).

---

## 1. Sổ cái kép (double-entry ledger)

**Vấn đề.** Nếu chỉ `UPDATE wallets SET balance = balance - x`, thì khi số dư sai sẽ không biết sai từ đâu, và không có bằng chứng tiền đi đâu. Lỗi code hoặc một câu SQL tay có thể tạo hoặc làm mất tiền mà không ai phát hiện.

**Phương án:**
- (a) Chỉ lưu số dư.
- (b) Lưu số dư cộng một bảng lịch sử một dòng mỗi giao dịch.
- (c) Kế toán kép: mỗi giao dịch có ít nhất 2 bút toán DEBIT/CREDIT có tổng bằng nhau. Số dư chỉ là bản cache của tổng bút toán.

**Chọn (c).**
- **Bất biến kiểm tra được bằng SQL:** mỗi ví `balance = SUM(CREDIT) − SUM(DEBIT)`, và tổng mọi ví (gồm ví SYSTEM) = 0.
- **Tiền có đối ứng:** tiền vào hệ thống từ "bên ngoài" được ghi DEBIT vào ví `SYSTEM_CASH`, nên ví này được phép âm. Phí ghi CREDIT vào `SYSTEM_FEE`.
- **Hoàn tiền là bút toán ngược,** không sửa dòng cũ. Lịch sử vì thế không bao giờ bị viết lại.
- `ReconciliationService` chạy 6 kiểm tra (a–f) mỗi đêm và có API cho admin.

**Đánh đổi:**
- Mỗi giao dịch ghi thêm 2–3 dòng, bảng `ledger_entries` lớn nhanh gấp 2–3 lần bảng giao dịch.
- Số dư trong `wallets` là dữ liệu thừa (denormalized), có thể lệch nếu có lỗi. Chính vì vậy phải có đối soát.
- Lập trình viên phải hiểu chiều DEBIT/CREDIT. Quy ước của dự án: source = ví bị DEBIT, destination = ví được CREDIT.

**Kiểm chứng:**
- `ReversalAndReconciliationTest`.
- Mỗi lần chạy JMeter đều kết thúc bằng đối soát `ok: true` và tổng mọi ví = 0,0000 (performance.md mục 4).

---

## 2. Khóa bi quan (pessimistic) thay vì khóa lạc quan (optimistic)

**Vấn đề.** Hai request cùng trừ tiền một ví: cả hai đọc số dư 100, cùng trừ 80, cùng ghi. Kết quả là mất một lần cập nhật (lost update), hoặc ví âm.

**Phương án:**
- (a) **Optimistic** (`@Version`): đọc không khóa, lúc ghi kiểm tra version, lệch thì retry.
- (b) **Pessimistic** (`SELECT ... FOR UPDATE`): khóa hàng trước khi đọc số dư.
- (c) **Isolation `SERIALIZABLE`:** để PostgreSQL phát hiện xung đột rồi retry.
- (d) **Một câu `UPDATE ... WHERE balance >= x`** nguyên tử.

**Chọn (b) làm cơ chế chính; giữ `@Version` trên `Wallet` làm lưới an toàn thứ hai.**
- **Nhiều xung đột trên cùng một hàng.** Ví nóng (ví merchant nhận tiền, `SYSTEM_CASH`, `SYSTEM_FEE`) bị tranh liên tục. Với optimistic, request thua phải làm lại toàn bộ (đọc, tính phí, kiểm hạn mức) và có thể thua tiếp: retry storm. Đo được ở kịch bản B: 300 luồng vào một ví, **0 lỗi**, p99 1,3 s (cost 4), vì các request xếp hàng chờ khóa thay vì thất bại rồi làm lại.
- **Kiểm tra cần thấy dữ liệu mới nhất.** Hạn mức (tổng giao dịch trong ngày) và số dư phải được kiểm trên dữ liệu không đổi cho tới lúc commit. Khi giữ khóa ví người gửi, các giao dịch song song của chính người đó bị xếp hàng, nên phép đếm hạn mức luôn đúng.
- **(d) chỉ bảo vệ được số dư:** không áp được hạn mức hay phí, và không ghi được `balance_after` cho ledger một cách nhất quán.
- **(c) đẩy độ phức tạp sang client:** phải retry lỗi `40001` ở mọi chỗ. Đổi lại, nó vẫn chạy tuần tự trên ví nóng.

**Đánh đổi:**
- Throughput của một ví nóng có trần: khoảng 285 req/s trên máy dev, tức khoảng 3,5 ms giữ khóa cho mỗi giao dịch.
- Request phải chờ. Có giới hạn `lock_timeout = 5s`; quá thời gian thì trả `409 RESOURCE_BUSY` để client thử lại.
- Phải giữ transaction thật ngắn. BCrypt, Redis và DNS đều nằm ngoài transaction (`*Facade`, được ArchUnit kiểm).

**Kiểm chứng:**
- `TransferConcurrencyTest.concurrentOverdraftAttemptsNeverGoNegative`: 50 lệnh từ một ví chỉ đủ tiền cho 10 lệnh, kết quả đúng 10 thành công và 40 `INSUFFICIENT_FUNDS`.
- JMeter kịch bản C: 200 luồng, đúng 100 thành công, nguồn về 0.

---

## 3. Khóa theo thứ tự UUID tăng dần

**Vấn đề.** Giao dịch T1 chuyển A→B khóa A rồi chờ B, trong khi T2 chuyển B→A khóa B rồi chờ A. Đây là deadlock: PostgreSQL phát hiện sau `deadlock_timeout` và hủy một bên.

**Phương án:**
- (a) Để PostgreSQL phát hiện deadlock rồi retry.
- (b) Khóa theo thứ tự cố định toàn cục.
- (c) Khóa bằng một câu `SELECT ... WHERE id IN (...) ORDER BY id FOR UPDATE`.

**Chọn (b).**
- `WalletService.lockInOrder` sắp các id theo `UUID.toString()`, rồi khóa lần lượt từng hàng.
- Vì mọi giao dịch khóa theo cùng một thứ tự, không thể có chờ vòng tròn. Điều này đúng cả khi có ví thứ ba (`SYSTEM_FEE`) hoặc khi hoàn tiền.
- **Vì sao dùng `toString()` mà không dùng `UUID.compareTo`:** `compareTo` của Java so sánh hai số `long` có dấu, nên khác với thứ tự `uuid` của PostgreSQL. Dùng `toString()` (so từng byte) thì khớp với `ORDER BY id` trong SQL, nên nếu sau này có chỗ khóa bằng SQL cũng không tạo deadlock.
- **(c) cũng tạo được thứ tự:** PostgreSQL khóa các hàng theo thứ tự chúng được trả về sau bước sắp xếp. Nhưng khi đó thứ tự khóa là hệ quả của kế hoạch thực thi, không nhìn thấy trong code.
- **Khóa từng hàng trong Java có hai lợi ích:** thứ tự hiện rõ ở một chỗ (`LOCK_ORDER`), và mỗi hàng được xử lý riêng, ví dụ `refresh` một entity đã nạp trước đó (F5).

**Đánh đổi:**
- Phải biết **trước** mọi ví sẽ bị khóa. Vì vậy phí được tính trước khi khóa: nếu có phí thì `SYSTEM_FEE` được đưa vào cùng một lần khóa.
- **Không được nạp `Wallet` không khóa** trong transaction ghi số dư. Nếu lỡ nạp, `lockInOrder` dùng `refresh(PESSIMISTIC_WRITE)` để lấy bản mới nhất (Task 20, F5).

**Kiểm chứng:** `TransferConcurrencyTest.opposingTransfersDoNotDeadlockAndConserveMoney`: 100 lệnh A→B cùng 100 lệnh B→A chạy song song, không có lỗi nào, tổng tiền giữ nguyên.

---

## 4. Idempotency bằng `INSERT ... ON CONFLICT DO NOTHING` trong cùng transaction

**Vấn đề.** Client gửi chuyển tiền, mạng rớt trước khi nhận response, rồi client gửi lại. Server không được trừ tiền lần hai, và phải trả đúng kết quả lần đầu.

**Phương án:**
- (a) Redis `SET NX` cho key.
- (b) Ghi key trong một transaction riêng (`REQUIRES_NEW`) trước, rồi mới chuyển tiền.
- (c) Ghi key **trong cùng transaction với tiền**, dùng ràng buộc UNIQUE `(user_id, idempotency_key)` và `INSERT ... ON CONFLICT DO NOTHING`.

**Chọn (c).**
- **Key và tiền cùng commit hoặc cùng rollback:** không bao giờ có trường hợp "đã trừ tiền nhưng chưa lưu key" hay "đã lưu key nhưng chưa trừ tiền".
- **(a) và (b) đều có khe hở như vậy:** Redis và PostgreSQL không cùng một transaction. Với (b), nếu tiến trình chết giữa hai transaction thì còn lại một key `IN_PROGRESS` mồ côi.
- **Request trùng key đến song song** sẽ chờ ở chính câu INSERT, vì ràng buộc UNIQUE với một dòng chưa commit. Khi request đầu commit, nó đọc response đã lưu và **replay** đúng status và body, kèm header `X-Idempotency-Replayed: true`.
- **Body khác với cùng key** (so bằng `request_hash` SHA-256 trên payload chuẩn hóa) thì trả `409 IDEMPOTENCY_KEY_REUSED`.

**Đánh đổi:**
- Request trùng phải chờ request đầu chạy xong; không thể trả lời "đang xử lý" ngay.
- Bảng key lớn dần, nên key hết hạn sau 24h và được xóa theo lô 1000 dòng (`IdempotencyKeyCleaner`, `FOR UPDATE SKIP LOCKED`). Client retry sau hơn 24h sẽ bị coi là request mới.
- **Ba endpoint không dùng key, có chủ đích:** `/register` và `/otp/request` chưa có hoặc không cần user_id; với `/pin`, request hash của PIN có thể bị dò ngược.

**Kiểm chứng:**
- `TransferConcurrencyTest.concurrentRetriesWithSameKeyMoveMoneyOnce`.
- JMeter kịch bản D: 50 request song song cùng key → 50 × `201` nhưng DB chỉ có đúng +1 giao dịch.

---

## 5. Transactional outbox

**Vấn đề.** Sau khi chuyển tiền phải gửi thông báo (RabbitMQ) và webhook cho merchant. Gửi **trong** transaction thì gặp "dual write":
- Broker nhận tin rồi DB rollback, nên gửi đi một thông báo sai.
- Broker chậm làm transaction (và khóa ví) bị giữ lâu.

Gửi **sau** commit thì tiến trình chết đúng lúc đó làm mất sự kiện.

**Phương án:**
- (a) Gửi trong `@Transactional`.
- (b) Gửi trong callback `afterCommit`.
- (c) Outbox: ghi sự kiện vào bảng `outbox_events` trong cùng transaction với tiền; một relay đọc bảng và gửi sau.
- (d) CDC (Debezium đọc WAL).

**Chọn (c).**
- **Sự kiện tồn tại khi và chỉ khi giao dịch commit.**
- **Relay gửi ngoài transaction:**
  - Claim bằng `UPDATE ... RETURNING` với `FOR UPDATE SKIP LOCKED`, nên chạy nhiều instance vẫn an toàn.
  - Dùng publisher confirms; tin không route được bị coi là lỗi.
  - Lỗi thì retry với backoff mũ, tối đa 15 lần rồi chuyển `FAILED`. Admin có thể requeue.
- **(d) cho kết quả tương tự** nhưng cần thêm Kafka Connect/Debezium: quá nặng cho một đồ án một người.

**Đánh đổi:**
- **At-least-once:** một sự kiện có thể được gửi hai lần (relay chết sau khi gửi, trước khi đánh dấu). Consumer phải chống trùng bằng bảng `processed_events` (khóa chính `consumer + event_id`).
- Có độ trễ: relay quét mỗi giây khi rảnh.
- Bảng outbox lớn dần.
- Payload chỉ chứa id, loại, số tiền, thời gian, người nhận. Không có số dư, số điện thoại hay mô tả.

**Kiểm chứng:**
- `OutboxRabbitMqTest`: RabbitMQ thật bằng Testcontainers.
- `WalletEndToEndTest`.
- Load test: relay đẩy 5–17 nghìn sự kiện/phút trong khi tải vẫn chạy (performance.md mục 6).

---

## 6. Trigger trong database cho ledger

**Vấn đề.** Các bất biến của sổ cái (không sửa, không xóa, DEBIT = CREDIT) nếu chỉ nằm trong code Java thì một bug, một migration sai hoặc một câu SQL tay vẫn phá được.

**Phương án:**
- (a) Chỉ kiểm trong code.
- (b) Phân quyền DB: user ứng dụng không có quyền UPDATE/DELETE trên bảng.
- (c) Trigger.

**Chọn (c), kèm ArchUnit ở tầng code.**
- **Chặn sửa và xóa:** `trg_ledger_no_update_delete` và `trg_ledger_no_truncate` từ chối mọi UPDATE/DELETE/TRUNCATE.
- **Kiểm cân bằng lúc commit:** `trg_ledger_balanced` là CONSTRAINT TRIGGER `DEFERRABLE INITIALLY DEFERRED`. Nó kiểm tổng DEBIT = tổng CREDIT của từng giao dịch **lúc COMMIT**, nên các dòng được chèn lần lượt mà không bị báo lỗi giữa chừng.
- **(b) tốt hơn ở môi trường thật,** nhưng dự án dùng một user DB cho cả ứng dụng lẫn migration. Trigger bảo vệ cả trường hợp dùng chung user.
- `admin_audit_log` dùng cùng kiểu trigger append-only.

**Đánh đổi:**
- Mỗi dòng ledger chạy thêm một câu `SUM` theo `transaction_id`. Chỉ 2–3 dòng nhờ index `idx_ledger_tx`, nên chi phí nhỏ.
- **Không thể sửa bút toán sai:** phải ghi bút toán ngược. Đây là chủ đích.
- DB test không thể dọn bằng `TRUNCATE`, nên dữ liệu test tích lũy dần, và test phải tự tạo dữ liệu riêng.

**Kiểm chứng:** `LedgerTriggerTest`:
- UPDATE và DELETE trên `ledger_entries` bị từ chối.
- Một giao dịch chỉ có dòng CREDIT bị từ chối lúc COMMIT, và cả giao dịch rollback.

Admin log được kiểm tương tự trong `AdminApiTest.auditLogIsAppendOnly`.

---

## 7. Phí: một giao dịch, ba bút toán

**Vấn đề.** Chuyển 10 triệu tốn phí 10.000 đ. Phí thuộc về ai, ghi thế nào để vẫn cân bằng, và hoàn tiền thì sao?

**Phương án:**
- (a) Trừ phí vào số tiền người nhận nhận được.
- (b) Tạo một giao dịch phí riêng.
- (c) Một giao dịch có 3 dòng: DEBIT người gửi `amount + fee`, CREDIT người nhận `amount`, CREDIT `SYSTEM_FEE` `fee`.

**Chọn (c).**
- **Người nhận nhận đủ số tiền đã nhập; người gửi trả phí** (giống ví điện tử thật).
- **Một giao dịch nên nguyên tử:** không có trạng thái "đã chuyển nhưng chưa thu phí".
- **Đối soát kiểm được trực tiếp:** check (f) "tổng DEBIT = amount + fee_amount" kiểm thẳng cấu trúc này.
- **Hoàn tiền nhân bản cả dòng phí** theo chiều ngược, nên phí cũng được trả lại.
- **Phí = 0 thì chỉ có 2 dòng.**

**Đánh đổi:**
- **`SYSTEM_FEE` thành hàng nóng thứ hai,** giống `SYSTEM_CASH`: mọi giao dịch có phí xếp hàng trên nó.
- **Phải tính phí trước khi khóa** (xem mục 3). Rule phí có thể đổi giữa lúc client xem báo giá và lúc gửi. Client gửi kèm `expectedFee`; lệch thì trả `409 FEE_CHANGED` thay vì âm thầm thu phí mới.
- **Làm tròn:** `HALF_UP`, scale 4, làm tròn trước rồi mới kẹp vào khoảng min/max.

**Kiểm chứng:** `FeeCalculatorTest`, `FeeAndLimitTest`.

---

## 8. Vì sao chưa dùng microservices và Kafka

**Vấn đề.** Mô tả công việc backend hay nhắc microservices và Kafka. Có nên chia hệ thống thành các service riêng (auth, wallet, transaction…) không?

**Phương án:**
- (a) Microservices, mỗi service một database, giao tiếp qua Kafka, dùng saga cho giao dịch nhiều bước.
- (b) Modular Monolith: một ứng dụng, một database, ranh giới module được cưỡng chế.

**Chọn (b).**
- **Tiền cần ACID:** chuyển tiền đụng ví, giao dịch, ledger, idempotency và outbox. Trong một database, tất cả nằm trong **một** transaction. Tách service thì mỗi bước thành một transaction riêng, phải viết saga và bù trừ, tức là nhiều trạng thái trung gian hơn và nhiều chỗ để sai hơn.
- **Quy mô:** một người, 45 ngày. Vận hành nhiều service (service discovery, tracing, nhiều database, versioning API nội bộ) chiếm hết thời gian mà không giải quyết bài toán nào của đồ án.
- **Vẫn tách được sau này:** module chỉ gọi nhau qua interface; ArchUnit cấm dùng repository hay entity của module khác; tham chiếu chéo bằng UUID. Muốn tách module `notification` hay `webhook` thì chỉ cần đổi lời gọi interface thành lời gọi mạng.
- **RabbitMQ thay vì Kafka:**
  - Bài toán ở đây là giao từng tin nhắn cho consumer, với ack, retry, dead-letter queue (`notification.transactions.dlq`) và `x-delivery-limit`. RabbitMQ (quorum queue) làm sẵn những việc này.
  - Kafka mạnh khi cần lưu log sự kiện lâu dài để replay, có nhiều consumer group, thông lượng rất lớn. Dự án chưa cần các điều đó, và Kafka tốn RAM hơn trên máy dev vốn đã hạn chế.
  - Outbox không phụ thuộc broker: đổi sang Kafka chỉ cần thay `OutboxPublisher`.

**Đánh đổi:**
- Không scale riêng từng phần: muốn tăng xử lý chuyển tiền thì phải nhân cả ứng dụng. Tuy vậy, mọi job nền đã an toàn khi chạy nhiều instance nhờ SKIP LOCKED.
- Một database là điểm nghẽn chung và là điểm lỗi đơn (xem [known-limitations.md](known-limitations.md)).

---

## 9. Các quyết định nhỏ hơn (tóm tắt)

| Quyết định | Lý do | Đánh đổi |
|---|---|---|
| Tiền là `BigDecimal` / `NUMERIC(19,4)`, trong JSON là **chuỗi** | `double` không biểu diễn đúng 0,1; số JSON lớn bị JavaScript làm tròn (giới hạn 2^53) | Client phải tự xử lý tiền (admin-web dùng `BigInt`, mobile dùng `Money` tự viết) |
| Isolation mặc định READ COMMITTED + khóa hàng | Đủ đúng khi mọi chỗ ghi đều khóa; không cần retry `40001` | Phía đọc cần snapshot thì phải nói rõ: đối soát và thống kê dùng `REPEATABLE READ` |
| PIN đếm lượt thử **trước** BCrypt (Task 20, F2) | Nếu kiểm xong mới đếm, N request song song đều được kiểm trước khi bộ đếm kịp tăng | 200 request song song từ một ví chỉ được kiểm 5 lần, 195 nhận `429` (đã đo) |
| Access token 15 phút + refresh token dùng một lần, xoay vòng | Token bị lộ chỉ dùng được trong thời gian ngắn; refresh token bị dùng lại thì cả "họ" token bị thu hồi | Khóa tài khoản không chặn được access token đang còn hạn (≤ 15 phút), nhưng mọi thao tác ghi kiểm lại trạng thái trong DB |
| Redis chỉ chứa bộ đếm rate limit (không chứa tiền, không cache số dư) | Mất Redis không mất dữ liệu tiền | PIN fail-closed khi Redis lỗi: an toàn hơn khả dụng (13 lỗi `503` trong 8.260 request ở A cost 10) |
