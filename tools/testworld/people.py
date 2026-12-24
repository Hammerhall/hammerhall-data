"""Люди тестового мира: кого взять корнями в каждом наборе (по образцам — сквозные люди в 2–4 брендах, зёрна на долях
среза), отбор строк наборов, истина «кто есть кто» (как у sup: союз записей по доказательствам) и ожидания."""
from collections import defaultdict

import draw as D

TW_SEED = 20261223
SUP_NOW = 1819756800          # «сейчас» sup: 2027-09-01T00:00Z; клиенты «Кременъ» не раньше — без записи в sup
HOME_BANK = '1'
AIR_SEED = 20250901           # seed выпуска air (поток air.small)
SHARES = [0.005, 0.02, 0.05, 0.1, 0.25, 0.5]
PROFILES = {'world-small': 0.005, 'world-medium': 0.02}


def hashed(name, items, key=str):
    """Порядок «по жребию» — детерминированный, не по возрастанию id."""
    return sorted(items, key=lambda x: (D.unit_text(TW_SEED, name, key(x)), key(x)))


def scan(d, table, cols, pred=None):
    tab = d[table]
    ci = [tab.ci[c] for c in cols]
    out = []
    for n, f in tab.rows():
        if pred is None or pred(f, tab.ci):
            out.append(tuple(f[c] for c in ci))
    return out


def pdraw(src, key):
    return D.person_draw(D.record_id(src, int(key)))


class Plan:
    """Корни наборов по образцам людей. Образцы (T — сквозные):
    T1  sto K + bnk C + mov U + gam G — C платит заказы K (точка 1) и оплаты U (точка 2), U активировал код K,
        G привязан к U; зерно и в world-small, и в world-medium (жребий K < 0,02);
    T2  sto + bnk + spt — C платит заказы K и билеты болельщика F (точки клубов), F ↔ K по правилу; только medium;
    T3  sto + bnk + mov + gam — C платит K (1) и покупку игры G (59807); U ↔ C по ФИО; G привязан к U; не зерно;
    T4  bnk + air — C оплатил бронь (точка 3): два набора, один бренд (вес 1); зерно medium (жребий C < 0,02);
    T5  bnk + mov — C платит оплаты U (2); не зерно;
    T6  sto + bnk + crp — C платит K (1), пользователь биржи R ↔ C; только medium; + профиль поддержки;
    T7  crp + bnk (правило биржи, ФИО); T8 sto + mov (код); T9 mov + gam (привязка); T10 sto + spt (правило), зерно
        small; T11 sto + bnk (ФИО, без ссылки).
    Одиночки — по нескольку в каждом наборе (зёрна и нет), клиенты иностранных банков, брони без оплаты банка, клиент
    «Кременъ» после «сейчас» sup (человек без записи), ООО «Свартальвхейм Продакшн»."""

    def __init__(self, world):
        self.w = world
        self.roots = defaultdict(list)       # код → [ключи корней]
        self.role = {}                       # (src, ключ) → образец
        self.links = []                      # (src_a, key_a, src_b, key_b, evidence, evidence_key)
        self.templates = {}
        self.used = defaultdict(set)

    def take(self, code, name, cands, pred=lambda k: True):
        for k in hashed('plan.' + code + '.' + name, cands):
            if k in self.used[code] or not pred(k):
                continue
            self.used[code].add(k)
            self.roots[code].append(k)
            return k
        raise SystemExit('план людей: нет кандидата %s.%s' % (code, name))

    def choose(self):
        w = self.w
        sto, bnk, mov, gam, spt, crp, auc, air = (w.ds[c] for c in ('sto', 'bnk', 'mov', 'gam', 'spt', 'crp', 'auc',
                                                                     'air'))
        # ---- sto
        cust = {r[0]: r for r in scan(sto, 'customers', ['id', 'is_b2b', 'registered_at', 'company_name'])}
        ordered = defaultdict(int)
        for (c,) in scan(sto, 'orders', ['customer_id']):
            ordered[c] += 1
        buyers = {c for (c,) in scan(sto, 'activation_codes', ['customer_id']) if c}
        person = [k for k, r in cust.items() if r[1] == 'f' and int(r[2]) < SUP_NOW and ordered[k] >= 2]
        sd = {k: pdraw(D.SRC_STO, k) for k in cust}
        K = {}
        K['T1'] = self.take('sto', 'T1', [k for k in person if k in buyers], lambda k: sd[k] < 0.02)
        K['T2'] = self.take('sto', 'T2', person, lambda k: 0.02 <= sd[k] < 0.08)
        K['T3'] = self.take('sto', 'T3', person, lambda k: sd[k] >= 0.08)
        K['T6'] = self.take('sto', 'T6', person, lambda k: 0.02 <= sd[k] < 0.08)
        K['T8'] = self.take('sto', 'T8', [k for k in person if k in buyers], lambda k: sd[k] >= 0.08)
        K['T10'] = self.take('sto', 'T10', person, lambda k: sd[k] < 0.02)
        K['T11'] = self.take('sto', 'T11', person, lambda k: sd[k] >= 0.08)
        K['S1'] = self.take('sto', 'S1', person, lambda k: sd[k] < 0.005)
        K['S2'] = self.take('sto', 'S2', person, lambda k: sd[k] >= 0.08)
        late = [k for k, r in cust.items() if r[1] == 'f' and int(r[2]) >= SUP_NOW]
        K['late'] = self.take('sto', 'late', late, lambda k: sd[k] < 0.02)
        prod = [k for k, r in cust.items() if r[3] == 'ООО «Свартальвхейм Продакшн»']
        K['prod'] = self.take('sto', 'prod', prod)
        self.K = K
        # ---- bnk: кто где платит (точки 1, 2, 3, 59807, клубы)
        clients = {r[0]: r for r in scan(bnk, 'clients', ['id', 'bank_id'])}
        card_client = dict(scan(bnk, 'cards', ['id', 'client_id']))
        clubs = {r[0] for r in scan(bnk, 'merchants', ['id', 'name']) if r[1].startswith('ФК «')}
        self.club_merchants = clubs
        use = defaultdict(set)
        for card, m, ref in scan(bnk, 'card_operations', ['card_id', 'merchant_id', 'reference']):
            if not ref:
                continue
            kind = m if m in ('1', '2', '3', '59807') else ('club' if m in clubs else None)
            if kind:
                use[card_client[card]].add(kind)
        home = [c for c, r in clients.items() if r[1] == HOME_BANK]
        bd = {c: pdraw(D.SRC_BNK, c) for c in clients}

        def combo(*kinds):
            return [c for c in home if use.get(c, set()) == set(kinds)]
        plain = [c for c in home if not use.get(c)]
        C = {}
        C['T1'] = self.take('bnk', 'T1', combo('1', '2'))
        C['T2'] = self.take('bnk', 'T2', combo('1', 'club'))
        C['T3'] = self.take('bnk', 'T3', combo('1', '59807'))
        C['T4'] = self.take('bnk', 'T4', combo('3'), lambda c: bd[c] < 0.02)
        C['T5'] = self.take('bnk', 'T5', combo('2'), lambda c: bd[c] >= 0.08)
        C['T6'] = self.take('bnk', 'T6', combo('1'))
        C['T7'] = self.take('bnk', 'T7', plain, lambda c: bd[c] >= 0.08)
        C['T11'] = self.take('bnk', 'T11', plain)
        loans = {c for (c,) in scan(bnk, 'loans', ['client_id'])}
        credit = {c for (c,) in scan(bnk, 'credit_cards', ['client_id'])}
        fraud = {c for (c,) in scan(bnk, 'fraud_checks', ['client_id'])}
        deposits = {c for (c,) in scan(bnk, 'deposits', ['client_id'])}
        C['S1'] = self.take('bnk', 'S1', [c for c in plain if c in loans or c in credit],
                            lambda c: 0.005 <= bd[c] < 0.02)
        C['S3'] = self.take('bnk', 'S3', [c for c in plain if c in loans and c in credit])
        C['S2'] = self.take('bnk', 'S2', [c for c in plain if c in fraud or c in deposits], lambda c: bd[c] >= 0.02)
        foreign = [c for c, r in clients.items() if r[1] != HOME_BANK and not use.get(c)]
        fdraw = {c: D.unit(D.SUP_SEED, 'slice.bnk.clients', int(c)) for c in foreign}
        C['F1'] = self.take('bnk', 'F1', foreign, lambda c: fdraw[c] < 0.005)
        C['F2'] = self.take('bnk', 'F2', foreign, lambda c: fdraw[c] >= 0.05)
        self.C = C
        # ---- mov
        users = [r[0] for r in scan(mov, 'users', ['id'])]
        activated = {u for (u,) in scan(mov, 'activations', ['user_id'])}
        paying = defaultdict(int)
        for (u,) in scan(mov, 'payments', ['user_id']):
            paying[u] += 1
        md = {u: pdraw(D.SRC_MOV, u) for u in users}
        U = {}
        U['T1'] = self.take('mov', 'T1', [u for u in users if u in activated and paying[u] >= 2])
        U['T3'] = self.take('mov', 'T3', users, lambda u: u not in activated)
        U['T5'] = self.take('mov', 'T5', [u for u in users if paying[u] >= 2 and u not in activated])
        U['T8'] = self.take('mov', 'T8', [u for u in users if u in activated])
        U['T9'] = self.take('mov', 'T9', users, lambda u: u not in activated)
        U['S1'] = self.take('mov', 'S1', users, lambda u: u not in activated and md[u] < 0.005)
        self.U = U
        # ---- gam
        players = [r[0] for r in scan(gam, 'players', ['id'])]
        linked = {p for (p,) in scan(gam, 'account_links', ['player_id'])}
        bought = defaultdict(int)
        for (p,) in scan(gam, 'purchases', ['player_id']):
            bought[p] += 1
        gd = {p: pdraw(D.SRC_GAM, p) for p in players}
        G = {}
        G['T1'] = self.take('gam', 'T1', [p for p in players if p in linked])
        G['T3'] = self.take('gam', 'T3', [p for p in players if p in linked and bought[p] >= 1])
        G['T9'] = self.take('gam', 'T9', [p for p in players if p in linked])
        sanctioned = {p for (p,) in scan(gam, 'sanctions', ['player_id'])}
        detected = {p for (p,) in scan(gam, 'detections', ['player_id'])}
        renamed = {p for (p,) in scan(gam, 'nickname_changes', ['player_id'])}
        G['S1'] = self.take('gam', 'S1', [p for p in players if p in renamed or bought[p]],
                            lambda p: p not in linked and gd[p] < 0.02)
        G['S2'] = self.take('gam', 'S2', [p for p in players if p in sanctioned or p in detected],
                            lambda p: p not in linked)
        self.G = G
        # ---- spt
        orders_fan = defaultdict(int)
        for (f,) in scan(spt, 'ticket_orders', ['fan_id']):
            orders_fan[f] += 1
        fans = [r[0] for r in scan(spt, 'fans', ['id'])]
        F = {}
        F['T2'] = self.take('spt', 'T2', [f for f in fans if orders_fan[f] >= 2])
        F['T10'] = self.take('spt', 'T10', [f for f in fans if orders_fan[f] >= 1])
        F['S1'] = self.take('spt', 'S1', [f for f in fans if orders_fan[f] >= 1],
                            lambda f: 0.005 <= pdraw(D.SRC_SPT, f) < 0.02)
        self.F = F
        # ---- crp
        ukind = dict(scan(crp, 'users', ['id', 'kind']))
        persons = [u for u, k in ukind.items() if k == 'person']
        R = {}
        R['T6'] = self.take('crp', 'T6', persons)
        R['T7'] = self.take('crp', 'T7', persons)
        R['S1'] = self.take('crp', 'S1', persons, lambda u: pdraw(D.SRC_CRP, u) < 0.005)
        R['M1'] = self.take('crp', 'M1', [u for u, k in ukind.items() if k == 'merchant'])
        R['MM'] = self.take('crp', 'MM', [u for u, k in ukind.items() if k == 'market_maker'])
        self.R = R
        # ---- auc
        akind = dict(scan(auc, 'clients', ['id', 'kind']))
        regs = defaultdict(int)
        for (c,) in scan(auc, 'registrations', ['client_id']):
            regs[c] += 1
        A = {}
        aperson = [c for c, k in akind.items() if k == 'person' and regs[c] >= 2]
        A['S1'] = self.take('auc', 'S1', aperson, lambda c: pdraw(D.SRC_AUC, c) < 0.005)
        A['S2'] = self.take('auc', 'S2', aperson, lambda c: 0.005 <= pdraw(D.SRC_AUC, c) < 0.02)
        A['S3'] = self.take('auc', 'S3', aperson, lambda c: pdraw(D.SRC_AUC, c) >= 0.08)
        A['CO'] = self.take('auc', 'CO', [c for c, k in akind.items() if k == 'company'])
        self.A = A
        # ---- air: брони — оплаченные банком (T4) берутся при разборе ссылок банка; вне истины — две
        books = scan(air, 'bookings', ['book_ref', 'first_passenger_country_code'])
        adraw = {b: D.unit_text(AIR_SEED, 'air.small', b) for b, _ in books}
        rus = [b for b, cc in books if cc == 'RUS']
        B = {}
        B['T4a'] = self.take('air', 'T4a', rus)
        B['T4b'] = self.take('air', 'T4b', rus)
        B['N1'] = self.take('air', 'N1', [b for b, cc in books if cc != 'RUS'], lambda b: adraw[b] < 0.005)
        B['N2'] = self.take('air', 'N2', [b for b, cc in books if cc != 'RUS'], lambda b: adraw[b] >= 0.005)
        self.B = B
        # ---- связи без ключа (по правилу и ФИО): записываются в истину и копируют ФИО
        self.links.append((D.SRC_STO, K['T2'], D.SRC_SPT, F['T2'], 'sport_rule', ''))
        self.links.append((D.SRC_STO, K['T10'], D.SRC_SPT, F['T10'], 'sport_rule', ''))
        self.links.append((D.SRC_BNK, C['T6'], D.SRC_CRP, R['T6'], 'crypto_rule', ''))
        self.links.append((D.SRC_BNK, C['T7'], D.SRC_CRP, R['T7'], 'crypto_rule', ''))
        self.links.append((D.SRC_STO, K['T11'], D.SRC_BNK, C['T11'], 'bank_store_attr', ''))
        self.links.append((D.SRC_MOV, U['T3'], D.SRC_BNK, C['T3'], 'bank_movie_attr', ''))
        for t, k in K.items():
            self.role[(D.SRC_STO, k)] = t
        for src, m in ((D.SRC_BNK, C), (D.SRC_MOV, U), (D.SRC_GAM, G), (D.SRC_SPT, F), (D.SRC_CRP, R),
                       (D.SRC_AUC, A)):
            for t, k in m.items():
                self.role[(src, k)] = t
        for t, b in B.items():
            self.role[(D.SRC_AIR, b)] = t


# -------------------------------------------------------------------- отбор строк наборов

def select(w, code):
    d = w.ds[code]
    p = w.plan
    if code == 'wld':
        d.select(closure_only={'cities', 'languages', 'timezones', 'subdivisions'},
                 caps={'country_years': 12, 'holidays': 15, 'work_calendar': 20, 'timezone_transitions': 10})
    elif code == 'air':
        d.select(roots={'bookings': (['book_ref'], [(b,) for b in p.roots['air']])},
                 closure_only={'flights'}, caps={'airports': 10, 'seats': 10})
    elif code == 'sto':
        def sessions(ds):
            ds.take_children('sessions', next(fk for fk in ds['sessions'].fks if fk[1] == 'customers'))
            ds.take_stride('sessions', 3, why='world', pred=lambda f: f[1] == '')

        def stock(ds):
            ds.take_stride('stock_movements', 24)
        d.select(roots={'customers': (['id'], [(k,) for k in p.roots['sto']])},
                 custom={'sessions': sessions, 'stock_movements': stock},
                 caps={'products': 15, 'storage_cells': 10, 'warehouses': 10, 'prices': 15, 'offers': 15,
                       'product_specs': 15, 'promotion_targets': 10, 'bundle_items': 6, 'purchase_orders': 8,
                       'batches': 10, 'delivery_zones': 8, 'sellers': 10, 'suppliers': 8, 'cdc_events': 10,
                       'search_impressions': 20, 'session_events': 20, 'order_status_log': 30,
                       'review_votes': (3, 1), 'product_answers': (3, 1), 'product_questions': (3, 1)})
    elif code == 'auc':
        d.prefer_kept = {t: ('lot_id', 'item_id', 'previous_lot_id', 'buyer_registration_id',
                             'underbidder_registration_id', 'registration_id', 'invoice_id', 'settlement_id')
                         for t in d.tabs}
        d.select(roots={'clients': (['id'], [(k,) for k in p.roots['auc']])},
                 caps={'makers': 10, 'items': (8, 2), 'lots': (6, 1), 'sales': 10, 'session_events': (4, 1),
                       'notifications': (4, 1), 'outbox_events': 10, 'bids': (3, 1), 'bid_orders': (2, 1),
                       'watchlist': (2, 1), 'lot_events': (4, 1), 'item_status_log': (6, 1), 'invoices': (6, 2),
                       'payments': (6, 2), 'invoice_lines': (3, 1), 'settlement_lines': (3, 1),
                       'registrations': (6, 2), 'sessions': (6, 2), 'consignment_items': (4, 1), 'provenance': (4, 1)})
    elif code == 'mov':
        d.select(roots={'users': (['id'], [(k,) for k in p.roots['mov']])},
                 caps={'people': 10, 'actors': 10, 'directors': 6, 'places': 10, 'companies': 6, 'movies': 12,
                       'roles': 10, 'movies_titles': 10, 'movies_releases': 10, 'movies_awards': 8, 'awards': 6,
                       'review_votes': (3, 1), 'follows': (3, 1), 'reviews': (4, 1),
                       'player_heartbeats': 20, 'player_events': 20, 'cdc_events': 10, 'catalog': 12,
                       'collection_items': 10, 'device_apps': 10})
    elif code == 'gam':
        d.select(roots={'players': (['id'], [(k,) for k in p.roots['gam']])},
                 caps={'matches': 8, 'region_latency': 10, 'replay_ticks': 10, 'replay_inputs': 10,
                       'replay_snapshots': 10, 'replay_shots': 6, 'shop_rotations': 10, 'items': 12,
                       'ledger': 20, 'inventory': 15, 'sessions': 20, 'chat_messages': 15,
                       'friendships': (3, 1), 'clan_members': (3, 1), 'party_members': (3, 1), 'reports': (2, 1),
                       'participants': (10, 2), 'tickets': (8, 2), 'clan_messages': (4, 1)})
    elif code == 'spt':
        d.select(roots={'fans': (['id'], [(k,) for k in p.roots['spt']])},
                 caps={'players': 10, 'matches': 10, 'match_events': 20, 'feed_messages': 12, 'feed_payloads': 12,
                       'squads': 15, 'standings': 10, 'shots': 10, 'stadium_sectors': 10, 'scorer_standings': 10,
                       'best_elevens': 8, 'contracts': 10, 'registrations': 10, 'transfers': 8, 'injuries': 8,
                       'suspensions': 6, 'suspension_matches': 6, 'match_prices': 10, 'team_trips': 8,
                       'schedule_changes': 8, 'broadcast_views': 10})
    elif code == 'bnk':
        special = {'1', '2', '3', '59807'} | p.club_merchants

        def ops(ds):
            tab = ds['card_operations']
            cards = ds['cards']
            kept_cards = set(cards.index((cards.ci['id'],)))
            ci, mi, ri = tab.ci['card_id'], tab.ci['merchant_id'], tab.ci['reference']
            per_kind, per_card = defaultdict(int), defaultdict(int)
            for n, f in tab.rows():
                if (f[ci],) not in kept_cards:
                    continue
                m = f[mi]
                if m in special and f[ri]:
                    kind = (f[ci], 'club' if m in p.club_merchants else m)
                    if per_kind[kind] < 2:
                        per_kind[kind] += 1
                        tab.add(n, f, 'own')
                elif per_card[f[ci]] < 3:
                    per_card[f[ci]] += 1
                    tab.add(n, f, 'own')
        d.select(roots={'clients': (['id'], [(k,) for k in p.roots['bnk']])},
                 custom={'card_operations': ops},
                 caps={'merchants': 10, 'organizations': 8, 'fx_rates': 12, 'logins': 20, 'cashback': 15,
                       'account_entries': 40, 'transfers': 30, 'loan_payments': 10, 'card_statements': 10})
    elif code == 'net':
        def requests(ds):
            routes = ds['routes']
            kinds = {f[routes.ci['id']]: f[routes.ci['ref_kind']] for f in routes.kept.values()}
            tab = ds['http_requests']
            ri, refi = tab.ci['route_id'], tab.ci['ref']
            per = defaultdict(int)
            for n, f in tab.rows():
                k = kinds.get(f[ri], '')
                if k and f[refi] and per[k] < 2:
                    per[k] += 1
                    tab.add(n, f, 'world')
            ds.take_stride('http_requests', 12)
        d.select(custom={'http_requests': requests},
                 caps={'subnets': 10, 'hosts': 10, 'oncall_shifts': 10, 'deploys': 10, 'changes': 8, 'pods': 10,
                       'host_metrics': 12, 'host_metrics_1m': 10, 'service_metrics': 12, 'service_metrics_1m': 10,
                       'pop_metrics': 10, 'probes': 10, 'probe_hourly': 10, 'probe_attempts': 6,
                       'playback_sessions': 12, 'cdn_trace': 12, 'log_lines': 12, 'alerts': 12, 'notifications': 8,
                       'incidents': 8, 'incident_services': 8, 'incident_events': 10, 'action_items': 6,
                       'alert_webhooks': 8})
    elif code == 'crp':
        d.cut.add(('blocks', 'parent_id'))
        d.select(roots={'users': (['id'], [(k,) for k in p.roots['crp']])},
                 caps={'index_prices': 15, 'withdraw_fees': 10, 'book_snapshots': 24, 'candles': 12, 'blocks': 10,
                       'block_seen': 10, 'orders': 30, 'trades': 20, 'ledger_entries': 30, 'custody_moves': 8,
                       'reserves_daily': 10, 'chain_payloads': 10, 'p2p_ads': 10, 'p2p_orders': 15})
    else:
        raise SystemExit('нет отбора для ' + code)
    d.log.append('отбор: %d строк' % sum(len(t.kept) for t in d.tabs.values()))


# -------------------------------------------------------------------- поля-копии человека

def _row(w, src, key):
    code, table, kc = {D.SRC_STO: ('sto', 'customers', 'id'), D.SRC_BNK: ('bnk', 'clients', 'id'),
                       D.SRC_CRP: ('crp', 'users', 'id'), D.SRC_GAM: ('gam', 'players', 'id'),
                       D.SRC_SPT: ('spt', 'fans', 'id'), D.SRC_MOV: ('mov', 'users', 'id'),
                       D.SRC_AIR: ('air', 'bookings', 'book_ref'), D.SRC_AUC: ('auc', 'clients', 'id')}[src]
    tab = w.ds[code][table]
    return tab, tab.index((tab.ci[kc],))[(str(key),)]


def _year_date(date, year):
    m, d = date[5:7], date[8:10]
    if m == '02' and d == '29':
        d = '28'
    return '%s-%s-%s' % (year, m, d)


def copy_verbatim(w):
    """Копии полей человека по связям истины (как у генераторов: банк берёт ФИО клиента «Кременъ», биржа — клиента
    банка, болельщик — покупателя, зритель-покупатель кода — пол и год, игрок — город и год зрителя)."""
    rank = {'bank_store_ref': 0, 'bank_store_attr': 0, 'sport_rule': 0, 'movie_code': 0, 'crypto_rule': 1,
            'bank_movie_ref': 1, 'bank_movie_attr': 1, 'game_link': 2}
    for sa, ka, sb, kb, ev, _ in sorted(w.plan.links, key=lambda l: rank.get(l[4], 9)):
        if ev not in rank:
            continue
        ta, na = _row(w, sa, ka)
        tb, nb = _row(w, sb, kb)
        a = {c: ta.kept[na][ta.ci[c]] for c in ta.cols}
        if ev.startswith('bank_store'):          # bnk ← sto
            tb.set(nb, 'last_name', a['last_name'])
            tb.set(nb, 'first_name', a['first_name'])
            tb.set(nb, 'sex', a['gender'])
            tb.set(nb, 'birth_date', _year_date(tb.kept[nb][tb.ci['birth_date']], a['birth_year']))
        elif ev == 'sport_rule':                 # spt ← sto
            tb.set(nb, 'first_name', a['first_name'])
            tb.set(nb, 'last_name', a['last_name'])
            tb.set(nb, 'sex', a['gender'])
            tb.set(nb, 'birth_year', a['birth_year'])
        elif ev == 'movie_code':                 # mov ← sto
            tb.set(nb, 'gender', a['gender'].upper())
            tb.set(nb, 'birth_year', a['birth_year'])
            tb.set(nb, 'display_name', '%s %s.' % (a['first_name'], a['last_name'][:1]))
        elif ev == 'crypto_rule':                # crp ← bnk
            for c in ('last_name', 'first_name', 'middle_name', 'sex', 'birth_date'):
                tb.set(nb, c, a[c])
        elif ev.startswith('bank_movie'):        # bnk ← mov: зритель — «Имя Ф.» клиента банка
            ta, na, tb, nb = tb, nb, ta, na
            a = {c: ta.kept[na][ta.ci[c]] for c in ta.cols}
            tb.set(nb, 'display_name', '%s %s.' % (a['first_name'], a['last_name'][:1]))
            tb.set(nb, 'gender', a['sex'].upper())
            tb.set(nb, 'birth_year', a['birth_date'][:4])
        elif ev == 'game_link':                  # gam ← mov
            tb.set(nb, 'birth_year', a['birth_year'])
            if a['city_id']:
                tb.set(nb, 'city_id', a['city_id'])


# -------------------------------------------------------------------- истина

class Truth:
    def __init__(self):
        self.records = {}           # id записи → dict(src, key, dataset, table, source_key)
        self.person_of = {}         # id записи → человек
        self.evidence = {}          # id записи → (evidence, key)
        self.persons = []           # [{id, min_key, records:[...]}]
        self.no_record = {}         # человек без записей (клиент «Кременъ» после «сейчас» sup)


def brand_records(w):
    """Записи брендов тестового мира: (src, ключ записи, таблица, ключ у соседа)."""
    recs = []
    sto = w.ds['sto']['customers']
    for f in sto.sorted_rows():
        if int(f[sto.ci['registered_at']]) < SUP_NOW:
            recs.append((D.SRC_STO, int(f[0]), 'sto-data-v1', 'customers', f[0]))
    bnk = w.ds['bnk']['clients']
    for f in bnk.sorted_rows():
        if f[bnk.ci['bank_id']] == HOME_BANK:
            recs.append((D.SRC_BNK, int(f[0]), 'bnk-data-v1', 'clients', f[0]))
    crp = w.ds['crp']['users']
    for f in crp.sorted_rows():
        if f[crp.ci['kind']] in ('person', 'merchant'):
            recs.append((D.SRC_CRP, int(f[0]), 'crp-data-v1', 'users', f[0]))
    for code, table, src in (('gam', 'players', D.SRC_GAM), ('auc', 'clients', D.SRC_AUC), ('spt', 'fans', D.SRC_SPT),
                             ('mov', 'users', D.SRC_MOV)):
        for f in w.ds[code][table].sorted_rows():
            recs.append((src, int(f[0]), code + '-data-v1', table, f[0]))
    for n, ref in enumerate(sorted(w.paid_bookings), 1):
        recs.append((D.SRC_AIR, n, 'air-data-v1', 'bookings', ref))
    return recs


def truth(w):
    t = Truth()
    by_source_key = {}
    for src, key, ds, table, skey in brand_records(w):
        rid = D.record_id(src, key)
        t.records[rid] = {'src': src, 'key': key, 'dataset': ds, 'table': table, 'source_key': skey}
        by_source_key[(src, skey)] = rid
    for prof in w.support_profiles:
        rid = D.record_id(D.SRC_SUP, prof['n'])
        t.records[rid] = {'src': D.SRC_SUP, 'key': prof['n'], 'dataset': '', 'table': '', 'source_key': str(prof['n'])}
    parent = {r: r for r in t.records}

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x
    edges = []
    for sa, ka, sb, kb, ev, evk in w.plan.links:
        a = by_source_key.get((sa, str(ka)))
        b = by_source_key.get((sb, str(kb)))
        if a is None or b is None:
            raise SystemExit('истина: связь без записи %s' % ((sa, ka, sb, kb, ev),))
        edges.append((a, b, ev, evk))
    for prof in w.support_profiles:
        rid = D.record_id(D.SRC_SUP, prof['n'])
        if prof.get('of'):
            edges.append((by_source_key[prof['of']], rid, 'support', ''))
    for a, b, ev, evk in edges:
        x, y = find(a), find(b)
        if x != y:
            parent[max(x, y)] = min(x, y)
    clusters = defaultdict(list)
    for r in t.records:
        clusters[find(r)].append(r)
    # человек без записи: клиент «Кременъ» после «сейчас» sup — человек есть (id = id клиента), записи нет
    late = []
    sto = w.ds['sto']['customers']
    for f in sto.sorted_rows():
        if int(f[sto.ci['registered_at']]) >= SUP_NOW:
            late.append(int(f[0]))
    max_sto = max([r['key'] for r in t.records.values() if r['src'] == D.SRC_STO] + late)
    groups = [(min(rs), sorted(rs)) for rs in clusters.values()]
    groups += [(D.record_id(D.SRC_STO, k), []) for k in late]
    groups.sort()
    rank = 0
    for key, rs in groups:
        if key < D.record_id(D.SRC_BNK, 0):
            pid = key - D.RECORD_BASE          # человек «Кременъ»: id = id клиента
        else:
            rank += 1
            pid = max_sto + rank
        t.persons.append({'id': pid, 'key': key, 'records': rs})
        for r in rs:
            t.person_of[r] = pid
    # доказательства: наименьшая запись — own; прочие — по связи, которой до них дошли от неё (обход в ширину;
    # связи с ключом — раньше связей по правилу и ФИО)
    prio = {'bank_store_ref': 0, 'bank_movie_ref': 0, 'bank_air_ref': 0, 'movie_code': 0, 'game_link': 0,
            'sport_rule': 1, 'crypto_rule': 1, 'bank_store_attr': 2, 'bank_movie_attr': 2, 'support': 3}
    adj = defaultdict(list)
    for a, b, ev, evk in edges:
        adj[a].append((prio.get(ev, 9), b, ev, evk))
        adj[b].append((prio.get(ev, 9), a, ev, evk))
    for p in t.persons:
        if not p['records']:
            continue
        start = p['records'][0]
        t.evidence[start] = ('own', '')
        frontier = [start]
        while frontier:
            nxt = []
            for r in frontier:
                for _, o, ev, evk in sorted(adj[r]):
                    if o not in t.evidence:
                        t.evidence[o] = (ev, evk)
                        nxt.append(o)
            frontier = nxt
    w.truth = t
    return t


def brands_of(t, p):
    return sorted({D.BRAND[t.records[r]['src']] for r in p['records'] if D.BRAND[t.records[r]['src']] >= 0}
                  | ({0} if not p['records'] else set()))


def expectations(w):
    t = w.truth
    persons = []
    for p in t.persons:
        brands = brands_of(t, p)
        wt = 4 if len(brands) >= 2 else 1
        dr = D.person_draw(p['key'])
        roles = sorted({w.plan.role.get((t.records[r]['src'], str(t.records[r]['key'])), '') for r in p['records']}
                       - {''})
        recs = [{'record_id': r, 'source': D.SOURCES[t.records[r]['src']], 'dataset': t.records[r]['dataset'],
                 'source_table': t.records[r]['table'], 'source_key': t.records[r]['source_key'],
                 'evidence': t.evidence[r][0], 'evidence_key': t.evidence[r][1]} for r in p['records']]
        if not p['records']:
            recs = [{'record_id': None, 'source': 'kremen', 'dataset': 'sto-data-v1', 'source_table': 'customers',
                     'source_key': str(p['id']), 'evidence': 'no_record', 'evidence_key': ''}]
            roles = ['late']
        persons.append({'person_id': p['id'], 'draw_key': p['key'], 'draw': repr(dr), 'brands': len(brands),
                        'weight': wt, 'template': ','.join(roles), 'records': recs,
                        'seed': {name: D.is_seed(dr, s, wt) for name, s in PROFILES.items()}})
    seeds = {}
    for s in SHARES:
        seeds[str(s)] = [p['person_id'] for p in persons if D.is_seed(float(p['draw']), s, p['weight'])]
    outside = {
        'air.small': [{'book_ref': b, 'draw': repr(D.unit_text(AIR_SEED, 'air.small', b)), 'seed': AIR_SEED}
                      for b in sorted(w.ds['air']['bookings'].index((0,)))
                      for b in [b[0]] if b not in w.paid_bookings],
        'slice.bnk.clients': [{'client_id': int(f[0]), 'draw': repr(D.unit(D.SUP_SEED, 'slice.bnk.clients', int(f[0])))}
                              for f in w.ds['bnk']['clients'].sorted_rows()
                              if f[w.ds['bnk']['clients'].ci['bank_id']] != HOME_BANK],
        'slice.sto.visitors': [{'session_id': int(f[0]),
                                'draw': repr(D.unit(D.SUP_SEED, 'slice.sto.visitors', int(f[0])))}
                               for f in w.ds['sto']['sessions'].sorted_rows() if f[1] == ''],
    }
    return {
        'version': 'testworld-expected-v1',
        'rule': {'draw': 'unit(20261207, "sup.profile", draw_key)', 'draw_key':
                 'наименьший id записи человека ((источник + 1)·10⁸ + ключ); у клиента «Кременъ» без записи — 10⁸ + id',
                 'weight': '4 при записях в ≥ 2 брендах (бронь air — бренд draupnir), иначе 1',
                 'seed': 'draw < s · weight', 'profiles': PROFILES},
        'persons': persons,
        'seeds': seeds,
        'outside_truth': outside,
        'dangling': {'planted': w.planted, 'inherited': w.inherited},
        'links': w.link_report,
        'notes': w.notes,
        'tables': {code: {name: len(tab.kept) for name, tab in w.ds[code].tabs.items()} for code in w.ds},
    }
