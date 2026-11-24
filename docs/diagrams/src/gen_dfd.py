"""Data flow diagrams (DFD) of Mock E-Wallet, generated from ONE model.

Every data flow is declared once, at the most detailed level (level 2 for processes 3.0 and 5.0,
level 1 for the others). Level 1 is derived by folding sub-processes into their parent and level 0 by
folding every process into the system, so the levels are balanced by construction; check() verifies it
anyway and balance_tables() prints the proof used in 03-dfd.md.

Notation (Gane & Sarson): external entity = shaded box; process = rounded box with its number on top;
data store = box open on the right with its id (D1...). Planned parts are dashed.

Usage (from docs/diagrams):  python3 src/gen_dfd.py  then  dot -Tsvg src/03-dfd-*.dot
"""
import html
import os
from collections import OrderedDict, defaultdict

ROOT = os.path.dirname(os.path.abspath(__file__))

EXTERNALS = OrderedDict([
    ('U', 'Người dùng\n(app Flutter)'),
    ('M', 'Merchant\n(gọi API webhook)'),
    ('MS', 'Hệ thống của merchant\n(nhận webhook)'),
    ('A', 'Quản trị viên\n(admin-web)'),
    ('SMS', 'Nhà cung cấp SMS/Push\n(dự kiến)'),
])
PLANNED = {'SMS'}

STORES = OrderedDict([
    ('D1', 'users'), ('D2', 'wallets'), ('D3', 'transactions'), ('D4', 'ledger_entries'),
    ('D5', 'idempotency_keys'), ('D6', 'scheduled_transfers'), ('D7', 'fee_rules'), ('D8', 'limit_rules'),
    ('D9', 'webhook_endpoints'), ('D10', 'outbox_events'), ('D11', 'processed_events'),
    ('D12', 'refresh_tokens'), ('D13', 'admin_audit_log'),
    ('D14', 'Redis: bộ đếm, OTP băm'), ('D15', 'RabbitMQ: hàng đợi sự kiện'),
])

PROCESSES = OrderedDict([
    ('1', 'Quản lý tài khoản\nvà phiên đăng nhập'),
    ('2', 'Tra cứu ví\nvà giao dịch'),
    ('3', 'Xử lý giao dịch tiền'),
    ('3.1', 'Xác thực người yêu cầu\n(PIN, OTP, quyền ADMIN)'),
    ('3.2', 'Kiểm tra\nidempotency'),
    ('3.3', 'Xác định ví\nvà tính phí'),
    ('3.4', 'Khóa ví, kiểm tra\nsố dư và hạn mức'),
    ('3.5', 'Ghi giao dịch\nvà bút toán kép'),
    ('3.6', 'Ghi sự kiện\noutbox'),
    ('3.7', 'Lưu kết quả\nvà phản hồi'),
    ('4', 'Lịch chuyển tiền'),
    ('5', 'Thông báo và webhook'),
    ('5.1', 'Chuyển tiếp outbox\nsang RabbitMQ'),
    ('5.2', 'Xử lý thông báo\n(consumer)'),
    ('5.3', 'Gửi webhook\ncó chữ ký'),
    ('5.4', 'Quản lý endpoint\nwebhook'),
    ('6', 'Quản trị và đối soát'),
])
LEVEL1 = ['1', '2', '3', '4', '5', '6']


def parent(p):
    return p.split('.')[0] if p in PROCESSES else p


# (source, target, data). Sources/targets: external ids, store ids or process ids (leaf level).
FLOWS = [
    # 1.0 Account and session
    ('U', '1', 'thông tin đăng ký'),
    ('U', '1', 'SĐT, mật khẩu'),
    ('U', '1', 'refresh token'),
    ('U', '1', 'PIN mới'),
    ('U', '1', 'yêu cầu OTP'),
    ('1', 'U', 'access token, refresh token'),
    ('1', 'U', 'kết quả đăng ký'),
    ('M', '1', 'SĐT, mật khẩu'),
    ('1', 'M', 'access token, refresh token'),
    ('A', '1', 'SĐT, mật khẩu'),
    ('1', 'A', 'access token, refresh token'),
    ('1', 'SMS', 'mã OTP (hiện ghi log)'),
    ('1', 'D1', 'người dùng mới, PIN băm'),
    ('D1', '1', 'mật khẩu băm, role, trạng thái'),
    ('1', 'D2', 'ví mới'),
    ('1', 'D12', 'refresh token băm, thu hồi'),
    ('D12', '1', 'refresh token đã lưu'),
    ('1', 'D14', 'lần đăng nhập sai, OTP băm'),
    ('D14', '1', 'số lần sai, hạn khóa'),
    # 2.0 Wallet queries
    ('U', '2', 'yêu cầu xem số dư, lịch sử'),
    ('U', '2', 'yêu cầu tạo / xác minh QR'),
    ('U', '2', 'số tiền cần báo giá phí'),
    ('2', 'U', 'số dư, lịch sử, chi tiết giao dịch'),
    ('2', 'U', 'QR đã ký, kết quả xác minh'),
    ('2', 'U', 'phí dự kiến'),
    ('D2', '2', 'số dư, trạng thái ví'),
    ('D3', '2', 'giao dịch'),
    ('D1', '2', 'SĐT (đối tác được che)'),
    ('D7', '2', 'luật phí'),
    # 3.0 Money transactions (level 2)
    ('U', '3.1', 'yêu cầu nạp / rút / chuyển\n(số tiền, SĐT nhận, PIN, OTP, khóa)'),
    ('A', '3.1', 'yêu cầu hoàn tiền\n(lý do, khóa)'),
    ('D1', '3.1', 'PIN băm, role, trạng thái'),
    ('3.1', 'D14', 'lần thử PIN, OTP đã dùng'),
    ('D14', '3.1', 'số lần thử, OTP băm'),
    ('3.1', 'U', 'từ chối: sai PIN, cần OTP'),
    ('3.1', '3.2', 'yêu cầu đã xác thực'),
    ('4', '3.2', 'lệnh chuyển đến hạn'),
    ('3.2', 'D5', 'khóa + hash nội dung'),
    ('D5', '3.2', 'kết quả đã lưu'),
    ('3.2', 'U', 'kết quả lưu sẵn (replay)'),
    ('3.2', '3.3', 'yêu cầu mới'),
    ('D1', '3.3', 'người nhận theo SĐT'),
    ('D2', '3.3', 'mã ví nguồn, đích'),
    ('D7', '3.3', 'luật phí'),
    ('3.3', 'U', 'từ chối: phí đã đổi'),
    ('3.3', '3.4', 'yêu cầu + phí'),
    ('D2', '3.4', 'số dư, trạng thái\n(đã khóa)'),
    ('D3', '3.4', 'giao dịch gốc (khóa),\nlượng đã dùng'),
    ('D8', '3.4', 'luật hạn mức'),
    ('3.4', 'U', 'từ chối: không đủ tiền,\nvượt hạn mức'),
    ('3.4', '3.5', 'giao dịch hợp lệ'),
    ('D4', '3.5', 'bút toán gốc'),
    ('3.5', 'D3', 'giao dịch COMPLETED,\ngốc → REVERSED'),
    ('3.5', 'D4', '2–3 dòng bút toán'),
    ('3.5', 'D2', 'số dư mới'),
    ('3.5', 'D13', 'nhật ký hoàn tiền'),
    ('3.5', '3.6', 'giao dịch đã ghi'),
    ('D9', '3.6', 'endpoint đang bật'),
    ('D1', '3.6', 'chủ endpoint còn MERCHANT'),
    ('3.6', 'D10', 'sự kiện RABBITMQ, WEBHOOK'),
    ('3.6', '3.7', 'kết quả'),
    ('3.7', 'D5', 'kết quả (COMPLETED)'),
    ('3.7', 'U', 'kết quả giao dịch'),
    ('3.7', 'A', 'kết quả hoàn tiền'),
    ('3.7', '4', 'kết quả lần chạy'),
    # 4.0 Scheduled transfers
    ('U', '4', 'yêu cầu tạo / tạm dừng /\ntiếp tục / hủy lịch'),
    ('4', 'U', 'thông tin lịch'),
    ('D1', '4', 'PIN băm, người nhận'),
    ('4', 'D14', 'lần thử PIN, OTP đã dùng'),
    ('D14', '4', 'số lần thử, OTP băm'),
    ('D2', '4', 'mã ví nguồn, đích'),
    ('4', 'D5', 'khóa, kết quả'),
    ('D5', '4', 'kết quả đã lưu'),
    ('4', 'D6', 'lịch, lần chạy kế tiếp'),
    ('D6', '4', 'lịch đến hạn'),
    # 5.0 Notifications and webhooks (level 2)
    ('D10', '5.1', 'sự kiện RABBITMQ chờ gửi'),
    ('5.1', 'D15', 'message sự kiện'),
    ('5.1', 'D10', 'PUBLISHED / lỗi,\nlần thử kế'),
    ('D15', '5.2', 'message sự kiện'),
    ('D11', '5.2', 'dấu đã xử lý'),
    ('5.2', 'D11', 'dấu mới'),
    ('5.2', 'SMS', 'thông báo giao dịch\n(hiện ghi log)'),
    ('D10', '5.3', 'sự kiện WEBHOOK đến hạn'),
    ('D9', '5.3', 'URL, secret mã hóa'),
    ('D1', '5.3', 'chủ còn MERCHANT'),
    ('5.3', 'MS', 'sự kiện ký HMAC'),
    ('MS', '5.3', 'phản hồi HTTP'),
    ('5.3', 'D10', 'kết quả gửi, lần thử kế'),
    ('5.3', 'D9', 'số lần lỗi, tự tắt'),
    ('M', '5.4', 'URL, yêu cầu xoay secret /\nbật lại / xóa (khóa)'),
    ('5.4', 'M', 'secret (một lần),\ndanh sách endpoint'),
    ('D1', '5.4', 'role MERCHANT'),
    ('5.4', 'D9', 'endpoint, secret mã hóa'),
    ('D9', '5.4', 'endpoint'),
    ('5.4', 'D5', 'khóa, kết quả'),
    ('D5', '5.4', 'kết quả đã lưu'),
    ('5.4', 'D10', 'xóa sự kiện chờ\ncủa endpoint bị xóa'),
    # 6.0 Administration and reconciliation
    ('A', '6', 'lệnh quản trị + lý do\n(khóa, vai trò, đóng băng, luật,\nhủy lịch, gửi lại sự kiện)'),
    ('A', '6', 'yêu cầu tra cứu,\nthống kê, đối soát'),
    ('6', 'A', 'danh sách, thống kê,\nbáo cáo đối soát, nhật ký'),
    ('D1', '6', 'người dùng'),
    ('6', 'D1', 'trạng thái, vai trò'),
    ('D2', '6', 'ví, số dư'),
    ('6', 'D2', 'trạng thái ví'),
    ('D3', '6', 'giao dịch'),
    ('D4', '6', 'bút toán, tổng Nợ / Có'),
    ('D6', '6', 'lịch'),
    ('6', 'D6', 'lịch bị hủy'),
    ('D7', '6', 'luật phí'),
    ('6', 'D7', 'luật phí mới / sửa'),
    ('D8', '6', 'luật hạn mức'),
    ('6', 'D8', 'luật hạn mức mới / sửa'),
    ('D10', '6', 'sự kiện outbox'),
    ('6', 'D10', 'FAILED → PENDING'),
    ('6', 'D12', 'thu hồi token khi khóa'),
    ('6', 'D13', 'nhật ký thao tác'),
    ('D13', '6', 'nhật ký'),
    ('6', 'D5', 'khóa, kết quả'),
    ('D5', '6', 'kết quả đã lưu'),
]


def kind(n):
    if n in EXTERNALS:
        return 'external'
    if n in STORES:
        return 'store'
    return 'process'


# ---------------------------------------------------------------- levels

def fold(flows, mapping):
    """Maps every endpoint through `mapping`, drops flows that became internal, removes duplicates."""
    out = []
    for s, t, d in flows:
        s2, t2 = mapping(s), mapping(t)
        if s2 is None or t2 is None or s2 == t2:
            continue
        if (s2, t2, d) not in out:
            out.append((s2, t2, d))
    return out


def level1():
    return fold(FLOWS, lambda n: parent(n) if kind(n) == 'process' else n)


def level0():
    def m(n):
        k = kind(n)
        return '0' if k == 'process' else (None if k == 'store' else n)
    return fold(FLOWS, m)


def level2(p):
    """Flows touching a child of p; other processes appear as level-1 processes."""
    out = []
    for s, t, d in FLOWS:
        if parent(s) == p and s != p or parent(t) == p and t != p:
            s2 = s if parent(s) == p or kind(s) != 'process' else parent(s)
            t2 = t if parent(t) == p or kind(t) != 'process' else parent(t)
            if (s2, t2, d) not in out:
                out.append((s2, t2, d))
    return out


# ---------------------------------------------------------------- checks

def check():
    problems = []
    for s, t, d in FLOWS:
        if kind(s) != 'process' and kind(t) != 'process':
            problems.append(f'flow without a process: {s} -> {t} ({d})')
    for name, flows in [('mức 1', level1())] + [(f'mức 2 của {p}.0', level2(p)) for p in ('3', '5')]:
        procs = {n for f in flows for n in f[:2] if kind(n) == 'process'}
        for p in procs:
            if name.startswith('mức 2') and parent(p) == p:
                continue  # neighbour processes are drawn only for context
            ins = [f for f in flows if f[1] == p]
            outs = [f for f in flows if f[0] == p]
            if not ins or not outs:
                problems.append(f'{name}: process {p} has {len(ins)} inputs and {len(outs)} outputs')
    for p in ('3', '5'):
        l1 = {(s, t, d) for s, t, d in level1() if p in (s, t)}
        l2 = {(parent(s) if parent(s) == p else s, parent(t) if parent(t) == p else t, d)
              for s, t, d in level2(p) if not (parent(s) == p and parent(t) == p)}
        if l1 != l2:
            problems.append(f'{p}.0 not balanced: only level 1 {l1 - l2}, only level 2 {l2 - l1}')
    l0 = {(s, t, d) for s, t, d in level0()}
    l1x = {('0' if kind(s) == 'process' else s, '0' if kind(t) == 'process' else t, d)
           for s, t, d in level1() if 'external' in (kind(s), kind(t))}
    if l0 != l1x:
        problems.append(f'level 0/1 not balanced: {l0 ^ l1x}')
    return problems


def label(n):
    if n == '0':
        return '0'
    if kind(n) == 'process':
        return n + ('.0' if '.' not in n else '')
    if kind(n) == 'store':
        return f'{n} {STORES[n]}'
    return EXTERNALS[n].split('\n')[0]


def balance_tables():
    lines = ['### Mức 0 ↔ mức 1', '',
             '| Luồng ở mức 0 | Chiều | Tác nhân | Tiến trình mức 1 xử lý |', '|---|---|---|---|']
    l1 = level1()
    for s, t, d in level0():
        ext = s if s != '0' else t
        direction = 'vào' if t == '0' else 'ra'
        owners = sorted({label(a if a != ext else b) for a, b, dd in l1 if dd == d and ext in (a, b)
                         and (a == ext) == (direction == 'vào')})
        lines.append(f'| {d.replace(chr(10), " ")} | {direction} | {label(ext)} | {", ".join(owners)} |')
    for p in ('3', '5'):
        lines += ['', f'### Mức 1 ↔ mức 2 của tiến trình {p}.0', '',
                  f'| Luồng của {p}.0 ở mức 1 | Chiều | Nối với | Tiến trình con xử lý |', '|---|---|---|---|']
        l2 = level2(p)
        for s, t, d in [f for f in l1 if p in f[:2]]:
            other = t if s == p else s
            direction = 'ra' if s == p else 'vào'
            subs = sorted({label(a if parent(a) == p else b) for a, b, dd in l2 if dd == d and other in (a, b)})
            lines.append(f'| {d.replace(chr(10), " ")} | {direction} | {label(other)} | {", ".join(subs)} |')
        internal = [f for f in l2 if parent(f[0]) == p and parent(f[1]) == p]
        lines += ['', f'Luồng nội bộ giữa các tiến trình con của {p}.0 (không xuất hiện ở mức 1): '
                  + '; '.join(f'{label(s)} → {label(t)}: {d.replace(chr(10), " ")}' for s, t, d in internal) + '.']
    return '\n'.join(lines)


# ---------------------------------------------------------------- rendering

def node(n, neighbour=False):
    if kind(n) == 'external':
        style = 'filled,dashed' if n in PLANNED else 'filled'
        return (f'  "{n}" [shape=box, style="{style}", fillcolor="#E8EDF3", penwidth=1.6, fontsize=11, '
                f'label="{EXTERNALS[n]}"];')
    if kind(n) == 'store':
        return (f'  "{n}" [shape=plain, label=<<TABLE BORDER="0" CELLBORDER="1" CELLSPACING="0" CELLPADDING="5">'
                f'<TR><TD SIDES="LTB" BGCOLOR="#F3F4F6"><B>{n}</B></TD><TD SIDES="TB">{html.escape(STORES[n])}</TD></TR></TABLE>>];')
    if n == '0':
        title, text = '0', 'Hệ thống ví điện tử\nMock E-Wallet'
    else:
        title, text = label(n), PROCESSES[n]
    fill = ' BGCOLOR="#F3F4F6"' if neighbour else ''
    body = '<BR/>'.join(html.escape(x) for x in text.split('\n'))
    return (f'  "{n}" [shape=plain, label=<<TABLE STYLE="ROUNDED" BORDER="1" CELLBORDER="0" CELLSPACING="0" CELLPADDING="6"{fill}>'
            f'<TR><TD BORDER="1" SIDES="B"><B>{title}</B></TD></TR><TR><TD>{body}</TD></TR></TABLE>>];')


def dot(title, flows, neighbours=(), rankdir='LR'):
    """splines=polyline: every flow is made of straight segments (never curved). Orthogonal routing
    (splines=ortho) is used for the other diagrams, but Graphviz cannot place edge labels on orthogonal
    edges without overlaps, and a DFD is unreadable without its data labels."""
    out = ['digraph DFD {',
           f'  graph [splines=polyline, rankdir={rankdir}, nodesep=0.5, ranksep=1.1, pad=0.3, fontname="DejaVu Sans",',
           f'         fontsize=14, labelloc=t, label=<<B>{html.escape(title)}</B>>];',
           '  node [fontname="DejaVu Sans", fontsize=11];',
           '  edge [color="#222222", arrowsize=0.8, fontname="DejaVu Sans", fontsize=9];']
    nodes = []
    for s, t, _ in flows:
        for n in (s, t):
            if n not in nodes:
                nodes.append(n)
    for n in nodes:
        out.append(node(n, neighbour=n in neighbours))
    # One arrow per (source, target): several data items on it, one per line.
    grouped = OrderedDict()
    for s, t, d in flows:
        grouped.setdefault((s, t), []).append(d)
    for (s, t), items in grouped.items():
        text = '\\n'.join(x.replace('\n', '\\n') for x in items)
        style = ', style=dashed' if s in PLANNED or t in PLANNED else ''
        out.append(f'  "{s}" -> "{t}" [label="{text}"{style}];')
    out.append('}')
    return '\n'.join(out) + '\n'


def write(name, text):
    with open(os.path.join(ROOT, name + '.dot'), 'w', encoding='utf-8') as f:
        f.write(text)
    print('wrote', name + '.dot')


if __name__ == '__main__':
    problems = check()
    print('checks:', 'OK' if not problems else problems)
    l1 = level1()
    write('03-dfd-0', dot('Mức 0: sơ đồ ngữ cảnh', level0()))
    pages = [('03-dfd-1a', 'Mức 1 (trang 1/3): tiến trình 1.0 và 2.0', {'1', '2'}),
             ('03-dfd-1b', 'Mức 1 (trang 2/3): tiến trình 3.0 và 4.0', {'3', '4'}),
             ('03-dfd-1c', 'Mức 1 (trang 3/3): tiến trình 5.0 và 6.0', {'5', '6'})]
    for name, title, procs in pages:
        flows = [f for f in l1 if f[0] in procs or f[1] in procs]
        write(name, dot(title, flows, neighbours={n for f in flows for n in f[:2]
                                                  if kind(n) == 'process' and n not in procs}))
    write('03-dfd-2-3', dot('Mức 2: phân rã tiến trình 3.0 Xử lý giao dịch tiền', level2('3'), neighbours={'4'}, rankdir='TB'))
    write('03-dfd-2-5', dot('Mức 2: phân rã tiến trình 5.0 Thông báo và webhook', level2('5')))
    with open(os.path.join(ROOT, 'dfd-balance.md'), 'w', encoding='utf-8') as f:
        f.write(balance_tables() + '\n')
    print('wrote dfd-balance.md')
