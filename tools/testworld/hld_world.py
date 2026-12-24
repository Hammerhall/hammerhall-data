"""«Бильскирнир» тестового мира: строки hld small (книга, кадры, закупки), ключи источников — на строки мира: документы
«по одному» и строки проводок — на заказы, оплаты, возвраты, счета, покупки, билеты тестового мира; контрагенты,
сотрудники, подразделения, ОС, табели — втянуты из соседей (справочники) или переписаны (B2B-клиенты «Кременъ»)."""
from collections import defaultdict

import links as L


def by_triple(tab, pred=None):
    """Номера строк по тройке (набор, таблица, есть ли ключ) — без самих строк (файлы большие)."""
    groups = defaultdict(list)
    di, si, ki = tab.ci['dataset'], tab.ci['source_table'], tab.ci['source_key']
    for n, f in tab.rows():
        if pred is not None and not pred(f):
            continue
        groups[(f[di], f[si], bool(f[ki]))].append(n)
    return groups


def take_groups(d, name, per_group, pred=None, empty=None):
    tab = d[name]
    want = set()
    for (ds, st, keyed), rows in sorted(by_triple(tab, pred).items()):
        k = per_group if keyed or ds else (empty if empty is not None else per_group)
        step = max(1, len(rows) // max(1, k))
        want |= set(rows[::step][:k])
    for n, f in tab.rows():
        if n in want:
            tab.add(n, f, 'world')


def build(w):
    d = w.ds['hld']
    custom = {
        'documents': lambda ds: take_groups(ds, 'documents', 3, empty=4),
        'counterparties': lambda ds: take_groups(ds, 'counterparties', 2),
        'employees': lambda ds: take_groups(ds, 'employees', 2, empty=3),
        'fixed_assets': lambda ds: take_groups(ds, 'fixed_assets', 2),
        'timesheets': lambda ds: take_groups(ds, 'timesheets', 2, empty=3),
        'org_units': lambda ds: ds.take_stride('org_units', 10),
        'absences': lambda ds: (ds.take_stride('absences', 2, pred=lambda f: f[ds['absences'].ci['flight_id']] != ''),
                                ds.take_stride('absences', 2)),
        'courier_deliveries': lambda ds: ds.take_stride('courier_deliveries', 4),
    }
    d.select(custom=custom, owners={'gl_lines': 'document_id', 'document_events': 'document_id'},
             caps={'gl_lines': 40, 'document_events': 20, 'supplier_invoices': 8, 'supplier_invoice_lines': 12,
                   'customer_invoices': 6, 'customer_invoice_lines': 8, 'bank_statement_lines': 10,
                   'payment_allocations': 8, 'purchase_requests': 6, 'approvals': 8, 'employment_history': 12,
                   'payroll_lines': 12, 'lease_schedule': 10, 'budget_lines': 12, 'close_tasks': 10,
                   'reconciliation_acts': 6, 'consolidation_entries': 6, 'reported_figures': 6, 'fx_rates': 12,
                   'contracts': 15})
    w.special_done |= {('hld', 'courier_deliveries', 'shipment_id')}
    sources(w)
    couriers(w)
    L.resolve_simple(w, 'hld')


REWRITE = {('sto-data-v1', 'orders'), ('sto-data-v1', 'payments'), ('sto-data-v1', 'returns'),
           ('sto-data-v1', 'customers'), ('auc-data-v1', 'invoices'), ('auc-data-v1', 'payments'),
           ('auc-data-v1', 'settlements'), ('mov-data-v1', 'payments'), ('gam-data-v1', 'purchases'),
           ('spt-data-v1', 'ticket_orders'), ('sto-data-v1', 'shipments')}


def sources(w):
    d = w.ds['hld']
    mapping = {}
    used = defaultdict(set)
    for name in ('documents', 'gl_lines', 'counterparties', 'employees', 'org_units', 'fixed_assets', 'timesheets'):
        tab = d[name]
        di, si, ki = tab.ci['dataset'], tab.ci['source_table'], tab.ci['source_key']
        for n in sorted(tab.kept):
            f = tab.kept[n]
            ds, st, key = f[di], f[si], f[ki]
            if not key:
                continue
            code = ds[:3]
            if (ds, st, key) in mapping:
                new = mapping[(ds, st, key)]
            elif (ds, st) in REWRITE:
                target = w.ds[code][st]
                pool = L.kept_values(w, code, st, 'id')
                if st == 'customers':
                    pool = [v for v in L.kept_values(w, 'sto', 'customers', 'id',
                                                     pred=lambda r, t: r[t.ci['is_b2b']] == 't')]
                free = [v for v in pool if v not in used[(ds, st)]] or pool
                if not free:
                    w.inherit('hld.%s' % name, 'hld.%s (dataset, source_table, source_key)' % name,
                              '%s|%s|%s' % (ds, st, key))
                    continue
                new = L.hpick('hld.' + st, key, free) if (key,) not in target.index((target.ci['id'],)) else key
                used[(ds, st)].add(new)
            else:
                target = w.ds[code][st]
                kc = 'id'
                if (key,) in target.index((target.ci[kc],)):
                    new = key
                else:
                    left = L.absorb(w, code, st, kc, {key})
                    if left:
                        pool = L.kept_values(w, code, st, kc)
                        if not pool:
                            w.inherit('hld.%s' % name, 'hld.%s (dataset, source_table, source_key)' % name,
                                      '%s|%s|%s' % (ds, st, key))
                            continue
                        new = L.hpick('hld.' + st, key, pool)
                    else:
                        new = key
            mapping[(ds, st, key)] = new
            tab.set(n, 'source_key', new)
    w.hld_source_map = mapping


def couriers(w):
    d = w.ds['hld']
    cd = d['courier_deliveries']
    pool = L.kept_values(w, 'sto', 'shipments', 'id')
    rows = sorted(cd.kept)
    for n in rows[len(pool):]:
        cd.drop(n)
    if pool:
        L.rewrite_column(w, 'hld', 'courier_deliveries', 'shipment_id', 'sto', 'shipments', 'id', 'hld.courier',
                         distinct=True)
