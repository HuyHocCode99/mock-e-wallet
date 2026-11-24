"""Generates the Chen-style ERDs (src/01-erd-*.dot) from the Flyway migrations.

Columns, primary keys and foreign keys are read from src/main/resources/db/migration/V*.sql, so the
diagram cannot drift from the schema. Only the relationship verbs and cardinalities below are written
by hand. Render with Graphviz:  dot -Tsvg src/01-erd-core.dot -o img/01-erd-core.svg

Usage (from docs/diagrams):  python3 src/gen_erd.py
"""
import glob
import html
import os
import re

ROOT = os.path.dirname(os.path.abspath(__file__))
MIGRATIONS = os.path.join(ROOT, '../../../src/main/resources/db/migration/V*.sql')
SKIP = {'created_at', 'updated_at'}

# Crow's foot ends: the symbol next to the entity is the maximum, the outer one the minimum.
CARD = {'1': 'teetee', '0..1': 'teeodot', '0..N': 'crowodot', '1..N': 'crowtee'}


def read_schema():
    sql = re.sub(r'--[^\n]*', '', ''.join(open(f, encoding='utf-8').read() for f in sorted(glob.glob(MIGRATIONS))))
    tables = {}
    for m in re.finditer(r'CREATE TABLE (\w+) \((.*?)\n\);', sql, re.S):
        body = m.group(2)
        cols = [c.group(1) for c in re.finditer(
            r'^\s*([a-z_]+)\s+(?:UUID|VARCHAR|CHAR|NUMERIC|TIMESTAMPTZ|BIGINT|INT|SMALLINT|JSONB|TEXT|BOOLEAN)', body, re.M)]
        pk = [c.group(1) for c in re.finditer(r'^\s*([a-z_]+)\s+UUID\s+PRIMARY KEY', body, re.M)]
        pk_pair = re.search(r'PRIMARY KEY \(([^)]*)\)', body)
        if pk_pair:
            pk = [x.strip() for x in pk_pair.group(1).split(',')]
        fk = set()
        for f in re.finditer(r'FOREIGN KEY \(([^)]*)\)', body):
            fk.update(x.strip() for x in f.group(1).split(','))
        tables[m.group(1)] = {'cols': cols, 'pk': pk, 'fk': fk, 'added': {}}
    for m in re.finditer(r'ALTER TABLE (\w+)(.*?);', sql, re.S):
        for c in re.findall(r'ADD COLUMN (\w+)', m.group(2)):
            tables[m.group(1)]['cols'].append(c)
    return tables


def entity(name, t, version=None, stub=None):
    title = f'<B>{name}</B>' + (f' <FONT POINT-SIZE="9">({version})</FONT>' if version else '')
    if stub:
        rows = f'<U>id</U><BR/><FONT POINT-SIZE="9">{html.escape(stub)}</FONT>'
    else:
        lines = []
        for c in t['cols']:
            if c in SKIP:
                continue
            text = html.escape(c)
            if c in t['pk']:
                text = f'<U>{text}</U>'
            if c in t['fk']:
                text += ' (FK)'
            lines.append(text)
        rows = '<BR ALIGN="LEFT"/>'.join(lines) + '<BR ALIGN="LEFT"/>'
    return (f'  {name} [shape=plain, label=<<TABLE BORDER="1" CELLBORDER="0" CELLSPACING="0" CELLPADDING="5">'
            f'<TR><TD BGCOLOR="#E8EDF3" BORDER="1" SIDES="B">{title}</TD></TR>'
            f'<TR><TD ALIGN="LEFT" BALIGN="LEFT">{rows}</TD></TR></TABLE>>];')


def diagram(title, entities, rels, notes=()):
    out = ['digraph ERD {',
           '  graph [splines=ortho, rankdir=LR, nodesep=0.45, ranksep=0.55, pad=0.3, fontname="DejaVu Sans", fontsize=14,',
           f'         labelloc=t, label=<<B>{html.escape(title)}</B>>];',
           '  node [fontname="DejaVu Sans", fontsize=11];',
           '  edge [color="#222222", arrowsize=1.1];']
    schema = read_schema()
    for e in entities:
        name, opts = (e, {}) if isinstance(e, str) else e
        out.append(entity(name, schema[name], **opts))
    for i, (a, ca, verb, b, cb, *style) in enumerate(rels, 1):
        logical = 'logical' in style
        r = f'r{i}'
        out.append(f'  {r} [shape=diamond, label="{verb}", fontsize=10, margin="0.02,0.02"'
                   + (', style=dotted' if logical else '') + '];')
        es = ', style=dotted' if logical else ''
        out.append(f'  {a} -> {r} [dir=back, arrowtail={CARD[ca]}{es}];')
        out.append(f'  {r} -> {b} [dir=forward, arrowhead={CARD[cb]}{es}];')
    for target, text in notes:
        out.append(f'  note_{target} [shape=note, style=filled, fillcolor="#FFFBEA", color="#B8A24A", fontsize=10, label="{text}"];')
        out.append(f'  note_{target} -> {target} [style=dashed, arrowhead=none, color="#B8A24A"];')
    out.append('}')
    return '\n'.join(out) + '\n'


CORE = diagram(
    '1.1 ERD lõi tiền tệ',
    ['users', 'wallets', 'transactions', 'ledger_entries', 'idempotency_keys', 'scheduled_transfers'],
    [
        ('users', '0..1', 'sở hữu', 'wallets', '0..N'),
        ('users', '1', 'khởi tạo', 'transactions', '0..N'),
        ('wallets', '0..1', 'bị trừ tiền\\n(nguồn)', 'transactions', '0..N'),
        ('wallets', '0..1', 'được cộng tiền\\n(đích)', 'transactions', '0..N'),
        ('transactions', '1', 'gồm', 'ledger_entries', '1..N'),
        ('wallets', '1', 'ghi sổ', 'ledger_entries', '0..N'),
        ('transactions', '0..1', 'hoàn cho', 'transactions', '0..1'),
        ('users', '1', 'gửi', 'idempotency_keys', '0..N'),
        ('transactions', '0..1', 'lưu kết quả', 'idempotency_keys', '0..N'),
        ('users', '1', 'lập', 'scheduled_transfers', '0..N'),
        ('wallets', '1', 'nguồn / đích', 'scheduled_transfers', '0..N'),
        ('scheduled_transfers', '0..1', 'sinh ra', 'transactions', '0..N'),
    ])

EXTENSIONS = diagram(
    '1.2 ERD mở rộng: luật, thông báo, webhook, phiên đăng nhập, kiểm toán',
    ['users', ('transactions', {'stub': 'xem 1.1'}), 'fee_rules', 'limit_rules', 'webhook_endpoints', 'outbox_events',
     ('processed_events', {'version': 'V2'}), ('refresh_tokens', {'version': 'V6'}), ('admin_audit_log', {'version': 'V5'})],
    [
        ('users', '0..1', 'áp dụng', 'limit_rules', '0..N'),
        ('users', '1', 'đăng ký', 'webhook_endpoints', '0..N'),
        ('webhook_endpoints', '0..1', 'nhận', 'outbox_events', '0..N'),
        ('transactions', '1', 'phát sinh\\n(không FK)', 'outbox_events', '1..N', 'logical'),
        ('outbox_events', '1', 'được xử lý\\n(không FK)', 'processed_events', '0..N', 'logical'),
        ('users', '1', 'có phiên', 'refresh_tokens', '0..N'),
        ('users', '1', 'thực hiện\\n(admin)', 'admin_audit_log', '0..N'),
    ],
    notes=[('fee_rules', 'Không có FK: áp dụng theo\\ntransaction_type và currency')])

if __name__ == '__main__':
    for name, text in (('01-erd-core', CORE), ('01-erd-extensions', EXTENSIONS)):
        with open(os.path.join(ROOT, name + '.dot'), 'w', encoding='utf-8') as f:
            f.write(text)
        print('wrote', name + '.dot')
