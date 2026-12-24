"""«Фенсалир» тестового мира: истина и наблюдение (mdm_records, persons, person_records, ящики, золотые записи, пары
кандидатов) — из записей брендов тестового мира; центр и заявки — строки sup small, ссылки на записи и людей которых
переписаны на записи тестового мира того же источника, тройки (dataset, source_table, source_key) — на строки мира."""
import datetime as dt

import draw as D
import links as L
import people

SRC_BY_NAME = {'kremen': D.SRC_STO, 'grotti': D.SRC_CRP, 'vigrid': D.SRC_GAM, 'odin': D.SRC_AUC, 'nine': D.SRC_SPT,
               'svartalfheim': D.SRC_MOV, 'support': D.SRC_SUP}
NAME_ORDER = [D.SRC_STO, D.SRC_AUC, D.SRC_BNK, D.SRC_CRP, D.SRC_SPT, D.SRC_MOV, D.SRC_GAM, D.SRC_AIR, D.SRC_SUP]
START = 1759276800          # 2025-10-01T00:00Z — начало периода sup


def epoch_of_date(s, hour_utc=9):
    d = dt.date.fromisoformat(s)
    return str(int(dt.datetime(d.year, d.month, d.day, hour_utc, tzinfo=dt.timezone.utc).timestamp()))


def small_source(rid):
    return int(rid) // D.RECORD_BASE - 1


def build(w):
    d = w.ds['sup']
    p = w.plan
    # ---------------------------------------------------------------- профили поддержки
    mdm = d['mdm_records']
    tmpl_support = []
    for n, f in mdm.rows():
        if f[mdm.ci['source']] == 'support':
            tmpl_support.append(f)
    sd = {f[0]: D.person_draw(int(f[0])) for f in tmpl_support}
    pick = people.hashed('sup.support', tmpl_support, key=lambda f: f[0])
    chosen = []
    attach = [(D.SRC_STO, str(p.K['T1'])), (D.SRC_STO, str(p.K['T6'])), (D.SRC_AUC, str(p.A['S1']))]
    for f in pick:
        if len(chosen) < 3:
            chosen.append((f, attach[len(chosen)]))
    for f in pick:
        if f in [c[0] for c in chosen]:
            continue
        if sd[f[0]] < 0.005 and not any(c[1] == 'seed' for c in chosen):
            chosen.append((f, 'seed'))
        elif sd[f[0]] >= 0.08 and not any(c[1] == 'plain' for c in chosen):
            chosen.append((f, 'plain'))
        if len(chosen) == 5:
            break
    w.support_profiles = [{'n': int(f[mdm.ci['source_key']]), 'of': of if isinstance(of, tuple) else None,
                           'row': f} for f, of in chosen]
    for prof in w.support_profiles:
        p.role[(D.SRC_SUP, str(prof['n']))] = 'support' if prof['of'] else 'support-only'
    people.copy_verbatim(w)
    t = people.truth(w)
    # ---------------------------------------------------------------- mdm_records
    rows = {}
    for rid in sorted(t.records):
        rows[rid] = record_row(w, t, rid, mdm)
    w.mdm_rows = rows
    for i, rid in enumerate(sorted(rows)):
        mdm.add(i, rows[rid], 'truth')
    # ---------------------------------------------------------------- persons, person_records, ящики
    persons, prec, boxes = d['persons'], d['person_records'], d['person_mailboxes']
    for i, pr in enumerate(sorted(t.persons, key=lambda x: x['id'])):
        persons.add(i, person_row(w, t, pr, persons), 'truth')
    for i, rid in enumerate(sorted(t.person_of)):
        ev, evk = t.evidence[rid]
        prec.add(i, [str(rid), str(t.person_of[rid]), ev, evk], 'truth')
    for i, pr in enumerate(sorted(t.persons, key=lambda x: x['id'])):
        boxes.add(i, [str(pr['id']), 'person%d.box@pochta.example' % pr['id'], '2025-10-01', '', 'f'], 'truth')
    # ---------------------------------------------------------------- золотые записи: по записи; два слияния
    gold, members = d['golden_customers'], d['golden_members']
    golden_of = {}
    merges = {}
    t8 = (D.record_id(D.SRC_MOV, int(p.U['T8'])), D.record_id(D.SRC_STO, int(p.K['T8'])), 'auto')
    wrong = (D.record_id(D.SRC_AUC, int(p.A['S3'])), D.record_id(D.SRC_STO, int(p.K['S2'])), 'steward')
    for a, b, how in (t8, wrong):
        if a in rows and b in rows:
            merges[a] = (b, how)
    gid = 0
    for rid in sorted(rows):
        gid += 1
        golden_of[rid] = gid
        r = rows[rid]
        ci = mdm.ci
        retired = '1760572800' if rid in merges else ''
        gold.add(gid - 1, [str(gid), r[ci['last_name']], r[ci['first_name']], r[ci['middle_name']], r[ci['birth_date']],
                           r[ci['birth_year']], r[ci['city_id']], 'r%d@pochta.example' % rid, str(rid), str(rid),
                           str(rid), str(rid), str(START), retired], 'observe')
    n = 0
    for rid in sorted(rows):
        if rid in merges:
            members.add(n, [str(rid), str(START), str(golden_of[rid]), '1760572800', 'new'], 'observe')
            n += 1
            b, how = merges[rid]
            members.add(n, [str(rid), '1760572800', str(golden_of[b]), '', how], 'observe')
        else:
            members.add(n, [str(rid), str(START), str(golden_of[rid]), '', 'new'], 'observe')
        n += 1
    w.golden_of = {rid: golden_of[merges[rid][0]] if rid in merges else golden_of[rid] for rid in rows}
    w.notes.append('золотые записи: %s → %s слиты автоматически (тот же человек); %s → %s — ошибкой стюарда '
                   '(разные люди: наблюдение ≠ истина)' % (t8[0], t8[1], wrong[0], wrong[1]))
    # ---------------------------------------------------------------- центр: справочники целиком, ряды — понемногу
    d.whole = set()
    for name in ('brands', 'sites', 'queues', 'categories', 'sla_policies'):
        d.take_all(name)
        d.whole.add(name)
    for name, cap in (('calendars', 10), ('macros', 10), ('kb_articles', 10), ('agents', 10), ('agent_skills', 10),
                      ('shifts', 10), ('agent_states', 10), ('queue_intervals', 12)):
        d.take_stride(name, cap)
    # ---------------------------------------------------------------- заявки: строки small, записи — переписать
    tickets = d['tickets']
    tci = tickets.ci
    truth_t = d['ticket_truth']
    kinds = {}
    for _, f in truth_t.rows():
        kinds[f[0]] = f[truth_t.ci['cause_kind']]
    by_src = {}
    for _, f in tickets.rows():
        r = f[tci['requester_id']]
        k = small_source(r) if r else -1
        by_src.setdefault(k, []).append(f[0])
    want = set()
    for k, ids in sorted(by_src.items()):
        if k == -1:
            spam = [i for i in ids if kinds.get(i) == 'spam']
            net = [i for i in ids if kinds.get(i) == 'net_problem']
            want |= set(spam[:: max(1, len(spam) // 2)][:2]) | set(net[:1])
        else:
            want |= set(ids[:: max(1, len(ids) // 3)][:3])
    d.take_keys('tickets', ['id'], {(i,) for i in want}, 'own')
    refs = d['ticket_refs']
    with_refs = [f[0] for _, f in refs.rows()]
    d.take_keys('tickets', ['id'], {(i,) for i in with_refs[:: max(1, len(with_refs) // 6)][:6]}, 'own')
    for name in ('ticket_truth', 'ticket_refs', 'ticket_events', 'messages', 'ticket_tags', 'sla_events',
                 'satisfaction', 'calls', 'chats', 'qa_reviews', 'inbound_events', 'outbox', 'kb_views'):
        tab = d[name]
        own = next(fk for fk in tab.fks if fk[1] == 'tickets')
        d.take_children(name, own, cap=30, per_parent=3)
    for name in ('contacts', 'consents', 'nps_responses', 'kb_searches'):
        d.take_stride(name, 12, pred=lambda f, name=name: f[d[name].ci['record_id']] != '')
    d.take_stride('kb_searches', 2, pred=lambda f: f[d['kb_searches'].ci['record_id']] == '')
    bt = d['bot_turns']
    d.take_children('bot_turns', next(fk for fk in bt.fks if fk[1] == 'chats'), cap=12)
    # пары кандидатов и задачи стюарда — по образцу small
    mc = d['match_candidates']
    d.take_stride('match_candidates', 3)
    st = d['steward_tasks']
    d.take_stride('steward_tasks', 1)
    for name in ('qa_reviews', 'satisfaction', 'calls', 'chats', 'bot_turns', 'inbound_events', 'ticket_refs'):
        if not d[name].kept:                 # у взятых заявок строк нет — одна чужая (её заявка — касанием)
            d.take_stride(name, 1)
    d.generated = {'mdm_records', 'persons', 'person_records', 'person_mailboxes', 'golden_customers',
                   'golden_members'}
    w.sup_remapped = set()
    while True:
        remap(w, t, rows)
        if not d.close():
            break
    remap(w, t, rows)
    triples(w)
    L.resolve_simple(w, 'sup')


def record_row(w, t, rid, mdm):
    r = t.records[rid]
    src = r['src']
    out = dict.fromkeys(mdm.cols, '')
    out['id'] = str(rid)
    out['source'] = D.SOURCES[src]
    out['dataset'] = r['dataset']
    out['source_table'] = r['table']
    out['source_key'] = r['source_key']
    if src == D.SRC_SUP:
        prof = next(x for x in w.support_profiles if x['n'] == r['key'])
        f = prof['row']
        for c in mdm.cols:
            if c not in ('id', 'source', 'dataset', 'source_table', 'source_key'):
                out[c] = f[mdm.ci[c]]
        return [out[c] for c in mdm.cols]
    code = r['dataset'][:3]
    tab = w.ds[code][r['table']]
    key_col = 'book_ref' if code == 'air' else 'id'
    n = tab.index((tab.ci[key_col],))[(r['source_key'],)]
    f = {c: tab.kept[n][tab.ci[c]] for c in tab.cols}
    if code == 'sto':
        out.update(last_name=f['last_name'], first_name=f['first_name'], sex=f['gender'], birth_year=f['birth_year'],
                   city_id=sto_city(w, f['city_id']), created_at=f['registered_at'])
    elif code == 'bnk':
        out.update(last_name=f['last_name'], first_name=f['first_name'], middle_name=f['middle_name'], sex=f['sex'],
                   birth_year=f['birth_date'][:4], birth_date=f['birth_date'], city_id=f['city_id'],
                   created_at=epoch_of_date(f['joined_on'], 7))
    elif code == 'crp':
        out.update(last_name=f['last_name'], first_name=f['first_name'], middle_name=f['middle_name'], sex=f['sex'],
                   birth_year=f['birth_date'][:4], birth_date=f['birth_date'], city_id=f['city_id'],
                   created_at=f['registered_at'])
        if f['kind'] == 'merchant':
            out['display_name'] = f['org_name']
    elif code == 'gam':
        out.update(display_name=f['nickname'], birth_year=f['birth_year'], city_id=f['city_id'],
                   country_code=f['country_code'], created_at=f['created_at'])
    elif code == 'auc':
        out.update(last_name=f['last_name'], first_name=f['first_name'], middle_name=f['patronymic'],
                   sex=f['gender'], birth_year=f['birth_year'], city_id=sto_city(w, f['city_id']) if f['city_id'] else '',
                   created_at=f['registered_at'], display_name=f['company_name'])
    elif code == 'spt':
        out.update(last_name=f['last_name'], first_name=f['first_name'], sex=f['sex'], birth_year=f['birth_year'],
                   city_id=f['city_id'], created_at=epoch_of_date(f['since'], 9))
    elif code == 'mov':
        dn = f['display_name']
        first = dn.split(' ')[0] if dn and dn[0].isupper() and dn.endswith('.') else ''
        out.update(first_name=first, display_name=dn, sex=f['gender'].lower(), birth_year=f['birth_year'],
                   city_id=f['city_id'], created_at=f['registered_at'])
    elif code == 'air':
        out.update(display_name=f['first_passenger_name'], created_at=f['book_date'])
    return [out[c] for c in mdm.cols]


def sto_city(w, sto_city_id):
    """Город «Мира» города «Кременъ»: sto.cities.airport_code → air.airports.city_id."""
    cities = w.ds['sto']['cities']
    n = cities.index((cities.ci['id'],)).get((sto_city_id,))
    if n is None:
        return ''
    code = cities.kept[n][cities.ci['airport_code']]
    ap = w.ds['air']['airports']
    m = ap.index((ap.ci['airport_code'],)).get((code,))
    if m is None:
        L.absorb(w, 'air', 'airports', 'airport_code', {code})
        m = ap.index((ap.ci['airport_code'],)).get((code,))
    return ap.kept[m][ap.ci['city_id']] if m is not None else ''


def person_row(w, t, pr, persons):
    out = dict.fromkeys(persons.cols, '')
    out['id'] = str(pr['id'])
    mdm = w.ds['sup']['mdm_records']
    ci = mdm.ci
    recs = sorted(pr['records'], key=lambda r: (NAME_ORDER.index(t.records[r]['src']), r))
    rows = [w.mdm_rows[r] for r in recs]
    if not rows:            # клиент «Кременъ» без записи sup — из строки клиента
        cust = w.ds['sto']['customers']
        n = cust.index((0,))[(str(pr['id']),)]
        f = cust.kept[n]
        rows = [['', '', '', '', '', f[cust.ci['last_name']], f[cust.ci['first_name']], '', '', f[cust.ci['gender']],
                 f[cust.ci['birth_year']], '', sto_city(w, f[cust.ci['city_id']]), '', '', '']]
    for c in ('last_name', 'first_name', 'middle_name', 'sex', 'city_id'):
        for r in rows:
            if r[ci[c]]:
                out[c] = r[ci[c]]
                break
    if not out['first_name']:
        out['first_name'] = 'Алексей'
    if not out['last_name']:
        out['last_name'] = 'Иванов' if out['sex'] != 'f' else 'Иванова'
    if not out['sex']:
        out['sex'] = 'm'
    bd = next((r[ci['birth_date']] for r in rows if r[ci['birth_date']]), '')
    if not bd:
        year = next((r[ci['birth_year']] for r in rows if r[ci['birth_year']]), '1985')
        bd = '%s-%02d-%02d' % (year, 1 + pr['id'] % 12, 1 + pr['id'] % 28)
    out['birth_date'] = bd
    if not out['city_id']:
        out['city_id'] = '524901'
    return [out[c] for c in persons.cols]


def remap(w, t, rows):
    """Ссылки строк sup small на записи, золотые записи и людей → тестового мира (запись того же источника)."""
    d = w.ds['sup']
    by_src = {}
    for rid in sorted(rows):
        by_src.setdefault(t.records[rid]['src'], []).append(rid)
    allrec = sorted(rows)
    cache = {}

    def rec(small_rid):
        if small_rid in cache:
            return cache[small_rid]
        src = small_source(small_rid)
        if small_rid.startswith('2') and len(small_rid) == 9:
            src = D.SRC_BNK
        pool = by_src.get(src) or allrec
        new = str(L.hpick('sup.record', small_rid, pool))
        cache[small_rid] = new
        return new
    w.sup_record_map = cache
    gold = {}
    for name, tab in d.tabs.items():
        if name in ('mdm_records', 'persons', 'person_records', 'person_mailboxes', 'golden_customers',
                    'golden_members'):
            continue
        for cols, tt, tcols in tab.fks:
            if tt not in ('mdm_records', 'golden_customers', 'persons'):
                continue
            c = cols[0]
            for n in sorted(tab.kept):
                if (name, n, c) in w.sup_remapped:
                    continue
                w.sup_remapped.add((name, n, c))
                v = tab.kept[n][c]
                if not v:
                    continue
                if tt == 'mdm_records':
                    tab.set(n, tab.cols[c], rec(v))
                elif tt == 'golden_customers':
                    gold.setdefault((name, n), c)
    # заявка: клиент (золотая запись) — золотая запись заявителя; человек истины — человек заявителя
    tickets = d['tickets']
    for n in sorted(tickets.kept):
        if ('tickets', n, 'customer') in w.sup_remapped:
            continue
        w.sup_remapped.add(('tickets', n, 'customer'))
        f = tickets.kept[n]
        r = f[tickets.ci['requester_id']]
        if f[tickets.ci['customer_id']]:
            tickets.set(n, 'customer_id', str(w.golden_of[int(r)]) if r else '')
    tt = d['ticket_truth']
    for n in sorted(tt.kept):
        if ('ticket_truth', n, 'person') in w.sup_remapped:
            continue
        w.sup_remapped.add(('ticket_truth', n, 'person'))
        f = tt.kept[n]
        if not f[tt.ci['person_id']]:
            continue
        tn = tickets.index((0,)).get((f[0],))
        r = tickets.kept[tn][tickets.ci['requester_id']] if tn is not None else ''
        if r:
            tt.set(n, 'person_id', str(t.person_of[int(r)]))
        else:
            tt.set(n, 'person_id', str(L.hpick('sup.truth', f[0], sorted(x['id'] for x in t.persons))))
    # пары кандидатов: две разные записи
    mc = d['match_candidates']
    for n in sorted(mc.kept):
        if ('match_candidates', n, 'pair') in w.sup_remapped:
            continue
        w.sup_remapped.add(('match_candidates', n, 'pair'))
        f = mc.kept[n]
        if f[mc.ci['record_a']] == f[mc.ci['record_b']]:
            others = [r for r in allrec if str(r) != f[mc.ci['record_a']]]
            mc.set(n, 'record_b', str(L.hpick('sup.pair', f[0], others)))
        a, b = f[mc.ci['record_a']], f[mc.ci['record_b']]
        if int(a) > int(b):              # record_a — меньший id пары
            mc.set(n, 'record_a', b)
            mc.set(n, 'record_b', a)


OWNER_COL = {('sto', 'orders'): 'customer_id', ('auc', 'registrations'): 'client_id', ('auc', 'invoices'): 'client_id',
             ('auc', 'payments'): 'client_id', ('auc', 'settlements'): 'consignor_id',
             ('auc', 'notifications'): 'client_id', ('mov', 'payments'): 'user_id',
             ('mov', 'subscriptions'): 'user_id', ('mov', 'activation_attempts'): 'user_id',
             ('gam', 'purchases'): 'player_id', ('gam', 'reports'): 'reporter_id', ('gam', 'sanctions'): 'player_id',
             ('spt', 'ticket_orders'): 'fan_id', ('spt', 'entries'): 'fan_id', ('bnk', 'cards'): 'client_id',
             ('bnk', 'fraud_checks'): 'client_id', ('bnk', 'logins'): 'client_id', ('crp', 'kyc_checks'): 'user_id',
             ('crp', 'p2p_orders'): 'taker_id', ('crp', 'withdrawals'): 'user_id', ('crp', 'deposits'): 'user_id',
             ('crp', 'fiat_transfers'): 'user_id', ('crp', 'aml_alerts'): 'user_id'}
KEY_COL = {('auc', 'invoices'): 'number', ('mov', 'activation_attempts'): 'code', ('gam', 'purchases'): 'number',
           ('air', 'bookings'): 'book_ref'}


def triple_target(w, dataset, table, old, owner_key, name):
    """Ключ строки мира для тройки (набор, таблица, ключ): строка владельца-заявителя, иначе жребием."""
    code = dataset[:3]
    if code not in w.ds or table not in w.ds[code].tabs:
        return None
    tab = w.ds[code][table]
    kc = KEY_COL.get((code, table), 'id')
    if (old,) in tab.index((tab.ci[kc],)):
        return old
    oc = OWNER_COL.get((code, table))
    pool = []
    if oc and owner_key:
        pool = [tab.kept[n][tab.ci[kc]] for n in sorted(tab.kept) if tab.kept[n][tab.ci[oc]] == owner_key]
    if not pool and table not in L.touching(w, code):
        left = L.absorb(w, code, table, kc, {old})
        if not left:
            return old
    if not pool:
        pool = L.kept_values(w, code, table, kc)
    if not pool:
        return None
    return L.hpick(name, old, pool)


def triples(w):
    d = w.ds['sup']
    t = w.truth
    tickets = d['tickets']
    tix = tickets.index((0,))
    rec_key = {}
    for rid, r in t.records.items():
        rec_key[rid] = (r['dataset'], r['source_key'])

    def owner_of(ticket_id, dataset):
        tn = tix.get((ticket_id,))
        if tn is None:
            return None
        r = tickets.kept[tn][tickets.ci['requester_id']]
        if not r:
            return None
        ds, key = rec_key.get(int(r), (None, None))
        return key if ds == dataset else None
    w.special_done |= {('sup', 'ticket_refs', 'source_key'), ('sup', 'inbound_events', 'source_key'),
                       ('sup', 'ticket_truth', 'source_key')}
    for name in ('ticket_refs', 'inbound_events', 'ticket_truth'):
        tab = d[name]
        for n in sorted(tab.kept):
            f = tab.kept[n]
            ds, table, key = f[tab.ci['dataset']], f[tab.ci['source_table']], f[tab.ci['source_key']]
            if not key:
                continue
            new = triple_target(w, ds, table, key, owner_of(f[tab.ci['ticket_id']], ds), 'sup.' + name)
            if new is None:
                w.inherit('sup.%s' % name, 'sup.%s → %s.%s' % (name, ds[:3], table), key)
                continue
            tab.set(n, 'source_key', new)
            if name == 'inbound_events':
                dk = f[tab.ci['dedup_key']].split('|')
                if len(dk) == 4:
                    tab.set(n, 'dedup_key', '|'.join([dk[0], dk[1], new, dk[3]]))
