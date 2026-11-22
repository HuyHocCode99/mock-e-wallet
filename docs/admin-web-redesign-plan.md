# Kế hoạch thiết kế lại admin-web ("Bàn cân")

Trạng thái: **đã duyệt (phương án B) và đã triển khai** trên nhánh `ui/redesign` (22/11/2026). Phần dưới là kế hoạch như đã duyệt; khác biệt khi triển khai ghi ở mục 11. Phạm vi: chỉ lớp giao diện (CSS, JSX trình bày, thành phần
dùng chung). Không đổi `lib/apiClient.ts`, `lib/money.ts`, `lib/types.ts`, các file `features/*/api.ts`, routing
trong `main.tsx`, và các `useQuery`/`useMutation` đang nằm trong file trang.

---

## 0. Khảo sát hiện trạng (22/11/2026)

**Kỹ thuật**
- Vite 8, React 19, TypeScript 7, **Tailwind v4** (`@tailwindcss/vite`, token khai báo bằng `@theme` trong
  `src/index.css`, không có `tailwind.config.js`).
- Không có thư viện UI hay biểu đồ: thành phần tự viết ở `components/ui.tsx` (370 dòng), icon tự vẽ ở
  `components/icons.tsx`, biểu đồ cột SVG tự vẽ ở `dashboard/DailyBarChart.tsx`.
- Ngôn ngữ hiển thị: tiếng Việt (giữ nguyên).
- CSP của nginx: `font-src 'self'`, `script-src 'self'` (không script inline). Font tự host qua bundle là được;
  không thể dùng script inline trong `index.html` để đặt theme trước khi render.
- Ứng dụng có **12 trang**, không phải 6: ngoài 6 trang trong brief còn Chi tiết người dùng, Chi tiết ví, Lịch
  chuyển tiền, Phí & hạn mức, Hàng đợi sự kiện, Nhật ký admin.

**Ảnh chụp đã soi** (trình duyệt trong app, dữ liệu DB test): Đăng nhập, Dashboard, Giao dịch, Chi tiết giao
dịch, Người dùng, Đối soát ở 1440px; Dashboard ở 360px.

**Điểm xấu / thiếu nhất quán**
1. Hướng thẩm mỹ hiện tại rơi đúng vào mẫu "nền kem + serif sách + điểm nhấn đồng thau" (`paper #f6f5f0`,
   Palatino, `brass-*`). Đây là mặc định chứ không phải lựa chọn riêng.
2. Nhãn viết hoa giãn chữ ở khắp nơi (30 chỗ `eyebrow`/`uppercase`): trên mọi tiêu đề trang ("TỔNG QUAN"),
   nhãn thẻ số liệu, tiêu đề cột bảng, nhóm sidebar, logo ("SỔ CÁI QUẢN TRỊ").
3. Chuỗi meta nối bằng " · " ở 20 chỗ (mô tả Dashboard, banner Đối soát, gợi ý thẻ số liệu).
4. Lưới 4 thẻ số liệu giống hệt nhau, cùng bóng xám; trạng thái quan trọng nhất ("Sổ cái: Cân bằng") chỉ là thẻ
   thứ 4, ngang hàng với "Ví người dùng". Ở 360px nó rơi xuống dưới màn hình đầu tiên.
5. Nhãn kiểu "NỢ - DEBIT" / "CÓ - CREDIT" (mẫu "TỪ — mảnh").
6. Mũi tên gắn vào mọi dòng của panel Sức khỏe hệ thống.
7. Màu Tailwind cứng (`emerald/rose/amber/sky/violet/stone-*`) rải ở 20 file, 416 tham chiếu màu: không đổi
   theme được, và không có dark mode.
8. Banner Đối soát khi **khớp** là khối xanh lá đặc chiếm cả chiều ngang: ồn ào đúng lúc lẽ ra phải yên.
9. Trang Giao dịch: form lọc 7 trường chiếm khoảng 1/3 màn hình trước khi thấy dòng đầu tiên; tiêu đề cột không
   cố định khi cuộn (và `overflow-x-auto` của `.table-wrap` sẽ chặn `position: sticky` nếu chỉ thêm vào).
10. `ConfirmDialog` đóng được bằng Esc nhưng **không khóa focus** và không trả focus về nút đã mở nó.
11. Font: chỉ dùng font hệ thống, nên mỗi máy hiển thị một kiểu; serif tiêu đề phụ thuộc Palatino/Noto Serif.
12. Mã ngắn (UUID 8 ký tự) và tên ví hệ thống dùng monospace cho nhãn dữ liệu nhỏ.
13. Điểm tốt nên giữ: badge trạng thái đã có chấm + chữ, loại giao dịch có biểu tượng hướng tiền, số tiền đã căn
    phải với `tabular-nums`, skeleton đúng khung bảng, bút toán chữ T ở trang chi tiết.

---

## 1. Ý tưởng chủ đạo

Đối tượng là **sổ cái kế toán kép**. Từ vựng thị giác lấy từ chính nghề kế toán, không lấy từ "dashboard SaaS":

- **Bàn cân**: hai vế Nợ và Có đặt đối xứng quanh một điểm tựa. Mắt người phán đoán *đối xứng* nhanh hơn phán
  đoán hai con số dài 13 chữ số có bằng nhau không.
- **Gạch tổng của người làm sổ**: trong sổ sách, dòng cộng có một gạch đơn phía trên, tổng cuối có gạch kép phía
  dưới. Dùng đúng quy ước này cho mọi dòng tổng (bút toán chữ T, bảng tổng hợp, chỉ báo cân bằng). Nó mang thông
  tin ("đây là tổng"), không phải trang trí.
- Còn lại: bề mặt xanh biển sâu, chữ một họ font, không bóng dưới thẻ, không gradient.

---

## 2. Palette

Định hướng: xanh biển sâu, lạnh. Nền tối **có màu xanh rõ** (không phải gần-đen pha xanh). Mỗi màu đều có vai trò;
màu trạng thái chỉ dùng cho trạng thái.

### Nền và chữ (dark, mặc định)

| Tên | Token | Hex | Dùng cho |
|---|---|---|---|
| Biển đêm | `--canvas` | `#0F1B27` | nền trang |
| Boong | `--surface` | `#15222F` | panel, bảng, sidebar |
| Mạn | `--raised` | `#1C2B3A` | tiêu đề bảng, hover, ô nhập, popover |
| Sương | `--text` | `#E4EBF3` | chữ chính, số tiền |
| Sương mờ | `--text-2` | `#A3B3C5` | chữ phụ, nhãn trường |
| Đá | `--muted` | `#8597AC` | gợi ý, thời gian phụ |
| Thép | `--accent` | `#6AA6F0` | hành động chính, link, focus ring |

Viền: `--line` `#2A3C4F` (viền mảnh giữa các bề mặt), `--line-strong` `#5F7590` (viền ô nhập, ≥ 3:1 theo WCAG 1.4.11).

### Ngữ nghĩa

| Vai trò | Dark | Light | Ghi chú |
|---|---|---|---|
| Nợ / DEBIT | `#E39A62` hổ phách đồng | `#9E4F0C` | vế tiền đi ra khỏi ví |
| Có / CREDIT | `#45C2B1` xanh mòng két | `#0B7468` | vế tiền đi vào ví |
| Thành công | `#5BC98E` | `#17703F` | COMPLETED, ACTIVE |
| Cảnh báo | `#E8C547` vàng | `#805800` | PENDING, REVERSED, FROZEN |
| Lỗi / nguy hiểm | `#F27D84` | `#BE323B` | FAILED, LOCKED, nút hoàn tiền/khóa |

Nợ/Có là hai sắc trung tính về cảm xúc (không phải đỏ/xanh lá "xấu/tốt"), vì ghi nợ không phải là lỗi. Hổ phách
của Nợ và vàng của Cảnh báo lệch nhau khoảng 25° sắc độ và khác vai trò: Nợ/Có chỉ xuất hiện trong ngữ cảnh bút
toán, luôn kèm chữ "Nợ"/"Có"; cảnh báo luôn kèm biểu tượng tam giác.

### Light (biến thể)

Nền `#EEF2F6` (xám xanh lạnh, không phải kem), bề mặt `#FFFFFF`, nổi `#E5EBF1`, chữ `#0E1A28` / `#475769` /
`#56677B`, nhấn `#1E66C6`, viền ô nhập `#8494A7`.

### Tương phản đã đo (công thức WCAG 2.x, trường hợp xấu nhất trên cả 3 nền)

| | chữ | chữ phụ | mờ | nhấn | Nợ | Có | OK | Cảnh báo | Lỗi | viền ô nhập |
|---|---|---|---|---|---|---|---|---|---|---|
| Dark | 12.0 | 6.74 | 4.82 | 5.72 | 6.23 | 6.60 | 7.00 | 8.59 | 5.52 | 3.41 |
| Light | 14.6 | 6.17 | 4.83 | 4.64 | 4.89 | 4.71 | 5.10 | 5.28 | 4.71 | 3.10 |

Chữ trên nút: nút chính dark (chữ `#0B1A2B` trên `#6AA6F0`) 6.96; light (trắng trên `#1E66C6`) 5.57. Nút nguy hiểm:
dark 6.94, light 5.66. Tất cả ≥ 4.5 (chữ) và ≥ 3 (viền điều khiển). Lần đo đầu, màu thành công light `#1B7A48` chỉ
đạt 4.46 nên đã đổi sang `#17703F`.

---

## 3. Typography

### Đã kiểm tra thật

Tải 4 gói từ npm registry vào thư mục tạm (không cài vào dự án), render "Hoàn tiền giao dịch thành công, người dùng
bị khóa" ở 12/14/20/32px, rồi đo chiều rộng "1111111" và "8888888" ở 20px với `tabular-nums`:

| Font | Subset vietnamese | Dấu chồng ở 12px | tnum "1111111" / "8888888" | Kết luận |
|---|---|---|---|---|
| Be Vietnam Pro (static) | có | rất tốt | **53.9 / 88.8 px** | **không có tabular figures**: chữ số không thẳng cột |
| Manrope Variable | có | đọc được, nét mảnh, giãn | 86.8 / 86.8 | số rộng, chữ nhỏ hơi nhạt |
| Onest Variable | có | tốt | 94.1 / 94.1 | số rộng nhất, bảng sẽ tốn chỗ |
| **Geist Variable** | có | tốt | **84.0 / 84.0** | số hẹp nhất mà vẫn thẳng cột |

Be Vietnam Pro là ứng viên tự nhiên (app mobile đang dùng) nhưng bị loại cho bảng tiền vì thiếu `tnum`: muốn dùng
nó thì phải thêm họ font thứ hai chỉ cho chữ số.

### Lựa chọn: một họ font, Geist Variable

- **Geist Variable** cho mọi thứ: tiêu đề, chữ, nhãn, số tiền. Một họ, phân cấp bằng cỡ và độ đậm (trục `wght`
  100–900 liên tục, nên dùng 450/550 được, không chỉ 400/600).
- **Không dùng monospace** cho mã ngắn: mã 8 ký tự hiển thị bằng Geist + `tabular-nums` (hex không có chữ O nên không
  nhầm với 0). Chỉ khối "UUID đầy đủ" (khi bấm sao chép, trong trang chi tiết) dùng `ui-monospace` của hệ thống,
  không tải thêm font.
- Lý do so với giữ font hệ thống: mọi máy hiển thị giống nhau, chữ số thẳng cột chắc chắn, dấu tiếng Việt đúng.

**Cần bạn duyệt dependency**

| Gói | Phiên bản | Giấy phép | Lý do | Kích thước |
|---|---|---|---|---|
| `@fontsource-variable/geist` | 5.3.0 | OFL-1.1 | tự host Geist, có subset vietnamese và tnum | gói 177 KB; trình duyệt chỉ tải subset cần (`unicode-range`): latin 29 KB + vietnamese 8 KB (+ latin-ext 17 KB nếu gặp ký tự như "Đ"), tổng ≤ 54 KB cho mọi độ đậm |

Không gọi CDN lúc chạy; CSP `font-src 'self'` vẫn giữ nguyên.

### Thang chữ (tỉ lệ khoảng 1.2, theo Bringhurst: ít cỡ, mỗi cỡ một vai trò)

| Token | Cỡ / dòng | Độ đậm | Dùng cho |
|---|---|---|---|
| `text-figure-xl` | 40 / 44, tracking −0.02em | 600 | con số chênh lệch của chỉ báo cân bằng (chỉ ở đây) |
| `text-title` | 26 / 32, −0.015em | 620 | tiêu đề trang |
| `text-heading` | 17 / 24 | 600 | tiêu đề panel |
| `text-figure` | 20 / 26 | 560 | số liệu nổi bật trong panel |
| `text-body` | 14 / 21 | 420 | chữ thường, ô bảng |
| `text-label` | 13 / 18 | 500 | nhãn trường, tiêu đề cột (**sentence case**, không viết hoa) |
| `text-small` | 12 / 17 | 450 | thời gian, gợi ý |

Mọi số tiền: `font-variant-numeric: tabular-nums slashed-zero` qua lớp `.figures`. Dòng chữ mô tả tối đa ~72 ký tự
(`max-w-[60ch]`).

---

## 4. Layout

**Khung**: sidebar 232px (thu gọn được còn 64px chỉ biểu tượng, nhớ trạng thái bằng `localStorage`), thanh trên
56px có tra cứu nhanh và nút đổi theme. Vùng nội dung tối đa **1320px**, lề 24px (16px dưới 640px). Dưới 1024px
sidebar thành ngăn trượt.

**Căn lề**: chữ căn trái; số tiền và số đếm căn phải; cột số tiền luôn là cột cuối hoặc kề cuối để mắt quét dọc
một mép phải. Trạng thái căn trái. Không căn giữa trừ trạng thái rỗng.

### Dashboard (≥ 1280px)

```
┌ sidebar ┬──────────────────────────────────────────────────────────────────────────────┐
│ ▣ Mock  │ [⌕ Tra cứu SĐT, mã giao dịch…   /]                          [◐ Giao diện]  │
│         ├──────────────────────────────────────────────────────────────────────────────┤
│ Bảng ĐK │ Bảng điều khiển                                    [7 ngày|30|90|Tùy chọn]   │
│ Người…  │ Số liệu lúc 16:55 22/11/2026, từ 16/11 đến 22/11                             │
│ Giao d… │                                                                              │
│ Lịch…   │ ┌ Cân bằng sổ cái ────────────────────────────────────────────────────────┐ │
│         │ │            Nợ                        ┃                      Có           │ │
│ Phí…    │ │  4.735.897.093,5 ₫  ━━━━━━━━━━━━━━━━━━━╋━━━━━━━━━━━━━━━━━━━  4.735.897.093,5 ₫│ │
│ Đối soát│ │                                      ▲                                    │ │
│ Hàng đợi│ │                         Chênh lệch 0 ₫ · ✓ Cân bằng                       │ │
│ Nhật ký │ │  Tiền người dùng 4.735.308.593,5 ₫   Phí đã thu 588.500 ₫   Đối soát gần nhất…│ │
│         │ └──────────────────────────────────────────────────────────────────────────┘ │
│         │                                                                              │
│         │ Người dùng 5.454   Ví 5.454   Đóng băng 25   Đang khóa 34   Sự kiện lỗi 85   │  ← 1 dải số liệu,
│         │ ─────────────────────────────────────────────────────────────────────────────  │    không phải 4 thẻ
│         │ ┌ Giá trị hoàn tất theo ngày ───────────────┐ ┌ Cần xử lý ──────────────────┐ │
│         │ │  ▂   ▂   ▁       █   ▃                    │ │ ✕ 85 sự kiện gửi lỗi   Mở   │ │
│         │ │ 16/11 …                         22/11    │ │ ! 34 tài khoản đang khóa Mở │ │
│         │ └────────────────────────────────────────────┘ │ ✓ Không có giao dịch treo   │ │
│         │ ┌ Theo loại và trạng thái ──────────────────┐ └─────────────────────────────┘ │
│         │ │ Loại        Trạng thái   Số lượng  Tổng tiền│ ┌ Giao dịch mới nhất ─────────┐ │
│         │ │ ⇄ Chuyển    ● Hoàn tất      1.204  930 tr ₫│ │ ⇄ 15:55  Chuyển tiền 20.000₫│ │
│         │ └────────────────────────────────────────────┘ └─────────────────────────────┘ │
└─────────┴──────────────────────────────────────────────────────────────────────────────┘
```
(Dấu "·" trong wireframe chỉ là ký hiệu phác thảo; bản thật không dùng chuỗi meta nối bằng chấm giữa, xem mục 9.)

Ở 360px thứ tự là: tiêu đề → **chỉ báo cân bằng** (hai vế xếp dọc) → "Cần xử lý" → dải số liệu (lưới 2 cột) →
biểu đồ → giao dịch mới nhất. Trạng thái quan trọng nhất luôn ở màn hình đầu tiên.

### Giao dịch (≥ 1280px)

```
┌ sidebar ┬──────────────────────────────────────────────────────────────────────────────┐
│         │ Giao dịch                                                                    │
│         │ [Loại: Tất cả ▾] [Trạng thái: Tất cả ▾] [Từ ngày – đến ngày] [Bộ lọc khác (2)]│ ← 1 hàng; ít dùng
│         │ Đang lọc: Hoàn tất ✕   Từ 100.000 ₫ ✕                       Xóa bộ lọc       │   thì gập lại
│         │ ┌────────────────────────────────────────────────────────────────────────────┐│
│         │ │ Thời điểm ▾        Loại          Trạng thái  Nguồn → Đích        Số tiền  ││ ← sticky dưới
│         │ ├────────────────────────────────────────────────────────────────────────────┤│   thanh trên
│         │ │ 15:55:11 22/11     ⇄ Chuyển tiền ● Hoàn tất   27abf63b  d0224e79   20.000 ₫ ││
│         │ │ 15:53:22 22/11     ↙ Nạp tiền    ● Hoàn tất   Hệ thống  3a19f446 1.000.000 ₫ ││
│         │ │ 10:09:40 22/11     ↗ Rút tiền    ◆ Đã hoàn    27abf63b  Hệ thống  100.000 ₫ ││
│         │ ├────────────────────────────────────────────────────────────────────────────┤│
│         │ │ 1–20 trong 19.997                                       [‹ Trước] [Sau ›]  ││
│         │ └────────────────────────────────────────────────────────────────────────────┘│
└─────────┴──────────────────────────────────────────────────────────────────────────────┘
```
- Dòng cao 44px (vùng bấm đủ lớn); cả dòng là link tới chi tiết, có focus ring khi đi bằng Tab.
- Hover: nền `--raised`. Không nhảy, không bóng.
- Cột Số tiền là cột cuối, căn phải. Mô tả chuyển vào trang chi tiết (bảng gọn hơn) và hiện ở tooltip/`title`.
- "Nguồn → Đích" ở wireframe là 2 ô mã có biểu tượng hướng giữa, không phải chữ "→" gắn vào nút.
- Dưới 640px: mỗi giao dịch là một thẻ dòng (loại + thời gian trái, số tiền phải, trạng thái dòng dưới), không cuộn ngang.

---

## 5. Hệ thống token và cách nối với Tailwind v4

```css
/* index.css */
@import "tailwindcss";
@import "@fontsource-variable/geist";

:root, [data-theme="dark"] {           /* dark là mặc định */
  --canvas: #0F1B27; --surface: #15222F; --raised: #1C2B3A;
  --line: #2A3C4F; --line-strong: #5F7590;
  --text: #E4EBF3; --text-2: #A3B3C5; --muted: #8597AC;
  --accent: #6AA6F0; --on-accent: #0B1A2B;
  --debit: #E39A62; --credit: #45C2B1;
  --ok: #5BC98E; --warn: #E8C547; --danger: #F27D84; --on-danger: #2A0C10;
  /* nền nhạt cho badge = màu ngữ nghĩa trộn vào bề mặt */
  --ok-soft: color-mix(in oklab, var(--ok) 14%, var(--surface));
  color-scheme: dark;
}
[data-theme="light"] { --canvas: #EEF2F6; /* … */ color-scheme: light; }

@theme inline {                        /* utility tham chiếu biến, nên đổi theme không cần build lại */
  --color-canvas: var(--canvas); --color-surface: var(--surface); --color-raised: var(--raised);
  --color-line: var(--line); --color-text: var(--text); --color-debit: var(--debit); /* … */
  --font-sans: "Geist Variable", system-ui, sans-serif;
  --radius-xs: 4px;   /* badge, chip mã */
  --radius-sm: 6px;   /* nút, ô nhập */
  --radius-md: 10px;  /* panel, bảng */
  --radius-lg: 14px;  /* dialog, ngăn trượt */
  --shadow-overlay: 0 16px 40px -12px rgb(3 10 18 / 0.55);  /* CHỈ cho lớp nổi: dialog, toast, popover */
  --ease-out: cubic-bezier(0.2, 0.7, 0.2, 1);
  --ease-settle: cubic-bezier(0.3, 1.25, 0.5, 1);            /* hơi vượt rồi về: chỉ cho chỉ báo cân bằng */
  --duration-fast: 120ms; --duration-base: 180ms; --duration-slow: 700ms;
}
```
- Viết trong component: `bg-surface border-line text-text-2 rounded-md`, không bao giờ `bg-white`/`text-stone-500`.
  Sau khi xong, `grep` màu Tailwind cứng phải ra 0 (trừ `transparent`/`current`).
- Chiều sâu: canvas < surface < raised (mỗi bậc sáng hơn khoảng 8–12%) + viền 1px `--line`. Panel **không có bóng**.
  Bóng chỉ cho thứ thật sự nổi lên trên trang (dialog, toast, menu, ngăn trượt).
- Khoảng cách: giữ thang 4px của Tailwind; quy ước nhịp trang `gap-6` giữa các khối, `gap-3` trong khối, panel
  `p-5`. Khoảng cách giữa section chỉ đặt ở **container cha** (`space-y-6`/`gap-6`), component không tự có margin
  ngoài, để tránh hai lớp margin cộng dồn hoặc triệt tiêu nhau.
- Thành phần dùng chung giữ trong `@layer components` (độ ưu tiên thấp hơn utility), nên `className` truyền thêm
  từ trang luôn thắng, không cần `!important`.
- Theme: `data-theme` trên `<html>`; đọc lựa chọn đã lưu trong `main.tsx` **trước** `createRoot` (CSP cấm script
  inline). Mặc định dark; không lưu gì thì không đọc `prefers-color-scheme` (brief yêu cầu dark là mặc định).

---

## 6. Nhân vật chính: chỉ báo cân bằng sổ cái

### Hình thức: bàn cân hai vế

```
 Cân bằng                                                  Đối soát lúc 02:30   Mở đối soát
            Nợ                           ┃                           Có
 4.735.897.093,5 ₫  ━━━━━━━━━━━━━━━━━━━━━╋━━━━━━━━━━━━━━━━━━━━━  4.735.897.093,5 ₫
                                         ▲
                                  Chênh lệch  0 ₫
```
- Vế Nợ mọc từ điểm tựa sang **trái**, vế Có mọc sang **phải**, cùng một thang. Bằng nhau thì hai cánh dài bằng
  nhau tuyệt đối; mắt thấy đối xứng trước khi đọc số.
- Khi **cân bằng**: hai cánh màu Nợ/Có ở độ bão hòa thấp, điểm tựa màu chữ thường, "Chênh lệch 0 ₫" cỡ thường,
  một dấu ✓ nhỏ và chữ "Cân bằng". Không khối xanh lá, không nhấp nháy. Yên.
- Khi **lệch**: viền panel chuyển `--danger`; phần thiếu ở vế ngắn hơn vẽ bằng sọc chéo màu lỗi **với độ rộng tối
  thiểu 8px** (lệch 1 ₫ trên 4,7 tỉ là 0,00000002% sẽ vô hình nếu vẽ đúng tỉ lệ); con số chênh lệch dùng
  `text-figure-xl` màu lỗi, có dấu (`Nợ lớn hơn Có 1.250 ₫`); nút "Mở đối soát" thành nút chính. Có
  `role="status"` để trình đọc màn hình đọc thay đổi.
- Tỉ lệ độ dài tính bằng BigInt trên chuỗi tiền (`money.ts` có sẵn), không `parseFloat`. Số tiền hiển thị bằng
  `formatMoney` như cũ.
- Dưới 640px: hai vế xếp dọc (Nợ trên, Có dưới), cùng mép phải; dòng chênh lệch có gạch kép phía dưới.
- Có bảng dạng chữ cho người không xem được hình (một `<dl>` ẩn trực quan nhưng đọc được).

### Dữ liệu: cần bạn chọn

API hiện **không trả tổng Nợ và tổng Có**. Dashboard chỉ có `sumOfAllWallets` (= ΣCó − ΣNợ), `totalUserBalance`,
`systemCashBalance`, `systemFeeBalance`. `ReconciliationService` có tính ΣNợ/ΣCó nhưng chỉ trả về khi lệch (trong
issue `SYSTEM_UNBALANCED`).

- **Phương án A (chỉ giao diện, đúng phạm vi brief)**: bàn cân hai vế "Tiền đang giữ" (ví người dùng + SYSTEM_FEE)
  và "Nguồn đối ứng" (|SYSTEM_CASH|). Đây là cùng phương trình `tổng mọi ví = 0` viết thành hai vế, đúng về toán,
  nhưng **không phải** ΣNợ/ΣCó, nên nhãn phải ghi đúng như vậy, không ghi "Nợ"/"Có".
- **Phương án B (khuyến nghị, cần sửa backend nhỏ)**: thêm 2 trường chỉ đọc `totalDebit`, `totalCredit` vào
  `AdminStats` và `ReconciliationReport` (một câu `SUM` trong cùng snapshot REPEATABLE READ đang có), cập nhật
  `types.ts`, `docs/openapi.json` và test hợp đồng. Khi đó bàn cân là Nợ/Có thật. Việc này vượt "chỉ giao diện" nên
  chỉ làm khi bạn đồng ý, và sẽ là một commit riêng trước phần UI.

---

## 7. Chuyển động

**Một chuỗi duy nhất khi vào Dashboard** (một lần mỗi lần mở trang, không lặp khi đổi khoảng ngày):
1. 0–600ms: hai cánh bàn cân cùng mọc từ điểm tựa ra (`transform: scaleX`, `--ease-settle`: hơi vượt rồi về).
2. 450–700ms: dòng "Chênh lệch 0 ₫ / Cân bằng" hiện lên (opacity). Khi lệch thì vế thiếu dừng sớm và phần sọc hiện ra.

**Phản hồi cho hành động** (120–180ms, `--ease-out`):
- Dialog: nền mờ fade, hộp scale 0.98 → 1. Dùng `<dialog>` gốc + `showModal()`: khóa focus, Esc, `inert` phần còn lại
  đều do trình duyệt lo. Esc bị chặn khi đang gửi. Đóng thì trả focus về nút đã mở.
- Toast: trượt lên 8px + fade; tự ẩn sau 5s (lỗi thì không tự ẩn).
- Mở rộng (bộ lọc khác, dòng chi tiết): `grid-template-rows: 0fr → 1fr`.
- Skeleton: nhịp opacity chậm 1.6s, đúng khung nội dung thật.
- Thanh "đang tải lại" mảnh 2px dưới thanh trên khi refetch (thay cho làm mờ cả trang).

**Không làm**: fade-up từng section, hover nâng thẻ, số đếm chạy từ 0, parallax, shimmer gradient.
`prefers-reduced-motion: reduce`: bàn cân hiện ngay ở trạng thái cuối, mọi transition còn ≤ 1ms (giữ quy tắc đang có).

---

## 8. Nguyên tắc và những thứ cố ý không làm

**Nguyên tắc**
1. Một điểm nhấn duy nhất là bàn cân. Mọi thứ khác yên lặng: một màu nhấn, không bóng dưới panel, không gradient.
2. Màu trạng thái chỉ cho trạng thái; Nợ/Có chỉ cho bút toán. Không tô màu số tiền thường.
3. Mọi trạng thái có chữ + biểu tượng riêng hình dạng (✓ tròn, ✕, ◆, △, ⏸, 🔒 vẽ SVG), không chỉ dựa vào màu.
4. Dòng tổng dùng gạch đơn phía trên, tổng cuối có gạch kép phía dưới (quy ước kế toán).
5. Hành động nguy hiểm: nút viền màu lỗi (không phải khối đỏ) ở trang; nút khối đỏ **chỉ** trong dialog xác nhận,
   mang đúng động từ ("Hoàn tiền", "Khóa tài khoản"); toast dùng lại đúng động từ ("Đã hoàn tiền giao dịch 0a0123b9").
   Dialog nêu hệ quả cụ thể: "Hoàn tiền tạo một bút toán đảo cho 20.000 ₫. Không thể thu hồi."
6. Lỗi nói chuyện gì xảy ra + làm gì tiếp ("Không kết nối được máy chủ API. Kiểm tra backend đang chạy rồi thử lại.").
   Trạng thái rỗng có hành động kế tiếp ("Không có giao dịch khớp bộ lọc." + nút "Xóa bộ lọc").

**Cố ý không làm**
- Không thư viện UI, animation hay biểu đồ mới (chỉ xin thêm 1 gói font).
- Không đổi luồng dữ liệu: `apiClient.ts`, `money.ts`, `types.ts`, `features/*/api.ts`, các hook và routing giữ nguyên.
  (Trừ khi bạn chọn phương án B ở mục 6.)
- Không serif, không nền kem, không đồng thau, không viết hoa nhãn, không chuỗi meta chấm giữa, không mũi tên gắn
  vào nút/link, không số thứ tự trang trí.
- Không glassmorphism / `backdrop-blur` trên thanh trên.
- Không "theo hệ thống" tự động cho theme (brief: mặc định dark); có nút đổi rõ ràng.

---

## 9. Tự phản biện so với mẫu "giao diện AI mặc định"

| Mẫu mặc định | Bản nháp đầu của tôi có không | Đã sửa thế nào |
|---|---|---|
| Nền kem + serif tương phản cao | Giao diện **hiện tại** đúng là vậy | Bỏ hẳn: nền xanh biển, một họ sans. |
| Nền gần đen + 1 màu neon | Bản nháp đầu dùng `#0B121A` (gần đen pha xanh) | Nâng lên `#0F1B27`, xanh rõ ràng; màu nhấn thép `#6AA6F0` độ bão hòa vừa, không neon. |
| Lưới thẻ bo tròn giống nhau + cùng bóng | Dashboard hiện có 4 thẻ y hệt; bản nháp đầu giữ lưới 4 thẻ | Đổi thành **một dải số liệu** phẳng (chia bằng vạch dọc), bàn cân là khối duy nhất nổi bật; panel không bóng; bo góc 4/6/10/14 theo cấp. |
| Nhãn VIẾT HOA giãn chữ trên mọi tiêu đề | Hiện có 30 chỗ; bản nháp đầu giữ kiểu này cho tiêu đề cột bảng | Bỏ toàn bộ, kể cả tiêu đề cột: sentence case 13px độ đậm 500 màu `--text-2`. Bỏ "eyebrow" trên tiêu đề trang (breadcrumb chỉ hiện ở trang chi tiết, vì nó thật sự là đường dẫn). |
| Chuỗi meta nối bằng " · " | Hiện có 20 chỗ; bản nháp wireframe cũng dùng | Thay bằng câu hoàn chỉnh ("Số liệu lúc 16:55, từ 16/11 đến 22/11") hoặc `<dl>` nhãn/giá trị tách cột. |
| Nhãn "TỪ — mảnh" | Có: "NỢ - DEBIT" | Chỉ "Nợ" và "Có" (tiếng Việt); thuật ngữ tiếng Anh nằm trong `title`/tooltip cho người học. |
| "→" gắn vào nút/link | Panel sức khỏe hiện gắn mũi tên mọi dòng | Bỏ; dòng cần xử lý có nút chữ "Mở"/"Xem", dòng ổn thì không có nút. Biểu tượng hướng tiền giữa nguồn/đích là dữ liệu, không phải trang trí nên giữ. |
| Monospace cho nhãn dữ liệu nhỏ | Hiện dùng cho mã ngắn và SYSTEM_CASH | Mã ngắn dùng Geist + tnum; tên ví hệ thống dùng chữ thường "Quỹ tiền mặt hệ thống"/"Quỹ phí". Mono chỉ còn ở UUID đầy đủ. |
| Gradient trang trí | Không | Giữ không. Hình minh họa chữ T ở trang đăng nhập cũng bỏ (xem dưới). |
| Số 01/02/03 | Đối soát dùng (a)…(f) | Giữ (a)…(f) vì đó là tên thật của 6 kiểm tra trong `ReconciliationService` và tài liệu; không thêm số ở đâu khác. |

**"Bỏ bớt một món phụ kiện"** (dự kiến, sẽ xác nhận lại khi soi ảnh): bỏ khối minh họa bút toán chữ T trang trí ở
nửa trái trang Đăng nhập; trang đăng nhập chỉ còn tên sản phẩm, form, và một dòng cho biết đây là khu vực quản trị.

---

## 10. Triển khai (sau khi duyệt)

Nhánh `ui/redesign`, mỗi bước một commit:

1. (Chỉ khi chọn B) backend: `totalDebit`/`totalCredit` + test + contract.
2. Token, font, nền, theme dark/light, nút đổi theme.
3. Thành phần dùng chung: Button, Input/Select, Badge, Panel, Table (sticky header, dạng thẻ < 640px), ConfirmDialog
   (`<dialog>`), Toast, Skeleton, EmptyState, ErrorState.
4. Khung: sidebar thu gọn được, thanh trên, vùng nội dung.
5. Trang theo thứ tự brief: Đăng nhập, Dashboard (bàn cân), Giao dịch, Chi tiết giao dịch, Người dùng, Đối soát.
6. **6 trang còn lại** (chi tiết người dùng/ví, lịch, phí & hạn mức, hàng đợi, nhật ký): bắt buộc phải chuyển sang
   token, vì dark là mặc định mà các trang này đang cứng `bg-white`/`stone-*` sẽ vỡ giao diện. Chỉ đổi lớp màu và
   dùng thành phần chung, không bố cục lại.

Kiểm tra mỗi bước: `npm run lint`, `npm run build`; cuối cùng soi ảnh 1440/768/360px × dark/light; `git diff --stat`
để chứng minh không đụng `lib/apiClient.ts`, `lib/types.ts`, `features/*/api.ts`, routing. admin-web không có test
tự động (đã ghi trong `docs/project-status.md`).

---

## 11. Khác biệt khi triển khai

- Phương án B: `AdminStats.ledger{totalDebit,totalCredit}` và `ReconciliationReport.totalDebit/totalCredit` (commit riêng, test + contract).
- Dashboard: dải số liệu 6 ô (thêm "Giao dịch hoàn tất"), panel "Cần xử lý" chỉ liệt kê việc thật sự cần làm.
- Trang Giao dịch: cột "Nguồn, đích" chỉ hiện từ 1024px để cột Số tiền luôn thấy ở 768px; dưới 640px là dạng thẻ.
- "Bỏ bớt phụ kiện": gỡ khối minh họa chữ T ở trang đăng nhập và avatar chữ cái đầu trong bảng Người dùng.
- Kiểm tra: soi ảnh 1440px (dark/light), 768px (light), 360px (dark), kể cả trạng thái lệch giả lập bằng cách sửa response trong trình duyệt.
