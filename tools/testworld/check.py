#!/usr/bin/env python3
"""Проверка тестового мира по файлам (независимо от сборки): суммы manifest.json, ключи внутри наборов, разрешимость
каждой связи между наборами (висят только заложенные и унаследованные — expected.json), истина sup (записи — строки
брендов, доказательства — ключи в данных), жребий людей.

    python3 -X utf8 -I tools/testworld/check.py [ПАПКА]      (ПАПКА — выход world.py, по умолчанию tools/testworld/out)
Код 0 — мир согласован; 1 — что-то разошлось (печатает что)."""
import gzip
import hashlib
import json
import sys
from collections import defaultdict
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import draw as D          # noqa: E402
from ddl import Schema    # noqa: E402
from links import SIMPLE  # noqa: E402

ORDER = ['wld', 'air', 'sto', 'auc', 'mov', 'gam', 'spt', 'bnk', 'net', 'crp', 'sup', 'hld']
KEY_COL = {('auc', 'invoices'): 'number', ('mov', 'activation_attempts'): 'code', ('gam', 'purchases'): 'number',
           ('air', 'bookings'): 'book_ref'}
TICKET_REF_LINK = {('sto', 'orders'): 182, ('sto', 'returns'): 183, ('auc', 'registrations'): 184,
                   ('auc', 'invoices'): 185, ('auc', 'payments'): 186, ('auc', 'settlements'): 187,
                   ('auc', 'notifications'): 188, ('mov', 'payments'): 189, ('mov', 'subscriptions'): 190,
                   ('mov', 'activation_attempts'): 191, ('gam', 'incidents'): 192, ('gam', 'reports'): 193,
                   ('gam', 'sanctions'): 194, ('gam', 'purchases'): 195, ('spt', 'ticket_orders'): 196,
                   ('spt', 'schedule_changes'): 197, ('spt', 'entries'): 198, ('bnk', 'card_operations'): 199,
                   ('bnk', 'cards'): 200, ('bnk', 'fraud_checks'): 201, ('bnk', 'logins'): 202,
                   ('crp', 'kyc_checks'): 203, ('crp', 'p2p_orders'): 204, ('crp', 'withdrawals'): 205,
                   ('crp', 'deposits'): 206, ('crp', 'fiat_transfers'): 207, ('crp', 'aml_alerts'): 208,
                   ('net', 'incidents'): 209, ('net', 'http_requests'): 210, ('air', 'bookings'): 211}
MDM_LINK = {('sto', 'customers'): 167, ('bnk', 'clients'): 168, ('crp', 'users'): 169, ('gam', 'players'): 170,
            ('auc', 'clients'): 171, ('spt', 'fans'): 172, ('mov', 'users'): 173, ('air', 'bookings'): 174}
DOC_LINK = {('sto', 'orders'): 219, ('sto', 'payments'): 220, ('sto', 'returns'): 221, ('sto', 'sellers'): 222,
            ('auc', 'invoices'): 223, ('auc', 'payments'): 224, ('auc', 'settlements'): 225, ('mov', 'payments'): 226,
            ('gam', 'purchases'): 227, ('spt', 'ticket_orders'): 228, ('spt', 'clubs'): 229}
SRC_LINK = {('counterparties', 'sto', 'suppliers'): 234, ('counterparties', 'sto', 'sellers'): 235,
            ('counterparties', 'sto', 'carriers'): 236, ('counterparties', 'sto', 'warehouses'): 237,
            ('counterparties', 'sto', 'customers'): 238, ('counterparties', 'spt', 'clubs'): 239,
            ('counterparties', 'bnk', 'merchants'): 240, ('employees', 'auc', 'staff'): 242,
            ('employees', 'net', 'engineers'): 243, ('employees', 'mov', 'crew'): 244,
            ('employees', 'spt', 'referees'): 245, ('employees', 'sup', 'agents'): 246,
            ('org_units', 'sto', 'warehouses'): 247, ('org_units', 'net', 'teams'): 248,
            ('org_units', 'net', 'sites'): 249, ('org_units', 'auc', 'offices'): 250,
            ('org_units', 'auc', 'departments'): 251, ('org_units', 'sup', 'sites'): 252,
            ('fixed_assets', 'net', 'hosts'): 253, ('fixed_assets', 'bnk', 'merchants'): 254,
            ('fixed_assets', 'mov', 'originals'): 255, ('timesheets', 'net', 'oncall_shifts'): 261,
            ('timesheets', 'sup', 'shifts'): 262}


class Table:
    def __init__(self, cols, rows):
        self.cols = cols
        self.ci = {c: i for i, c in enumerate(cols)}
        self.rows = rows
        self._idx = {}

    def keys(self, col):
        if col not in self._idx:
            i = self.ci[col]
            self._idx[col] = {r[i] for r in self.rows}
        return self._idx[col]

    def dicts(self):
        return [dict(zip(self.cols, r)) for r in self.rows]


def load(folder):
    world, problems = {}, []
    for code in ORDER:
        d = Path(folder) / 'full' / code
        m = json.loads((d / 'manifest.json').read_text(encoding='utf-8'))
        schema = Schema(d)
        tabs = {}
        for f in m['files']:
            data = gzip.decompress((d / f['name']).read_bytes())
            if hashlib.sha256(data).hexdigest() != f['sha256_tsv']:
                problems.append('%s/%s: sha256_tsv не тот' % (code, f['name']))
            lines = data.decode('utf-8').split('\n')[:-1]
            cols = lines[0].split('\t')
            if cols != schema.tables[f['table']].columns:
                problems.append('%s.%s: столбцы не как в DDL' % (code, f['table']))
            rows = [l.split('\t') for l in lines[1:]]
            if len(rows) != f['rows']:
                problems.append('%s.%s: строк %d, в манифесте %d' % (code, f['table'], len(rows), f['rows']))
            tabs[f['table']] = Table(cols, rows)
        if set(tabs) != set(schema.tables):
            problems.append('%s: таблицы манифеста ≠ DDL' % code)
        # ключи внутри набора
        for name, t in schema.tables.items():
            tab = tabs[name]
            pk = [tab.ci[c] for c in t.pk]
            seen = set()
            for r in tab.rows:
                k = tuple(r[i] for i in pk)
                if k in seen:
                    problems.append('%s.%s: повтор ключа %s' % (code, name, k))
                seen.add(k)
            for cols, tt, tcols in t.fks:
                target = tabs[tt]
                have = {tuple(r[target.ci[c]] for c in tcols) for r in target.rows}
                for r in tab.rows:
                    k = tuple(r[tab.ci[c]] for c in cols)
                    if '' not in k and k not in have:
                        problems.append('%s.%s(%s) → %s: висит %s' % (code, name, ','.join(cols), tt, k))
        world[code] = tabs
    return world, problems


def links(world):
    """{id связи: {'link', 'rows_from', 'found', 'orphans': [значения]}}."""
    out = {}

    def put(lid, desc, values, have):
        e = out.setdefault(lid, {'link': desc, 'rows_from': 0, 'found': 0, 'orphans': []})
        for v in values:
            if v == '':
                continue
            e['rows_from'] += 1
            if v in have:
                e['found'] += 1
            else:
                e['orphans'].append(v)
    for lid, fd, ft, fc, td, tt, tc, kind in SIMPLE:
        src = world[fd][ft]
        put('svyazi#%d' % lid, '%s.%s.%s → %s.%s.%s' % (fd, ft, fc, td, tt, tc),
            [r[src.ci[fc]] for r in src.rows], world[td][tt].keys(tc))
    bnk = world['bnk']
    clubs = {r[0] for r in bnk['merchants'].rows if r[bnk['merchants'].ci['name']].startswith('ФК «')}
    targets = {'1': (92, 93, 'sto', 'orders', 'id'), '2': (94, 95, 'mov', 'payments', 'id'),
               '3': (96, None, 'air', 'bookings', 'book_ref'), '59807': (97, 98, 'gam', 'purchases', 'number'),
               'club': (99, 100, 'spt', 'ticket_orders', 'id')}
    for table, col_kind in (('card_operations', 0), ('transfers', 1)):
        tab = bnk[table]
        for r in tab.rows:
            m = r[tab.ci['merchant_id']]
            kind = m if m in targets else ('club' if m in clubs else None)
            ref = r[tab.ci['reference']]
            if not kind or not ref:
                continue
            if table == 'transfers' and r[tab.ci['kind']] not in ('c2b', 'refund'):
                continue
            ops, trs, td, tt, tc = targets[kind]
            lid = ops if table == 'card_operations' else trs
            if lid is None:
                continue
            put('svyazi#%d' % lid, 'bnk.%s.reference [merchant %s] → %s.%s.%s' % (table, kind, td, tt, tc), [ref],
                world[td][tt].keys(tc))
    net = world['net']
    routes = net['routes']
    kind_of = {r[0]: r[routes.ci['ref_kind']] for r in routes.rows}
    rt = {'view': (128, 'mov', 'views', 'id'), 'order': (129, 'sto', 'orders', 'id'),
          'login': (130, 'bnk', 'logins', 'id'), 'product': (131, 'sto', 'products', 'id'),
          'category': (132, 'sto', 'categories', 'id'), 'title': (133, 'mov', 'movies', 'id'),
          'original': (134, 'mov', 'originals', 'id')}
    req = net['http_requests']
    for r in req.rows:
        k = kind_of.get(r[req.ci['route_id']], '')
        if k:
            lid, td, tt, tc = rt[k]
            put('svyazi#%d' % lid, 'net.http_requests.ref [%s] → %s.%s.%s' % (k, td, tt, tc), [r[req.ci['ref']]],
                world[td][tt].keys(tc))
    pb = net['playback_sessions']
    put('svyazi#135', 'net.playback_sessions.view_id → mov.views.id', [r[pb.ci['view_id']] for r in pb.rows],
        world['mov']['views'].keys('id'))
    tr = net['cdn_trace']
    eps = {r[0] + 'e' + r[1] for r in world['mov']['original_episodes'].rows}
    for r in tr.rows:
        o = r[tr.ci['object']]
        if o.startswith('m'):
            put('svyazi#136', 'net.cdn_trace.object m<id> → mov.movies.id', [o[1:]], world['mov']['movies'].keys('id'))
        elif o.startswith('o'):
            put('svyazi#137', 'net.cdn_trace.object o<id>e<n> → mov.original_episodes', [o[1:]], eps)
    mov = world['mov']
    put('svyazi#45', 'mov.activations.code → sto.activation_codes.code',
        [r[mov['activations'].ci['code']] for r in mov['activations'].rows], world['sto']['activation_codes'].keys('code'))
    put('svyazi#46', 'mov.activation_attempts.code → sto.activation_codes.code',
        [r[mov['activation_attempts'].ci['code']] for r in mov['activation_attempts'].rows],
        world['sto']['activation_codes'].keys('code'))
    put('svyazi#48', 'mov.cdn_edges.code[:3] → air.airports.airport_code',
        [r[mov['cdn_edges'].ci['code']][:3] for r in mov['cdn_edges'].rows], world['air']['airports'].keys('airport_code'))
    gam = world['gam']
    put('svyazi#58', 'gam.account_links.movie_user_id → mov.users.id',
        [r[gam['account_links'].ci['movie_user_id']] for r in gam['account_links'].rows], mov['users'].keys('id'))
    put('svyazi#59', 'gam.perk_claims.movie_subscription_id → mov.subscriptions.id',
        [r[gam['perk_claims'].ci['movie_subscription_id']] for r in gam['perk_claims'].rows],
        mov['subscriptions'].keys('id'))
    bv = world['spt']['broadcast_views']
    put('svyazi#78', 'spt.broadcast_views.user_id → mov.users.id', [r[bv.ci['user_id']] for r in bv.rows],
        mov['users'].keys('id'))
    put('svyazi#79', 'spt.broadcast_views.device_id → mov.devices.id', [r[bv.ci['device_id']] for r in bv.rows],
        mov['devices'].keys('id'))
    # тройки: sup (mdm_records, ticket_refs, inbound_events, ticket_truth), hld (documents, gl_lines, источники)
    sup = world['sup']
    mdm = sup['mdm_records']
    for r in mdm.rows:
        ds, st, key = r[mdm.ci['dataset']], r[mdm.ci['source_table']], r[mdm.ci['source_key']]
        if not ds:
            continue
        code = ds[:3]
        put('svyazi#%d' % MDM_LINK[(code, st)], 'sup.mdm_records → %s.%s' % (code, st), [key],
            world[code][st].keys(KEY_COL.get((code, st), 'id')))
    for name in ('ticket_refs', 'inbound_events', 'ticket_truth'):
        tab = sup[name]
        for r in tab.rows:
            ds, st, key = r[tab.ci['dataset']], r[tab.ci['source_table']], r[tab.ci['source_key']]
            if not key:
                continue
            code = ds[:3]
            lid = TICKET_REF_LINK.get((code, st))
            put('svyazi#%d/%s' % (lid, name) if lid else 'sup.%s' % name, 'sup.%s → %s.%s' % (name, code, st), [key],
                world[code][st].keys(KEY_COL.get((code, st), 'id')) if st in world.get(code, {}) else set())
    hld = world['hld']
    for name in ('documents', 'gl_lines', 'counterparties', 'employees', 'org_units', 'fixed_assets', 'timesheets'):
        tab = hld[name]
        for r in tab.rows:
            ds, st, key = r[tab.ci['dataset']], r[tab.ci['source_table']], r[tab.ci['source_key']]
            if not key:
                continue
            code = ds[:3]
            lid = DOC_LINK.get((code, st)) if name == 'documents' else (
                232 if name == 'gl_lines' else SRC_LINK.get((name, code, st)))
            if name == 'gl_lines' and st == 'products':
                lid = 233
            put('svyazi#%d/%s' % (lid, name) if name == 'gl_lines' or lid is None else 'svyazi#%d' % lid,
                'hld.%s → %s.%s' % (name, code, st), [key], world[code][st].keys('id'))
    return out


def truth(world, exp):
    """Истина sup против данных: записи — строки брендов; доказательства с ключом — ключ в данных связывает записи."""
    problems = []
    sup = world['sup']
    mdm = {r[0]: dict(zip(sup['mdm_records'].cols, r)) for r in sup['mdm_records'].rows}
    prec = {r[0]: dict(zip(sup['person_records'].cols, r)) for r in sup['person_records'].rows}
    persons = {r[0] for r in sup['persons'].rows}
    if set(mdm) != set(prec):
        problems.append('mdm_records ≠ person_records')
    for rid, pr in prec.items():
        if pr['person_id'] not in persons:
            problems.append('person_records %s: нет человека' % rid)
    by_person = defaultdict(list)
    for rid, pr in prec.items():
        by_person[pr['person_id']].append(rid)
    rec_of = {(m['dataset'][:3], m['source_key']): rid for rid, m in mdm.items() if m['dataset']}

    def person(code, key):
        rid = rec_of.get((code, key))
        return prec[rid]['person_id'] if rid else None
    bnk = world['bnk']
    card_client = {r[0]: r[bnk['cards'].ci['client_id']] for r in bnk['cards'].rows}
    ops = bnk['card_operations']
    paid = defaultdict(set)
    for r in ops.rows:
        paid[(card_client[r[ops.ci['card_id']]], r[ops.ci['merchant_id']])].add(r[ops.ci['reference']])
    sto_orders = {r[0]: r[world['sto']['orders'].ci['customer_id']] for r in world['sto']['orders'].rows}
    mov_pay = {r[0]: r[world['mov']['payments'].ci['user_id']] for r in world['mov']['payments'].rows}
    codes = {r[world['sto']['activation_codes'].ci['code']]: r[world['sto']['activation_codes'].ci['customer_id']]
             for r in world['sto']['activation_codes'].rows}
    act = {(r[world['mov']['activations'].ci['user_id']], r[world['mov']['activations'].ci['code']])
           for r in world['mov']['activations'].rows}
    gl = {r[0]: (r[1], r[2]) for r in world['gam']['account_links'].rows}
    for rid, pr in prec.items():
        ev, key = pr['evidence'], pr['evidence_key']
        m = mdm[rid]
        same = set(by_person[pr['person_id']])
        if ev == 'bank_store_ref':
            ok = key in paid[(m['source_key'], '1')] and rec_of.get(('sto', sto_orders.get(key))) in same
        elif ev == 'bank_movie_ref':
            client = m['source_key'] if m['dataset'] == 'bnk-data-v1' else None
            ok = any(key in v for (c, mm), v in paid.items() if mm == '2' and rec_of.get(('bnk', c)) in same) \
                and rec_of.get(('mov', mov_pay.get(key))) in same
        elif ev == 'bank_air_ref':
            ok = m['source_key'] == key and any(key in v for (c, mm), v in paid.items()
                                                 if mm == '3' and rec_of.get(('bnk', c)) in same)
        elif ev == 'movie_code':
            ok = (m['source_key'], key) in act and rec_of.get(('sto', codes.get(key))) in same
        elif ev == 'game_link':
            p_, u = gl.get(key, (None, None))
            ok = rec_of.get(('gam', p_)) in same and rec_of.get(('mov', u)) in same
        else:
            ok = True
        if not ok:
            problems.append('истина: запись %s, доказательство %s %s — не подтверждено данными' % (rid, ev, key))
    # жребий и зёрна — как в ожиданиях
    for p in exp['persons']:
        dr = D.person_draw(p['draw_key'])
        if repr(dr) != p['draw']:
            problems.append('жребий человека %s не тот' % p['person_id'])
        recs = [r['record_id'] for r in p['records'] if r['record_id']]
        if recs and min(recs) != p['draw_key']:
            problems.append('ключ жребия человека %s ≠ наименьшей записи' % p['person_id'])
    return problems


def main(argv):
    folder = Path(argv[1]) if len(argv) > 1 else HERE / 'out'
    exp = json.loads((folder / 'expected.json').read_text(encoding='utf-8'))
    world, problems = load(folder)
    report = links(world)
    expected = defaultdict(list)
    for d in exp['dangling']['planted'] + exp['dangling']['inherited']:
        expected[d['link']].append(d['value'])
    for lid, e in sorted(report.items()):
        want = sorted(set(expected.get(lid, [])))
        got = sorted(set(e['orphans']))
        if got != want and not (lid.startswith('svyazi#') and '/' in lid and sorted(set(
                expected.get(lid.split('/')[0], []))) == got):
            problems.append('%s %s: висят %s, ждали %s' % (lid, e['link'], got[:6], want[:6]))
    problems += truth(world, exp)
    resolved = sum(1 for e in report.values() if not e['orphans'])
    print('связей проверено: %d (без сирот — %d); строк-ссылок %d, найдено %d' % (
        len(report), resolved, sum(e['rows_from'] for e in report.values()), sum(e['found'] for e in report.values())))
    for p in problems:
        print('НЕТ ', p)
    print('МИР СОГЛАСОВАН' if not problems else 'МИР НЕ СОГЛАСОВАН (%d)' % len(problems))
    return 0 if not problems else 1


if __name__ == '__main__':
    sys.exit(main(sys.argv))
