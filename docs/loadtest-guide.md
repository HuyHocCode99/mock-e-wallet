# Hướng dẫn chạy load test (JMeter, Pop!_OS, non-GUI)

Mục tiêu chính là **tính đúng đắn dưới tải**: không ví âm, ledger không lệch, idempotency giữ được. Tốc độ là thứ yếu.
Kết quả ghi vào [performance.md](performance.md).

## 0. Chuẩn bị một lần

**Cài JMeter 5.6.3** từ apache.org, đặt ngoài repo (máy dev: `~/tools/apache-jmeter-5.6.3`). Không dùng gói apt: bản đó rất cũ.

```bash
mkdir -p ~/tools/jmeter-download && cd ~/tools/jmeter-download
```

```bash
curl -fLO https://dlcdn.apache.org/jmeter/binaries/apache-jmeter-5.6.3.tgz
```

```bash
curl -fLO https://downloads.apache.org/jmeter/binaries/apache-jmeter-5.6.3.tgz.sha512
```

Kiểm tra checksum. Phải in `OK`; nếu không thì xóa file, đừng giải nén:

```bash
sha512sum -c apache-jmeter-5.6.3.tgz.sha512
```

```bash
tar -xzf apache-jmeter-5.6.3.tgz -C ~/tools
```

**Trong mỗi terminal chạy load test:**

```bash
export PATH=$HOME/tools/apache-jmeter-5.6.3/bin:$PATH
```

Máy ít RAM thì giảm heap JMeter (mặc định 1 GB):

```bash
export HEAP="-Xms512m -Xmx768m -XX:MaxMetaspaceSize=256m"
```

500 luồng cần nhiều file descriptor:

```bash
ulimit -n 10000
```

- DB riêng `mock_ewallet_loadtest` đã được tạo (owner `ewallet`). Seeder **từ chối chạy** trên DB nào không có chữ `loadtest` trong tên.
- Redis phải chạy (`redis-cli ping` → `PONG`), vì kiểm tra PIN fail-closed khi không có Redis.
- **JMeter và app chạy trên cùng một máy (12 core) sẽ tranh CPU với nhau.** Ghi chú điều này vào báo cáo, và nếu được thì chạy JMeter trên máy khác (`-Jhost=<ip>`).

## 1. Khởi động app với profile `loadtest` và seed dữ liệu

```bash
cd ~/Documents/WorkSpace/DoAn2
mvn -q -DskipTests package
set -a && . ./.env && set +a
DB_URL=jdbc:postgresql://localhost:5432/mock_ewallet_loadtest \
SPRING_PROFILES_ACTIVE=loadtest SEED_USERS=1000 PIN_BCRYPT_COST=10 \
java -jar target/mock-e-wallet-0.0.1-SNAPSHOT.jar
```

- Đợi log `Load test seed done: 1000 users ...` (seed chạy **sau** dòng `Started`). App tiếp tục phục vụ request ngay sau khi seed xong.
- `PIN_BCRYPT_COST=10` giống production: mỗi request chuyển tiền tốn khoảng 55 ms CPU cho BCrypt. Chạy thêm một vòng với `PIN_BCRYPT_COST=4` (seed lại) để đo riêng phần DB và khóa.
- **Giới hạn thử PIN** (5 lần, đếm TRƯỚC BCrypt, Task 20 F2) được nới trong profile `loadtest`.
  - Với giá trị production, C (200 luồng từ một ví) chỉ được kiểm PIN 5 lần: 5 × `201` và 195 × `429`. Đó là cơ chế bảo vệ chạy đúng (đã đo, xem performance.md), nhưng nó che mất phần khóa ví mà C và D muốn đo.
  - Muốn đo lại với giá trị production thì thêm `LOADTEST_PIN_MAX_FAILURES=5`.
- App nên chạy với `java -Xmx1g -jar ...` khi JMeter chạy cùng máy, để hai bên không tranh RAM.
- Seed tạo `loadtest/data/` (**đã nằm trong `.gitignore`, vì chứa bearer token còn hạn 2 giờ**):
  - `users.csv`: `token,phone` của N người gửi.
  - `receivers.csv`: `receiverPhone`, được xoay nửa vòng so với `users.csv`.
  - `loadtest.properties`: PIN, số điện thoại hot (B), token nguồn drain (C), token gửi trùng key (D), token admin.
  - `ids.properties`: userId của các user đặc biệt, dùng cho `verify.sh`.
- Các lần chạy app sau mà **không seed** thì bỏ `SEED_USERS` (mặc định 0).
- Seed lại thì thêm user mới vào DB (dữ liệu cũ vẫn còn), và các file trong `loadtest/data/` bị ghi đè.

## 2. Chạy từng kịch bản (terminal khác)

```bash
loadtest/scripts/run.sh A        # 500 luồng, 60 giây, chuyển ngẫu nhiên giữa các ví
loadtest/scripts/run.sh B        # 300 luồng, 60 giây, cùng chuyển vào 1 ví (hot row)
loadtest/scripts/run.sh C        # 200 luồng cùng lúc từ 1 ví có tiền cho đúng 100 giao dịch
loadtest/scripts/run.sh D        # 50 luồng cùng lúc, CÙNG một X-Idempotency-Key
```

- Đổi tham số: `THREADS=100 DURATION=120 RAMPUP=5 loadtest/scripts/run.sh A`.
- **Kịch bản C** chỉ đúng với một ví nguồn **vừa seed**: trước mỗi lần chạy C, khởi động lại app với `SEED_USERS=...`.
- Mỗi lần chạy, `run.sh` làm 4 việc:
  1. Chạy JMeter non-GUI: `jmeter -n -t loadtest/jmeter/wallet-load.jmx -q loadtest/data/loadtest.properties ...`.
  2. In bảng đếm HTTP status từ `results.jtl`.
  3. Gọi `GET /api/v1/admin/reconciliation` (`reconcile.sh`). Thread group tearDown trong `.jmx` cũng gọi lại endpoint này và assert `"ok":true`.
  4. Kiểm tra trực tiếp bằng SQL (`verify.sh`): ví âm, ví lệch ledger, tổng mọi ví = 0, giao dịch PENDING, và kỳ vọng riêng của B, C, D.

## 3. Kết quả nằm ở đâu

| Nội dung | Đường dẫn |
|---|---|
| Báo cáo HTML (throughput, p90/p95/p99, lỗi) | `loadtest/reports/<KỊCH_BẢN>-<thời_gian>/index.html`, mở bằng `xdg-open` |
| Dữ liệu thô của từng request | `loadtest/results/<KỊCH_BẢN>-<thời_gian>/results.jtl` |
| Log JMeter | `loadtest/results/.../jmeter.log` |
| Kết quả đối soát | `loadtest/results/.../reconciliation.json` |
| Kiểm tra SQL | `loadtest/results/.../verify.txt` |

Ba thư mục `loadtest/data`, `loadtest/results` và `loadtest/reports` đều bị git bỏ qua.

## 4. Thử nghiệm pool (mục 6 của performance.md)

```bash
DB_POOL_SIZE=12 DB_CONNECTION_TIMEOUT=3000 ... java -jar ...   # đổi bằng biến môi trường, không sửa code
```

## 5. Bắt đầu lại từ DB sạch (xóa sạch dữ liệu load test)

Chạy ở terminal của hệ điều hành. Thao tác này **xóa toàn bộ** `mock_ewallet_loadtest`:
```bash
sudo -u postgres psql -c "DROP DATABASE mock_ewallet_loadtest;" -c "CREATE DATABASE mock_ewallet_loadtest OWNER ewallet;"
```

## 6. Kiểm tra N+1 dưới tải (tùy chọn)

Thêm profile `sqlstats`: `SPRING_PROFILES_ACTIVE=loadtest,sqlstats`. Mỗi request sẽ in một dòng `Session Metrics ... N JDBC statements executed`. Log chỉ có câu SQL, **không có giá trị tham số**. Profile này làm chậm app: chỉ bật khi cần soi, không bật khi đo tốc độ.
