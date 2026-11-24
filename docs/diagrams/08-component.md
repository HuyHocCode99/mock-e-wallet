# 08. Sơ đồ thành phần và triển khai

## 1. Mục đích và cách đọc

- **8.1 Thành phần logic:** hệ thống gồm những khối nào và khối nào được phép gọi khối nào. Dự án là *modular monolith*: một tiến trình JVM duy nhất, chia module có ranh giới.
- **8.2 Giao diện giữa client và API:** cấu trúc bên trong app Flutter và admin-web, và nhóm endpoint mỗi bên gọi.
- **8.3 Triển khai:** chạy thật bằng `docker-compose.yml` như thế nào: container, mạng, volume, cổng.

**Quy ước ký hiệu**

| Ký hiệu | Nghĩa |
|---|---|
| Hộp có biểu tượng thành phần | Thành phần (module, lớp chính, ứng dụng) |
| Vòng tròn nhỏ | Giao diện (interface) được cung cấp: REST API |
| Hình trụ / hàng đợi | Cơ sở dữ liệu / RabbitMQ |
| Hộp 3D (node) | Máy hoặc container |
| Khung có tên | Gói (package), mạng Docker |
| Mũi tên liền có chữ | Phụ thuộc hoặc kết nối; chữ là interface Java hoặc giao thức, cổng |
| Nét đứt, chữ "(dự kiến)" | Chưa có: reverse proxy TLS, CI, nhà cung cấp SMS/Push |
| Đường nối | Chỉ gồm đoạn thẳng và góc vuông |

## 2. Sơ đồ

### 8.1 Thành phần logic

![Thành phần logic](img/08-component-logical.svg)

Mã nguồn: [`src/08-component-logical.puml`](src/08-component-logical.puml)

Các mũi tên giữa module là **phụ thuộc thật**, đo từ lệnh `import` (bảng ở `02-class.md` mục 3.1), và được ArchUnit (`ArchitectureTest`) cưỡng chế: không vòng phụ thuộc, không gọi repository của module khác, `infrastructure` không import module nghiệp vụ.

### 8.2 Giao diện giữa hai client và REST API

![Giao diện client](img/08-component-clients.svg)

Mã nguồn: [`src/08-component-clients.puml`](src/08-component-clients.puml)

### 8.3 Triển khai

![Triển khai](img/08-deployment.svg)

Mã nguồn: [`src/08-deployment.puml`](src/08-deployment.puml)

## 3. Giải thích

**Hai client giống nhau ở những điểm quan trọng:**
- Mọi HTTP đi qua một lớp duy nhất (`ApiClient` bằng Dio / `lib/apiClient.ts` bằng fetch).
- Làm mới token theo kiểu **single-flight**: nhiều request cùng gặp token hết hạn chỉ gửi một `/auth/refresh`.
- Tiền chỉ xử lý bằng BigInt (`core/money.dart`, `lib/money.ts`), không bao giờ dùng số thực.
- Khóa idempotency sinh một lần cho mỗi ý định và giữ nguyên khi thử lại.

Khác nhau ở nơi lưu phiên: app dùng `flutter_secure_storage` (Keystore/Keychain), admin-web dùng `sessionStorage` (giới hạn đã ghi trong `known-limitations.md`).

**Triển khai (đúng như `docker-compose.yml`):**

| Service | Image | Mạng | Cổng publish | Volume |
|---|---|---|---|---|
| `app` | `mock-ewallet-app:local` (build từ `Dockerfile`, JRE 17, user 10001) | `backend`, `edge` | 8080 | không |
| `admin-web` | `mock-ewallet-admin-web:local` (nginx) | `edge` | 8081 | không |
| `postgres` | `postgres:16.15-alpine` | `backend` | **không** | `pgdata` |
| `redis` | `redis:7.4.12-alpine` (appendonly) | `backend` | **không** | `redisdata` |
| `rabbitmq` | `rabbitmq:4.3.7-management-alpine` | `backend` | **không** | `rabbitmqdata` |

Mạng `backend` có `internal: true`: PostgreSQL, Redis, RabbitMQ không ra được Internet và không có cổng nào mở ra ngoài. `app` nằm ở cả hai mạng; nó gọi webhook của merchant qua mạng `edge`. `admin-web` chỉ phục vụ file tĩnh và không vào được mạng `backend`: trình duyệt gọi thẳng API ở cổng 8080, được phép nhờ CORS (`ALLOWED_ORIGINS`).

## 4. Điểm cần nhấn mạnh khi bảo vệ

1. **Modular monolith thay vì microservice:** một transaction PostgreSQL bao trọn ví, giao dịch, sổ cái, outbox; ranh giới module vẫn được giữ bằng interface và ArchUnit. Tách microservice sau này chỉ cần thay interface bằng lời gọi mạng ở đúng các ranh giới đó.
2. **Cơ sở dữ liệu và broker không lộ ra ngoài:** chỉ hai cổng được publish (8080, 8081).
3. **Khởi động có thứ tự:** `app` chỉ chạy khi PostgreSQL, Redis, RabbitMQ đã *healthy*. Readiness của app chỉ gồm DB và Redis, không gồm RabbitMQ, vì outbox chịu được broker sập.
4. **Phần chưa có:** TLS (cần reverse proxy phía trước, khi đó đặt `FORWARD_HEADERS_STRATEGY=native`), CI, nhà cung cấp SMS/Push.

## 5. Nguồn đã dùng

`docker-compose.yml`, `Dockerfile`, `application.yml` (actuator, CORS), `architecture/ArchitectureTest`, các lệnh `import` giữa module; `mobile/lib` (`app/router.dart`, `data/api/api_client.dart`, `data/repositories/repositories.dart`, `data/storage/token_storage.dart`, `presentation/state`); `admin-web/src` (`features/*`, `lib/apiClient.ts`, `lib/auth.ts`); `docs/deployment.md`.
