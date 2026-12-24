"""Ключи между наборами тестового мира: каждая ссылка «откуда → куда» разрешается в тестовом мире.

* «Втянуть» (цель — не таблица людей: города «Мира», рейсы, аэропорты, товары, фильмы): строка цели из выпуска small
  добавляется в мир со своими родителями (касание).
* «Переписать» (цель — строка человека или его жизни: заказ, оплата, бронь, зритель): значение заменяется ключом
  строки тестового мира — по образцу людей (банк платит заказы своего клиента «Кременъ») или жребием.
Опись — svyazi-naborov.csv (документы линии данных); простые столбцы fk_input/future_wld — отсюда же, по таблице
SIMPLE ниже (снимок описи 12.12, 274 связи)."""
from collections import defaultdict

import draw as D

TW_SEED = 20261223

# простые связи описи: (откуда набор, таблица, столбец) → (куда набор, таблица, столбец), вид; № строки описи
SIMPLE = [
    (1, 'air', 'airports', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (2, 'air', 'airports', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (3, 'air', 'bookings', 'first_passenger_country_code', 'wld', 'countries', 'code', 'fk_input'),
    (4, 'air', 'airports', 'timezone', 'wld', 'timezones', 'id', 'future_wld'),
    (5, 'sto', 'cities', 'airport_code', 'air', 'airports', 'airport_code', 'fk_input'),
    (8, 'sto', 'cities', 'timezone', 'wld', 'timezones', 'id', 'future_wld'),
    (10, 'sto', 'cities', 'federal_district', 'wld', 'federal_districts', 'code', 'future_wld'),
    (11, 'sto', 'brands', 'origin_country', 'wld', 'countries', 'code2', 'future_wld'),
    (15, 'auc', 'cities', 'id', 'sto', 'cities', 'id', 'fk_input'),
    (17, 'auc', 'clients', 'city_id', 'sto', 'cities', 'id', 'fk_input'),
    (18, 'auc', 'clients_aud', 'city_id', 'sto', 'cities', 'id', 'fk_input'),
    (19, 'auc', 'client_history_dwh', 'city_id', 'sto', 'cities', 'id', 'fk_input'),
    (20, 'auc', 'makers', 'country', 'wld', 'countries', 'code2', 'future_wld'),
    (21, 'auc', 'cities', 'timezone', 'wld', 'timezones', 'id', 'future_wld'),
    (22, 'auc', 'cities', 'federal_district', 'wld', 'federal_districts', 'code', 'future_wld'),
    (23, 'mov', 'people', 'birth_city_id', 'wld', 'cities', 'id', 'fk_input'),
    (24, 'mov', 'companies', 'hq_city_id', 'wld', 'cities', 'id', 'fk_input'),
    (25, 'mov', 'places', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (26, 'mov', 'movies_locations', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (27, 'mov', 'movies_settings', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (28, 'mov', 'crew', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (29, 'mov', 'shoot_blocks', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (30, 'mov', 'users', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (31, 'mov', 'cdn_edges', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (33, 'mov', 'movies_countries', 'country_code', 'wld', 'country_codes', 'code', 'future_wld'),
    (35, 'mov', 'people_countries', 'country_code', 'wld', 'country_codes', 'code', 'future_wld'),
    (37, 'mov', 'companies', 'country_code', 'wld', 'country_codes', 'code', 'future_wld'),
    (39, 'mov', 'movies_releases', 'country_code', 'wld', 'country_codes', 'code', 'future_wld'),
    (41, 'mov', 'places', 'country_code', 'wld', 'country_codes', 'code', 'future_wld'),
    (43, 'mov', 'movies_languages', 'language_code', 'wld', 'languages', 'code', 'future_wld'),
    (44, 'mov', 'movies_titles', 'lang', 'wld', 'languages', 'code', 'future_wld'),
    (47, 'mov', 'production_trips', 'flight_id', 'air', 'flights', 'flight_id', 'fk_input'),
    (52, 'gam', 'regions', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (53, 'gam', 'region_latency', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (54, 'gam', 'players', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (55, 'gam', 'sessions', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (56, 'gam', 'players', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (57, 'gam', 'purchases', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (63, 'gam', 'purchases', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (64, 'gam', 'offer_prices', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (65, 'gam', 'players', 'language', 'wld', 'languages', 'code', 'future_wld'),
    (66, 'gam', 'chat_messages', 'language', 'wld', 'languages', 'code', 'future_wld'),
    (67, 'gam', 'clan_messages', 'language', 'wld', 'languages', 'code', 'future_wld'),
    (68, 'gam', 'moderators', 'language', 'wld', 'languages', 'code', 'future_wld'),
    (69, 'spt', 'stadiums', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (70, 'spt', 'clubs', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (71, 'spt', 'referees', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (72, 'spt', 'fans', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (73, 'spt', 'team_trips', 'from_city_id', 'wld', 'cities', 'id', 'fk_input'),
    (74, 'spt', 'team_trips', 'to_city_id', 'wld', 'cities', 'id', 'fk_input'),
    (75, 'spt', 'players', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (76, 'spt', 'coaches', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (77, 'spt', 'team_trips', 'flight_id', 'air', 'flights', 'flight_id', 'fk_input'),
    (84, 'spt', 'stadiums', 'timezone', 'wld', 'timezones', 'id', 'future_wld'),
    (85, 'bnk', 'clients', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (86, 'bnk', 'merchants', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (87, 'bnk', 'organizations', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (88, 'bnk', 'banks', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (89, 'bnk', 'merchants', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (90, 'bnk', 'organizations', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (91, 'bnk', 'logins', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (114, 'bnk', 'banks', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (115, 'bnk', 'accounts', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (116, 'bnk', 'card_operations', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (117, 'bnk', 'card_operations', 'original_currency', 'wld', 'currencies', 'code', 'future_wld'),
    (118, 'bnk', 'transfers', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (119, 'bnk', 'transfers', 'recipient_currency', 'wld', 'currencies', 'code', 'future_wld'),
    (120, 'bnk', 'fx_rates', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (121, 'bnk', 'client_segments', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (122, 'net', 'sites', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (123, 'net', 'subnets', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (127, 'net', 'sites', 'airport_code', 'air', 'airports', 'airport_code', 'fk_input'),
    (143, 'crp', 'users', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (144, 'crp', 'block_seen', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (155, 'crp', 'bank_details', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (156, 'crp', 'p2p_ads', 'fiat', 'wld', 'currencies', 'code', 'future_wld'),
    (157, 'crp', 'p2p_orders', 'fiat', 'wld', 'currencies', 'code', 'future_wld'),
    (158, 'crp', 'assets', 'code', 'wld', 'currencies', 'code', 'future_wld'),
    (159, 'sup', 'sites', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (160, 'sup', 'mdm_records', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (161, 'sup', 'persons', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (162, 'sup', 'golden_customers', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (163, 'sup', 'mdm_records', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (164, 'sup', 'sites', 'timezone', 'wld', 'timezones', 'id', 'future_wld'),
    (212, 'hld', 'entities', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (213, 'hld', 'org_units', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (214, 'hld', 'counterparties', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (215, 'hld', 'employees', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (216, 'hld', 'leases', 'city_id', 'wld', 'cities', 'id', 'fk_input'),
    (217, 'hld', 'counterparties', 'country_code', 'wld', 'countries', 'code', 'fk_input'),
    (256, 'hld', 'courier_deliveries', 'shipment_id', 'sto', 'shipments', 'id', 'fk_input'),
    (257, 'hld', 'absences', 'flight_id', 'air', 'flights', 'flight_id', 'fk_input'),
    (258, 'hld', 'supplier_invoice_lines', 'product_id', 'sto', 'products', 'id', 'fk_input'),
    (259, 'hld', 'supplier_invoice_lines', 'batch_id', 'sto', 'batches', 'id', 'fk_input'),
    (260, 'hld', 'customer_invoice_lines', 'product_id', 'sto', 'products', 'id', 'fk_input'),
    (269, 'hld', 'bank_accounts', 'bank_id', 'bnk', 'banks', 'id', 'fk_input'),
    (271, 'hld', 'documents', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (272, 'hld', 'contracts', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (273, 'hld', 'bank_accounts', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
    (274, 'hld', 'fx_rates', 'currency', 'wld', 'currencies', 'code', 'future_wld'),
]


def hpick(name, key, pool):
    return pool[int(D.unit_text(TW_SEED, name, key) * len(pool))]


class Report:
    """Разрешимость связи в тестовом мире (после переписывания и втягивания)."""

    def __init__(self):
        self.rows = {}

    def put(self, link_id, desc, rows_from, found, orphans):
        self.rows[link_id] = {'link': desc, 'rows_from': rows_from, 'found': found, 'orphans': orphans}


def touching(w, code):
    d = w.ds[code]
    if not hasattr(d, '_touching'):
        d._touching = d.person_touching()
    return d._touching


def absorb(w, code, table, col, values):
    """Строки цели из small → в мир (со своими родителями); вернуть значения, которых в small нет."""
    d = w.ds[code]
    missing = d.take_keys(table, [col], {(v,) for v in values}, 'need')
    d.close()
    resolve_simple(w, code)
    return {m[0] for m in missing}


def kept_values(w, code, table, col, pred=None):
    tab = w.ds[code][table]
    i = tab.ci[col]
    return [f[i] for f in tab.sorted_rows() if f[i] != '' and (pred is None or pred(f, tab))]


def is_unique(tab, col):
    return (col,) in [tuple(u) for u in tab.t.unique] or tab.t.pk == (col,)


def rewrite_column(w, code, table, col, tcode, ttable, tcol, name, rows=None, pool=None, distinct=None):
    """Переписать значения столбца на ключи цели в мире (жребием по старому значению); вернуть {старое: новое}."""
    tab = w.ds[code][table]
    i = tab.ci[col]
    if pool is None:
        pool = kept_values(w, tcode, ttable, tcol)
    if not pool:
        return {}
    if distinct is None:
        distinct = is_unique(tab, col)
    used = set()
    mapping = {}
    for n in sorted(rows if rows is not None else tab.kept):
        v = tab.kept[n][i]
        if v == '':
            continue
        if distinct:
            free = [p for p in pool if p not in used]
            if not free and distinct != 'soft':
                raise SystemExit('%s.%s.%s: целей меньше, чем строк (уникальный столбец)' % (code, table, col))
            new = hpick(name, v + '#' + str(n), free or pool)
            used.add(new)
        else:
            new = mapping.get(v) or hpick(name, v, pool)
        mapping[v] = new
        tab.set(n, col, new)
    return mapping


def resolve_simple(w, code):
    """Простые связи описи из набора code: втянуть или переписать."""
    for lid, fd, ft, fc, td, tt, tc, kind in SIMPLE:
        if fd != code or (fd, ft, fc) in w.special_done:
            continue
        tab = w.ds[fd][ft]
        i = tab.ci[fc]
        target = w.ds[td][tt]
        tidx = target.index((target.ci[tc],))
        values = {f[i] for f in tab.kept.values() if f[i] != ''}
        missing = {v for v in values if (v,) not in tidx}
        if not missing:
            continue
        if tt not in touching(w, td):
            missing = absorb(w, td, tt, tc, missing)
        if not missing:
            continue
        if kind == 'future_wld':
            for v in sorted(missing):
                w.inherit('svyazi#%d' % lid, '%s.%s.%s → %s.%s.%s' % (fd, ft, fc, td, tt, tc), v)
            continue
        rows = [n for n, f in tab.kept.items() if f[i] in missing]
        rewrite_column(w, fd, ft, fc, td, tt, tc, 'link.%d' % lid, rows=rows)


# -------------------------------------------------------------------- особые связи по наборам

def owned(w, code, table, col, key):
    """Строки мира таблицы с владельцем key (по столбцу col) — значения ключа строк в порядке файла."""
    tab = w.ds[code][table]
    i = tab.ci[col]
    return [n for n in sorted(tab.kept) if tab.kept[n][i] == str(key)]


def resolve(w, code):
    if not hasattr(w, 'special_done'):
        w.special_done = set()
        w.paid_bookings = set()
        w.inherited_keys = set()
    fn = SPECIAL.get(code)
    if fn:
        fn(w)
    resolve_simple(w, code)


def mov_special(w):
    p = w.plan
    mov, sto = w.ds['mov'], w.ds['sto']
    act, codes = mov['activations'], sto['activation_codes']
    w.special_done |= {('mov', 'activations', 'code'), ('mov', 'activation_attempts', 'code'),
                       ('mov', 'cdn_edges', 'code')}
    used = set()
    code_map = {}
    for t in ('T1', 'T8'):
        u, k = p.U[t], p.K[t]
        mine = [codes.get(n, 'code') for n in owned(w, 'sto', 'activation_codes', 'customer_id', k)]
        for j, n in enumerate(owned(w, 'mov', 'activations', 'user_id', u)):
            free = [c for c in mine if c not in used]
            if not free:
                raise SystemExit('mov.activations: у клиента %s нет свободных кодов' % k)
            new = free[0]
            used.add(new)
            old = act.set(n, 'code', new)
            code_map[old] = new
            if j == 0:
                p.links.append((D.SRC_STO, k, D.SRC_MOV, u, 'movie_code', new))
    # прочие активации (подарочные коды: активировал не покупатель) — свободным кодом мира
    rest = [n for n in sorted(act.kept) if act.kept[n][act.ci['code']] not in used]
    free = [c for c in kept_values(w, 'sto', 'activation_codes', 'code') if c not in used]
    for n in rest:
        if not free:
            raise SystemExit('mov.activations: кодов «Кременъ» в мире меньше, чем активаций')
        new = free.pop(0)
        code_map[act.set(n, 'code', new)] = new
    att = mov['activation_attempts']
    for n in sorted(att.kept):
        old = att.kept[n][att.ci['code']]
        if old in code_map:
            att.set(n, 'code', code_map[old])
        elif (old,) not in codes.index((codes.ci['code'],)):
            w.inherit('svyazi#46', 'mov.activation_attempts.code → sto.activation_codes.code', old,
                      'попытка с чужим или неверным кодом (result = %s) — без пары и в выпуске'
                      % att.kept[n][att.ci['result']])
    # точка CDN: первые три буквы кода — ИАТА главного аэропорта города
    edges = mov['cdn_edges']
    need = {f[edges.ci['code']][:3] for f in edges.kept.values()}
    air = w.ds['air']['airports']
    missing = {c for c in need if (c,) not in air.index((air.ci['airport_code'],))}
    if missing:
        left = absorb(w, 'air', 'airports', 'airport_code', missing)
        for c in sorted(left):
            w.inherit('svyazi#48', 'mov.cdn_edges.code[:3] → air.airports.airport_code', c)


def gam_special(w):
    p = w.plan
    gam = w.ds['gam']
    links_t = gam['account_links']
    w.special_done |= {('gam', 'account_links', 'movie_user_id'), ('gam', 'perk_claims', 'movie_subscription_id')}
    linked_user = {}
    template_user = {p.G[t]: p.U[t] for t in ('T1', 'T3', 'T9')}
    free_users = [u for u in kept_values(w, 'mov', 'users', 'id') if u not in template_user.values()
                  and w.plan.role.get((D.SRC_MOV, u)) is None]
    for n in sorted(links_t.kept):
        f = links_t.kept[n]
        player = f[links_t.ci['player_id']]
        u = template_user.get(player)
        if u is None:
            if not free_users:
                raise SystemExit('gam.account_links: нет свободного зрителя')
            u = free_users.pop(0)
        links_t.set(n, 'movie_user_id', u)
        linked_user[player] = u
        p.links.append((D.SRC_MOV, u, D.SRC_GAM, player, 'game_link', f[links_t.ci['id']]))
    claims = gam['perk_claims']
    subs = w.ds['mov']['subscriptions']
    all_subs = kept_values(w, 'mov', 'subscriptions', 'id')
    for n in sorted(claims.kept):
        f = claims.kept[n]
        v = f[claims.ci['movie_subscription_id']]
        if not v:
            continue
        u = linked_user.get(f[claims.ci['player_id']])
        mine = [subs.kept[m][subs.ci['id']] for m in owned(w, 'mov', 'subscriptions', 'user_id', u)] if u else []
        claims.set(n, 'movie_subscription_id', mine[0] if mine else hpick('perk', v, all_subs))


def spt_special(w):
    spt = w.ds['spt']
    w.special_done |= {('spt', 'broadcast_views', 'user_id'), ('spt', 'broadcast_views', 'device_id')}
    dev = w.ds['mov']['devices']
    pairs = [(f[dev.ci['user_id']], f[dev.ci['id']]) for f in dev.sorted_rows()]
    bv = spt['broadcast_views']
    for n in sorted(bv.kept):
        f = bv.kept[n]
        u, d = hpick('broadcast', f[bv.ci['user_id']], pairs)
        bv.set(n, 'user_id', u)
        bv.set(n, 'device_id', d)


def bnk_special(w):
    p = w.plan
    bnk = w.ds['bnk']
    w.special_done |= {('bnk', 'card_operations', 'reference'), ('bnk', 'transfers', 'reference')}
    cards = bnk['cards']
    card_client = {f[cards.ci['id']]: f[cards.ci['client_id']] for f in cards.kept.values()}
    accs = bnk['accounts']
    acc_client = {f[accs.ci['id']]: f[accs.ci['client_id']] for f in accs.kept.values()}
    tmpl = {c: t for t, c in p.C.items()}
    sto, mov, gam, spt = (w.ds[c] for c in ('sto', 'mov', 'gam', 'spt'))
    cursor = defaultdict(int)
    first_key = {}

    def target(client, kind):
        t = tmpl.get(client)
        ev = None
        if kind == '1':
            k = p.K.get(t)
            pool = [sto['orders'].kept[n][0] for n in owned(w, 'sto', 'orders', 'customer_id', k)] if k else []
            ev = (D.SRC_STO, k, 'bank_store_ref')
        elif kind == '2':
            u = p.U.get(t)
            pool = [mov['payments'].kept[n][0] for n in owned(w, 'mov', 'payments', 'user_id', u)] if u else []
            ev = (D.SRC_MOV, u, 'bank_movie_ref')
        elif kind == '3':
            pool = [p.B['T4a'], p.B['T4b']] if t == 'T4' else []
        elif kind == '59807':
            g = p.G.get(t)
            pt = gam['purchases']
            pool = [pt.kept[n][pt.ci['number']] for n in owned(w, 'gam', 'purchases', 'player_id', g)] if g else []
        else:
            f_ = p.F.get(t)
            pool = [spt['ticket_orders'].kept[n][0] for n in owned(w, 'spt', 'ticket_orders', 'fan_id', f_)] \
                if f_ else []
        if not pool:
            raise SystemExit('bnk: у клиента %s (%s) нет целей для точки %s' % (client, t, kind))
        v = pool[cursor[(client, kind)] % len(pool)]
        cursor[(client, kind)] += 1
        if kind == '3' and v not in w.paid_bookings:
            w.paid_bookings.add(v)
            p.links.append((D.SRC_BNK, client, D.SRC_AIR, v, 'bank_air_ref', v))
        if ev and (client, kind) not in first_key:
            first_key[(client, kind)] = v
            p.links.append((ev[0], ev[1], D.SRC_BNK, client, ev[2], v))
        return v

    def kind_of(m):
        if m in ('1', '2', '3', '59807'):
            return m
        return 'club' if m in p.club_merchants else None
    ops = bnk['card_operations']
    for n in sorted(ops.kept):
        f = ops.kept[n]
        if not f[ops.ci['reference']]:
            continue
        kind = kind_of(f[ops.ci['merchant_id']])
        if kind:
            ops.set(n, 'reference', target(card_client[f[ops.ci['card_id']]], kind))
    tr = bnk['transfers']
    for n in sorted(tr.kept):
        f = tr.kept[n]
        if not f[tr.ci['reference']] or f[tr.ci['kind']] not in ('c2b', 'refund'):
            continue
        kind = kind_of(f[tr.ci['merchant_id']])
        if not kind:
            continue
        acc = f[tr.ci['sender_account_id']] or f[tr.ci['recipient_account_id']]
        tr.set(n, 'reference', target(acc_client[acc], kind))
    # вторая бронь T4 — оплачена той же операцией? если банк платил одну — вторая остаётся бронью вне истины
    air = w.ds['air']['bookings']
    for b in (p.B['T4a'], p.B['T4b']):
        if b not in w.paid_bookings:
            w.notes.append('бронь %s — без оплаты банка в мире (вне истины, поток air.small)' % b)


def net_special(w):
    net = w.ds['net']
    w.special_done |= {('net', 'http_requests', 'ref'), ('net', 'playback_sessions', 'view_id'),
                       ('net', 'cdn_trace', 'object')}
    routes = net['routes']
    kind_of = {f[routes.ci['id']]: f[routes.ci['ref_kind']] for f in routes.kept.values()}
    req = net['http_requests']
    targets = {'view': ('mov', 'views', 'id'), 'order': ('sto', 'orders', 'id'), 'login': ('bnk', 'logins', 'id'),
               'product': ('sto', 'products', 'id'), 'category': ('sto', 'categories', 'id'),
               'title': ('mov', 'movies', 'id'), 'original': ('mov', 'originals', 'id')}
    by_kind = defaultdict(list)
    for n, f in req.kept.items():
        k = kind_of.get(f[req.ci['route_id']], '')
        if k and f[req.ci['ref']]:
            by_kind[k].append(n)
    for k, rows in sorted(by_kind.items()):
        td, tt, tc = targets[k]
        tab = w.ds[td][tt]
        idx = tab.index((tab.ci[tc],))
        values = {req.kept[n][req.ci['ref']] for n in rows}
        missing = {v for v in values if (v,) not in idx}
        if missing and tt not in touching(w, td):
            missing = absorb(w, td, tt, tc, missing)
        rows = [n for n in rows if req.kept[n][req.ci['ref']] in missing]
        if rows:
            rewrite_column(w, 'net', 'http_requests', 'ref', td, tt, tc, 'net.ref.' + k, rows=rows, distinct=False)
    pb = net['playback_sessions']
    rewrite_column(w, 'net', 'playback_sessions', 'view_id', 'mov', 'views', 'id', 'net.view', distinct='soft')
    trace = net['cdn_trace']
    movies, eps = set(), set()
    for f in trace.kept.values():
        o = f[trace.ci['object']]
        if o.startswith('m'):
            movies.add(o[1:])
        elif o.startswith('o') and 'e' in o:
            a, b = o[1:].split('e', 1)
            eps.add((a, b))
    mv = w.ds['mov']['movies']
    left = absorb(w, 'mov', 'movies', 'id', {m for m in movies if (m,) not in mv.index((mv.ci['id'],))})
    pool = kept_values(w, 'mov', 'movies', 'id')
    for n in sorted(trace.kept):
        o = trace.kept[n][trace.ci['object']]
        if o.startswith('m') and o[1:] in left:
            trace.set(n, 'object', 'm' + hpick('net.trace', o, pool))
    oe = w.ds['mov']['original_episodes']
    oidx = oe.index(oe.col_index(['original_id', 'episode_no']))
    for a, b in sorted(eps):
        if (a, b) not in oidx:
            w.inherit('svyazi#137', 'net.cdn_trace.object o<id>e<n> → mov.original_episodes', '%se%s' % (a, b))


SPECIAL = {'mov': mov_special, 'gam': gam_special, 'spt': spt_special, 'bnk': bnk_special, 'net': net_special}


# -------------------------------------------------------------------- заложенные висячие

def plant(w):
    """Несколько ссылок, нарочно висящих в тестовом мире (в данных пометки нет — только в ожиданиях)."""
    p = w.plan

    def put(link, desc, code, table, n, col, value, why):
        tab = w.ds[code][table]
        pk = {c: tab.kept[n][tab.ci[c]] for c in tab.t.pk}
        old = tab.set(n, col, value)
        w.planted.append({'link': link, 'desc': desc, 'dataset': code, 'table': table, 'pk': pk, 'column': col,
                          'value': value, 'was': old, 'why': why})
    # 1. операция банка по заказу «Кременъ» — номер заказа, которого нет (не доказательство истины)
    ops = w.ds['bnk']['card_operations']
    cards = w.ds['bnk']['cards']
    cc = {f[cards.ci['id']]: f[cards.ci['client_id']] for f in cards.kept.values()}
    evkeys = {l[5] for l in p.links}
    sto_ids = {int(f[0]) for f in w.ds['sto']['orders'].kept.values()}
    absent_order = str(max(sto_ids) + 7_000_000)
    cand = [n for n in sorted(ops.kept) if ops.kept[n][ops.ci['merchant_id']] == '1'
            and ops.kept[n][ops.ci['reference']] not in evkeys and cc[ops.kept[n][ops.ci['card_id']]] == p.C['T6']]
    if not cand:
        cand = [n for n in sorted(ops.kept) if ops.kept[n][ops.ci['merchant_id']] == '1'
                and ops.kept[n][ops.ci['reference']] not in evkeys]
    if cand:
        put('svyazi#92', 'bnk.card_operations.reference [merchant_id = 1] → sto.orders.id', 'bnk', 'card_operations',
            cand[0], 'reference', absent_order, 'заказа нет в мире')
    # 2. запрос края по заказу — заказа нет
    net = w.ds['net']
    routes = net['routes']
    kind_of = {f[routes.ci['id']]: f[routes.ci['ref_kind']] for f in routes.kept.values()}
    req = net['http_requests']
    cand = [n for n in sorted(req.kept) if kind_of.get(req.kept[n][req.ci['route_id']]) == 'order']
    if cand:
        put('svyazi#129', 'net.http_requests.ref [routes.ref_kind = order] → sto.orders.id', 'net', 'http_requests',
            cand[-1], 'ref', str(max(sto_ids) + 7_000_001), 'заказа нет в мире')
    # 3. командировка — рейс, которого нет (типизированная связь fk_input)
    ab = w.ds['hld']['absences']
    fl = {int(f[0]) for f in w.ds['air']['flights'].kept.values()}
    cand = [n for n in sorted(ab.kept) if ab.kept[n][ab.ci['flight_id']]]
    if cand:
        put('svyazi#257', 'hld.absences.flight_id → air.flights.flight_id', 'hld', 'absences', cand[0], 'flight_id',
            str(max(fl) + 9_000_000), 'рейса нет в мире')
    # 4. ссылка заявки — покупка игры, которой нет (тройка dataset, source_table, source_key)
    tr = w.ds['sup']['ticket_refs']
    cand = [n for n in sorted(tr.kept) if tr.kept[n][tr.ci['source_table']] == 'purchases']
    if not cand:
        cand = sorted(tr.kept)[:1]
    if cand:
        st = tr.kept[cand[0]][tr.ci['source_table']]
        ds = tr.kept[cand[0]][tr.ci['dataset']][:3]
        value = 'VG-9999999999' if st == 'purchases' else '999999999'
        from check import TICKET_REF_LINK
        put('svyazi#%d/ticket_refs' % TICKET_REF_LINK[(ds, st)],
            'sup.ticket_refs (dataset, source_table, source_key) → %s' % st, 'sup', 'ticket_refs', cand[0],
            'source_key', value, 'строки источника нет в мире')
    # 5. документ книги по заказу «Кременъ» — заказа нет
    doc = w.ds['hld']['documents']
    cand = [n for n in sorted(doc.kept) if doc.kept[n][doc.ci['source_table']] == 'orders'
            and doc.kept[n][doc.ci['source_key']]]
    if cand:
        put('svyazi#219', 'hld.documents (dataset, source_table, source_key) → sto.orders.id', 'hld', 'documents',
            cand[-1], 'source_key', str(max(sto_ids) + 7_000_002), 'заказа нет в мире')
