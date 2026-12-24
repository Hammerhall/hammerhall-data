"""Тесты tools/world_db.py: python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'

Без сети. Поддельный мир из четырёх крошечных наборов (wld, sto, bnk, sup — свои маленькие схемы, не настоящие) в
папке-репозитории: паспорта, DDL, опись → world-links.sql. Если есть Postgres 16 (/usr/lib/postgresql/16/bin или
PG_BIN), поддельные выпуски грузятся во временный кластер так, как это делает загрузчик, и проверяются отчёт связей,
ключи, мосты, mdm и остановки; без Postgres эти тесты пропускаются."""
import csv
import gzip
import hashlib
import io
import json
import os
import shutil
import socket
import subprocess
import tempfile
import time
import unittest
from pathlib import Path

import world_db

PG_BIN = Path(os.environ.get("PG_BIN", "/usr/lib/postgresql/16/bin"))
SUM = "0" * 64

# ---------------------------------------------------------------------------------------------------- поддельный мир
WORLD = {
    "wld": {
        "inputs": [],
        "tables": {"cities": [("id", "integer", True), ("name", "text", True)]},
        "pk": {"cities": ["id"]},
        "rows": {"cities": [[1, "Альфа"], [2, "Бета"], [3, "Гамма"]]},
    },
    "sto": {
        "inputs": ["wld"],
        "tables": {"customers": [("id", "integer", True), ("city_id", "integer", False)],
                   "orders": [("id", "integer", True), ("customer_id", "integer", True)]},
        "pk": {"customers": ["id"], "orders": ["id"]},
        "fk": [("orders", "customer_id", "customers", "id")],
        "rows": {"customers": [[1, 1], [2, 2], [3, None], [4, 3]],
                 "orders": [[10, 1], [11, 2], [12, 4]]},
    },
    "bnk": {
        "inputs": ["wld", "sto"],
        "tables": {"clients": [("id", "integer", True), ("city_id", "bigint", True)],
                   "merchants": [("id", "integer", True), ("mcc", "text", True)],
                   "ops": [("id", "bigint", True), ("merchant_id", "integer", True), ("kind", "text", True),
                           ("reference", "text", False)]},
        "pk": {"clients": ["id"], "merchants": ["id"], "ops": ["id"]},
        "fk": [("ops", "merchant_id", "merchants", "id")],
        "rows": {"clients": [[1, 1], [2, 3]],
                 "merchants": [[1, "5732"], [2, "7941"], [3, "4511"]],
                 "ops": [[1, 1, "purchase", "10"], [2, 1, "purchase", "11"], [3, 1, "purchase", "99"],
                         [4, 1, "refund", "x1"], [5, 2, "purchase", "c1"], [6, 2, "purchase", "c9"],
                         [7, 3, "purchase", "zz"], [8, 1, "cash", "12"], [9, 1, "purchase", None]]},
    },
    "sup": {
        "inputs": ["wld", "sto", "bnk"],
        "tables": {"persons": [("id", "bigint", True)],
                   "mdm_records": [("id", "bigint", True), ("dataset", "text", False),
                                   ("source_table", "text", False), ("source_key", "text", True)],
                   "person_records": [("record_id", "bigint", True), ("person_id", "bigint", True),
                                      ("evidence", "text", True), ("evidence_key", "text", False)],
                   "golden_customers": [("id", "bigint", True)],
                   "golden_members": [("record_id", "bigint", True), ("valid_from", "timestamptz", True),
                                      ("golden_id", "bigint", True), ("valid_to", "timestamptz", False),
                                      ("how", "text", True)]},
        "pk": {"persons": ["id"], "mdm_records": ["id"], "person_records": ["record_id"],
               "golden_customers": ["id"], "golden_members": ["record_id", "valid_from"]},
        "rows": {"persons": [[1], [2]],
                 "mdm_records": [[100000001, "sto-data-v1", "customers", "1"],
                                 [100000002, "sto-data-v1", "customers", "2"],
                                 [200000001, "bnk-data-v1", "clients", "1"],
                                 [900000001, None, None, "s1"]],
                 "person_records": [[100000001, 1, "own", None], [200000001, 1, "bank_store_ref", "10"],
                                    [100000002, 2, "own", None], [900000001, 2, "support", None]],
                 "golden_customers": [[1], [2]],
                 "golden_members": [[100000001, 1759276800, 1, None, "new"], [200000001, 1759276800, 1, None, "auto"],
                                    [100000002, 1759276800, 2, None, "new"]]},
    },
}


def link(id_, fd, ft, fc, td, tt, tc, kind, world, obj="", arc="", orphans="", key_rule="", when="", slice_="touch",
         card="N:1", note="связь"):
    row = dict(id=id_, from_dataset=fd, from_table=ft, from_columns=fc, to_dataset=td, to_table=tt, to_columns=tc,
               kind=kind, key_rule=key_rule, when=when, slice=slice_, cardinality=card, world=world, object=obj, arc=arc,
               orphans=orphans, note=note)
    return [row[c] for c in world_db.COLUMNS]


LINKS = [
    link("sto.customers.city_id>wld.cities", "sto", "customers", "city_id", "wld", "cities", "id", "fk_input", "fk",
         "x_sto_customers_city_id__wld_cities", orphans="0", note="город клиента"),
    link("bnk.clients.city_id>wld.cities", "bnk", "clients", "city_id", "wld", "cities", "id", "fk_input", "fk",
         "x_bnk_clients_city_id__wld_cities", orphans="0", note="город клиента банка"),
    link("bnk.ops.reference>sto.orders", "bnk", "ops", "reference", "sto", "orders", "id", "fk_input", "bridge",
         "bridge.bnk_ops", "sto_orders_id", "full", when="merchant_id=1 kind=purchase|refund",
         note="номер заказа; опечатки заложены"),
    link("bnk.ops.reference>sto.customers", "bnk", "ops", "reference", "sto", "customers", "id", "fk_input", "bridge",
         "bridge.bnk_ops", "sto_customers_id", "full", key_rule="strip:c", when="merchant_id>merchants.mcc=7941",
         note="клиент по номеру c<id>"),
    link("sup.mdm_records.source_key>sto.customers", "sup", "mdm_records", "source_key", "sto", "customers", "id",
         "fk_input", "bridge", "bridge.sup_mdm_records", "sto_customers_id", "0",
         when="dataset=sto-data-v1 source_table=customers", card="1:1", note="запись клиента магазина"),
    link("sup.mdm_records.source_key>bnk.clients", "sup", "mdm_records", "source_key", "bnk", "clients", "id",
         "fk_input", "bridge", "bridge.sup_mdm_records", "bnk_clients_id", "0",
         when="dataset=bnk-data-v1 source_table=clients", card="1:1", note="запись клиента банка"),
    link("bnk.clients.id>sto.customers~truth", "bnk", "clients", "id", "sto", "customers", "id", "truth_sup", "mdm",
         "mdm.truth_bnk mdm.truth_sto", slice_="none", note="один человек в двух брендах"),
    link("sup.person_records.bank_store_ref>bnk.clients", "sup", "person_records", "record_id person_id evidence", "bnk",
         "clients", "id", "truth_sup", "mdm", "mdm.truth_bnk", when="evidence=bank_store_ref", slice_="none",
         note="доказательство — номер заказа"),
    link("bnk.clients.id>sto.customers~rule", "bnk", "clients", "id", "sto", "customers", "id", "semantic", "task",
         slice_="none", note="ключа нет — по правилу"),
]


def ddl(code, spec):
    t = [f"-- {code}-data-v1 — таблицы (поддельные, для тестов)"]
    for name, cols in spec["tables"].items():
        t.append(f"CREATE TABLE {name} (")
        w = max(len(c) for c, _, _ in cols)
        t.append(",\n".join(f"    {c.ljust(w)} {typ}{' NOT NULL' if nn else ''}" for c, typ, nn in cols))
        t.append(");")
    c = [f"-- {code}-data-v1 — ключи"]
    for name, pk in spec["pk"].items():
        c.append(f"ALTER TABLE {name} ADD CONSTRAINT {name}_pkey PRIMARY KEY ({', '.join(pk)});")
    for (t1, c1, t2, c2) in spec.get("fk", []):
        c.append(f"ALTER TABLE {t1} ADD CONSTRAINT {t1}_{c1}_fkey FOREIGN KEY ({c1}) REFERENCES {t2} ({c2});")
        c.append(f"CREATE INDEX {t1}_{c1}_idx ON {t1} ({c1});")
    return "\n".join(t) + "\n", "\n".join(c) + "\n"


def tsv(cols, rows):
    out = "\t".join(c for c, _, _ in cols) + "\n"
    for r in rows:
        out += "\t".join("" if v is None else str(v) for v in r) + "\n"
    return out.encode("utf-8")


def loader(spec):
    """load-postgres.psql как у ядра: временная таблица, \\copy FROM PROGRAM gzip, моменты — to_timestamp."""
    out = ["\\set ON_ERROR_STOP 1"]
    for name, cols in spec["tables"].items():
        stage = "_load_" + name
        defs = ", ".join(f"{c} {'bigint' if typ == 'timestamptz' else typ}" for c, typ, _ in cols)
        sel = ", ".join(f"to_timestamp({c})" if typ == "timestamptz" else c for c, typ, _ in cols)
        out += [f"CREATE TEMP TABLE {stage} ({defs});",
                f"\\copy {stage} FROM PROGRAM 'gzip -dc {name}.tsv.gz' WITH (FORMAT text, HEADER true, NULL '')",
                f"INSERT INTO {name} SELECT {sel} FROM {stage};", f"DROP TABLE {stage};"]
    return "\n".join(out) + "\n"


def make_repo(root, links=LINKS, world=WORLD):
    for code, spec in world.items():
        d = root / code / "schema"
        d.mkdir(parents=True)
        lines = [f"code={code}", f"title=Набор {code}", f"version={code}-data-v1", "inputs=" + " ".join(spec["inputs"])]
        for i in spec["inputs"]:
            lines += [f"input.{i}.file={i}.tsv.gz", f"input.{i}.release={i}-data-v1", f"input.{i}.sha256_tsv={SUM}"]
        (root / code / "dataset.properties").write_text("\n".join(lines) + "\n", encoding="utf-8")
        t, c = ddl(code, spec)
        (d / "schema-tables.sql").write_text(t, encoding="utf-8")
        (d / "schema-constraints.sql").write_text(c, encoding="utf-8")
    (root / "world").mkdir()
    write_links(root, links)
    (root / "world" / "pg-check.sql").write_text(
        "select 'нарушений: клиентов без города — ' || count(*) from sto.customers c "
        "where c.city_id is not null and not exists (select 1 from wld.cities w where w.id = c.city_id);\n"
        "select 'нарушений: точек без операций, операций без точки — ' || (select count(*) from bnk.merchants m "
        "where not exists (select 1 from bnk.ops o where o.merchant_id = m.id)) || ', ' || (select count(*) from bnk.ops o "
        "where not exists (select 1 from bnk.merchants m where m.id = o.merchant_id));\n"
        "select 'справка: операций в мосте — ' || count(*) from bridge.bnk_ops;\n", encoding="utf-8")


def write_links(root, links):
    buf = io.StringIO()
    w = csv.writer(buf, lineterminator="\n")
    w.writerow(world_db.COLUMNS)
    w.writerows(links)
    (root / "world" / "links.csv").write_text(buf.getvalue(), encoding="utf-8")


def make_release(dirpath, code, spec, profile="full", rows=None):
    """Выпуск набора: таблицы .tsv.gz, manifest.json, DDL и загрузчик."""
    dirpath.mkdir(parents=True)
    files = []
    for name, cols in spec["tables"].items():
        data = tsv(cols, (rows or spec["rows"]).get(name, []))
        (dirpath / f"{name}.tsv.gz").write_bytes(gzip.compress(data, mtime=0))
        files.append({"name": f"{name}.tsv.gz", "table": name, "rows": data.count(b"\n") - 1,
                      "sha256_tsv": hashlib.sha256(data).hexdigest()})
    t, c = ddl(code, spec)
    (dirpath / "schema-tables.sql").write_text(t, encoding="utf-8")
    (dirpath / "schema-constraints.sql").write_text(c, encoding="utf-8")
    (dirpath / "load-postgres.psql").write_text(loader(spec), encoding="utf-8")
    m = {"version": f"{code}-data-v1", "profile": profile, "files": files}
    (dirpath / "manifest.json").write_text(json.dumps(m, ensure_ascii=False, indent=1), encoding="utf-8")
    return m


# ---------------------------------------------------------------------------------------------------- без Postgres

class OfflineTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        make_repo(self.root)

    def tearDown(self):
        self.tmp.cleanup()

    def run_cmd(self, *argv):
        out = io.StringIO()
        code = world_db.main(list(argv), root=self.root, out=out)
        return code, out.getvalue()

    def test_ddl_parse(self):
        t = world_db.parse_ddl("CREATE TABLE a (\n    id      integer NOT NULL,\n    v       numeric(14,2),\n"
                               "    w       double precision NOT NULL\n);\n",
                               "ALTER TABLE a ADD CONSTRAINT a_pkey PRIMARY KEY (id);\n"
                               "ALTER TABLE a ADD CONSTRAINT a_v_key UNIQUE (v, w);\n"
                               "CREATE INDEX a_w_idx ON a (w);\n")["a"]
        self.assertEqual(t.columns, {"id": "integer", "v": "numeric(14,2)", "w": "double precision"})
        self.assertEqual(t.notnull, {"id", "w"})
        self.assertEqual(t.pk, ["id"])
        self.assertEqual(t.uniques, [["v", "w"]])
        self.assertEqual(t.index_first, {"id", "v", "w"})

    def test_names_fit_63_bytes(self):
        self.assertEqual(world_db.fk_name("bnk", "clients", ["city_id"], "wld", "cities"),
                         "x_bnk_clients_city_id__wld_cities")
        long = world_db.pg_name("x_" + "очень_длинное_имя_" * 4)
        self.assertLessEqual(len(long.encode("utf-8")), 63)
        self.assertEqual(long, world_db.pg_name("x_" + "очень_длинное_имя_" * 4))
        self.assertNotEqual(long, world_db.pg_name("x_" + "очень_длинное_имя_" * 4 + "2"))

    def test_links_ok_and_sql_deterministic(self):
        code, out = self.run_cmd("links")
        self.assertEqual(code, 0, out)
        self.assertIn("мостов 2: bnk_ops, sup_mdm_records", out)
        code, out = self.run_cmd("sql")
        self.assertEqual(code, 0, out)
        first = (self.root / "world" / "world-links.sql").read_bytes()
        code, out = self.run_cmd("sql", "--check")
        self.assertEqual(code, 0, out)
        self.run_cmd("sql", "--out", str(self.root / "again.sql"))
        self.assertEqual(first, (self.root / "again.sql").read_bytes())
        self.assertNotIn(b"\r", first)
        (self.root / "world" / "world-links.sql").write_text("устарел", encoding="utf-8")
        code, out = self.run_cmd("sql", "--check")
        self.assertEqual(code, 1)
        self.assertIn("устарел", out)

    def test_bridge_sql_shapes(self):
        self.run_cmd("sql")
        sql = (self.root / "world" / "world-links.sql").read_text(encoding="utf-8")
        self.assertIn("CASE WHEN s.reference ~ '^[0-9]{1,18}$' THEN s.reference::bigint END", sql)
        self.assertIn("CASE WHEN left(s.reference, 1) = 'c' AND substr(s.reference, 2) ~ '^[0-9]{1,18}$' "
                      "THEN substr(s.reference, 2)::bigint END", sql)
        self.assertIn("s.merchant_id = 1 AND s.kind IN ('purchase', 'refund') AND s.reference IS NOT NULL", sql)
        self.assertIn("FROM bnk.ops s JOIN bnk.merchants v1 ON v1.id = s.merchant_id", sql)
        self.assertIn("v1.mcc = '7941'", sql)
        self.assertIn("CHECK (num_nonnulls(sto_orders_id, sto_customers_id) = 1)", sql)
        self.assertIn("CREATE INDEX xi_bridge_bnk_ops_sto_orders_id ON bridge.bnk_ops (sto_orders_id) "
                      "WHERE sto_orders_id IS NOT NULL;", sql)
        # индекс под FK — только где столбец не первый ни в одном индексе набора
        self.assertIn("CREATE INDEX xi_sto_customers_city_id ON sto.customers (city_id);", sql)
        self.assertIn("SELECT meta.fk('sto.customers.city_id>wld.cities', 'ALTER TABLE sto.customers ADD CONSTRAINT "
                      "x_sto_customers_city_id__wld_cities FOREIGN KEY (city_id) REFERENCES wld.cities (id)');", sql)

    def test_key_rule_re(self):
        links = [list(r) for r in LINKS]
        i = world_db.COLUMNS.index
        links[2][i("key_rule")] = "re:^o([0-9]{1,9})$"
        write_links(self.root, links)
        self.assertEqual(self.run_cmd("sql")[0], 0)
        sql = (self.root / "world" / "world-links.sql").read_text(encoding="utf-8")
        self.assertIn("t.id = (regexp_match(s.reference, '^o([0-9]{1,9})$'))[1]::bigint", sql)

    def bad(self, i, col, value, expect):
        links = [list(r) for r in LINKS]
        links[i][world_db.COLUMNS.index(col)] = value
        write_links(self.root, links)
        code, out = self.run_cmd("links")
        self.assertEqual(code, 1, out)
        self.assertIn(expect, out)

    def test_links_problems(self):
        self.bad(0, "from_columns", "town_id", "нет столбца sto.customers.town_id")
        self.bad(0, "to_columns", "name", "нет PK или UNIQUE на (name)")
        self.bad(0, "object", "x_other", "имя ключа x_sto_customers_city_id__wld_cities")
        self.bad(0, "key_rule", "strip:x", "у fk when, key_rule, arc пусты")
        self.bad(2, "when", "merchant_id", "when: «merchant_id»")
        self.bad(2, "when", "shop=1", "when shop — нет столбца")
        self.bad(3, "when", "merchant_id>shops.mcc=1", "нет справочника")
        self.bad(2, "key_rule", "split:-:2", "key_rule: «split:-:2»")
        self.bad(2, "key_rule", "re:^(.+)$", "группы — только")
        self.bad(2, "key_rule", "re:^([0-9]{1,9})-([0-9]{1,9})$", "групп 2, столбцов цели 1")
        self.bad(2, "arc", "orders_id", "arc=orders_id — sto_orders_id")
        self.bad(2, "orphans", "some", "orphans=some — 0 или full")
        self.bad(3, "slice", "none", "slice touch или check")
        self.bad(3, "slice", "maybe", "slice=maybe — touch, check или none")
        self.bad(6, "to_table", "orders", "mdm — нужна запись бренда sto.orders")
        self.bad(8, "note", "", "нет note")

    def test_header_must_match(self):
        (self.root / "world" / "links.csv").write_text("id,from_dataset\n", encoding="utf-8")
        code, out = self.run_cmd("links")
        self.assertEqual(code, 1)
        self.assertIn("заголовок", out)

    def test_link_must_look_back_in_graph(self):
        links = [list(r) for r in LINKS] + [link("wld.cities.id>sto.customers", "wld", "cities", "id", "sto",
                                                 "customers", "id", "fk_input", "fk", "x_wld_cities_id__sto_customers",
                                                 orphans="0", note="вперёд по графу")]
        write_links(self.root, links)
        code, out = self.run_cmd("links")
        self.assertEqual(code, 1)
        self.assertIn("цель sto — не раньше wld по графу", out)

    def test_internal_names(self):
        self.assertEqual(world_db.internal_names("Город клиента, номер заказа; bridge.bnk_ops"), 0)
        word = "zqxwvut"
        saved = set(world_db.NAMES_LATIN)
        try:
            world_db.NAMES_LATIN.add(hashlib.sha256(word[:5].encode()).hexdigest()[:16])
            self.assertEqual(world_db.internal_names(f"текст {word}s"), 1)
        finally:
            world_db.NAMES_LATIN.clear()
            world_db.NAMES_LATIN.update(saved)

    def test_real_links_are_valid(self):
        """Опись репозитория — против DDL двенадцати выпусков в git; world-links.sql — как из описи."""
        out = io.StringIO()
        self.assertEqual(world_db.main(["links"], out=out), 0, out.getvalue())
        out = io.StringIO()
        self.assertEqual(world_db.main(["sql", "--check"], out=out), 0, out.getvalue())


# ---------------------------------------------------------------------------------------------------- с Postgres

def free_port():
    s = socket.socket()
    s.bind(("127.0.0.1", 0))
    p = s.getsockname()[1]
    s.close()
    return p


@unittest.skipUnless((PG_BIN / "initdb").exists() and shutil.which("gzip"), "нет Postgres 16 или gzip")
class PostgresTest(unittest.TestCase):
    """Временный кластер на класс; база — на тест. Под root кластер поднимается в пространстве имён пользователя."""

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.dir = Path(cls.tmp.name)
        cls.port = free_port()
        wrap = ["unshare", "--user", "--map-user=1000", "--map-group=1000"] if os.geteuid() == 0 else []
        subprocess.run(wrap + [str(PG_BIN / "initdb"), "-D", str(cls.dir / "data"), "-U", "tester", "-E", "UTF8",
                               "--locale=C.UTF-8", "-A", "trust"], check=True, capture_output=True)
        subprocess.run(wrap + [str(PG_BIN / "pg_ctl"), "-D", str(cls.dir / "data"), "-l", str(cls.dir / "log"), "-w",
                               "-o", f"-k '' -c listen_addresses=127.0.0.1 -p {cls.port} -c fsync=off", "start"],
                       check=True, capture_output=True)
        cls.env = dict(os.environ, PGHOST="127.0.0.1", PGPORT=str(cls.port), PGUSER="tester",
                       PATH=f"{PG_BIN}{os.pathsep}{os.environ.get('PATH', '')}")
        cls.n = 0

    @classmethod
    def tearDownClass(cls):
        pid = int((cls.dir / "data" / "postmaster.pid").read_text().split()[0])
        os.kill(pid, 2)
        for _ in range(100):
            if not (cls.dir / "data" / "postmaster.pid").exists():
                break
            time.sleep(0.1)
        cls.tmp.cleanup()

    def setUp(self):
        type(self).n += 1
        self.db = f"w{self.n}"
        self.root = self.dir / f"repo{self.n}"
        self.root.mkdir()
        make_repo(self.root)

    def psql(self, *args, sql=None, cwd=None, ok=True, options=None):
        env = dict(self.env)
        if options:
            env["PGOPTIONS"] = options
        r = subprocess.run(["psql", "-X", "-q", "-v", "ON_ERROR_STOP=1", "-d", self.db, "-At", *args], input=sql,
                           capture_output=True, text=True, encoding="utf-8", env=env, cwd=cwd)
        if ok:
            self.assertEqual(r.returncode, 0, r.stderr)
        return r

    def q(self, sql):
        return [line.split("|") for line in self.psql(sql=sql).stdout.splitlines()]

    def prepare(self, mode="full"):
        out = io.StringIO()
        self.assertEqual(world_db.main(["sql"], root=self.root, out=out), 0, out.getvalue())
        self.sql = str(self.root / "world" / "world-links.sql")
        subprocess.run(["createdb", self.db], check=True, env=self.env)
        self.psql("-v", "part=prepare", "-f", self.sql)
        self.psql(sql=f"select meta.start('{mode}', '{mode}')")

    def build(self, mode="full", profiles=None, data=None, slice_doc=None, fail_part=None):
        """Загрузка как у world/load-world.sh: prepare → start → [slice] → по набору: схема, три файла, register_release,
        часть набора → world. fail_part — часть, на которой ждём остановку: тогда — её stderr."""
        self.prepare(mode)
        if slice_doc is not None:
            self.psql(sql=f"select meta.register_slice($j${json.dumps(slice_doc)}$j$::jsonb)")
        for code in ["wld", "sto", "bnk", "sup"]:
            spec = WORLD[code]
            profile = (profiles or {}).get(code, "full")
            rows = (data or {}).get(code)
            full = make_release(self.root / "rel" / code / "full", code, spec, rows=rows if profile == "full" else None)
            rel = self.root / "rel" / code / "full"
            if profile != "full":
                rel = self.root / "rel" / code / profile
                make_release(rel, code, spec, profile, rows)
            self.psql(sql=f"create schema {code}")
            self.psql("-f", "schema-tables.sql", "-f", "load-postgres.psql", "-f", "schema-constraints.sql", cwd=rel,
                      options=f"-csearch_path={code}")
            m = (rel / "manifest.json").read_text(encoding="utf-8")
            self.psql(sql=f"select meta.register_release('{code}', $j${m}$j$::jsonb, $j${json.dumps(full)}$j$::jsonb)")
            r = self.psql("-v", f"part={code}", "-f", self.sql, ok=fail_part != code)
            if fail_part == code:
                self.assertNotEqual(r.returncode, 0)
                return r.stderr
        r = self.psql("-v", "part=world", "-f", self.sql, ok=fail_part != "world")
        if fail_part == "world":
            self.assertNotEqual(r.returncode, 0)
            return r.stderr
        self.psql(sql="ANALYZE")
        return None

    def report(self):
        return {r[0]: r[1:] for r in self.q("select link_id, status, coalesce(rows_from::text, ''), "
                                            "coalesce(found::text, ''), coalesce(orphans::text, ''), "
                                            "coalesce(constraint_name, '') from meta.link_report")}

    def test_full_mode(self):
        self.build("full")
        rep = self.report()
        self.assertEqual(rep["sto.customers.city_id>wld.cities"][:4], ["validated", "3", "3", "0"])
        self.assertEqual(rep["bnk.clients.city_id>wld.cities"][0], "validated")
        # мост: точка 1, purchase и refund с ключом — 4 строки, 2 найдено, 2 сироты (99 и x1) — допуск full;
        # cash (12) и пустой reference — не ссылка
        self.assertEqual(rep["bnk.ops.reference>sto.orders"][:4], ["bridge", "4", "2", "2"])
        self.assertEqual(rep["bnk.ops.reference>sto.customers"][:4], ["bridge", "2", "1", "1"])
        self.assertEqual(rep["sup.mdm_records.source_key>sto.customers"][:4], ["bridge", "2", "2", "0"])
        self.assertEqual(rep["bnk.clients.id>sto.customers~truth"][:3], ["mdm", "1", "1"])
        self.assertEqual(rep["sup.person_records.bank_store_ref>bnk.clients"][:3], ["mdm", "1", "1"])
        self.assertEqual(rep["bnk.clients.id>sto.customers~rule"][0], "task")
        self.assertEqual(self.q("select link_id, key from meta.link_orphans order by 1, 2"),
                         [["bnk.ops.reference>sto.customers", "c9"], ["bnk.ops.reference>sto.orders", "99"],
                          ["bnk.ops.reference>sto.orders", "x1"]])
        self.assertEqual(self.q("select id, sto_orders_id, sto_customers_id from bridge.bnk_ops order by id"),
                         [["1", "10", ""], ["2", "11", ""], ["5", "", "1"]])
        self.assertEqual(self.q("select record_id, person_id, sto_customers_id from mdm.truth_sto order by 1"),
                         [["100000001", "1", "1"], ["100000002", "2", "2"]])
        self.assertEqual(self.q("select record_id, golden_id, bnk_clients_id, how from mdm.golden_bnk"),
                         [["200000001", "1", "1", "auto"]])
        # ключи стоят: проверенные; мост — исключающая дуга; удалить город, на который ссылаются, — нельзя
        self.assertEqual(self.q("select conname, convalidated from pg_constraint where conname like 'x\\_%' "
                                "and conrelid = 'sto.customers'::regclass"),
                         [["x_sto_customers_city_id__wld_cities", "t"]])
        r = self.psql(sql="insert into bridge.bnk_ops values (8, 10, 1)", ok=False)
        self.assertIn("bnk_ops_one_check", r.stderr)
        r = self.psql(sql="delete from wld.cities where id = 1", ok=False)
        self.assertIn("x_sto_customers_city_id__wld_cities", r.stderr)
        self.assertEqual(self.q("select key, value from meta.settings where key in ('mode', 'profile') order by 1"),
                         [["mode", "full"], ["profile", "full"]])
        self.assertEqual(self.q("select code, profile, tables, rows from meta.releases order by code"),
                         [["bnk", "full", "3", "14"], ["sto", "full", "2", "7"], ["sup", "full", "5", "15"],
                          ["wld", "full", "1", "3"]])
        # самопроверки базы — тем же psql, что у CI
        out = io.StringIO()
        env_save = dict(os.environ)
        os.environ.update(self.env, PGOPTIONS="-c TimeZone=Asia/Tokyo")  # пояс машины на вывод не влияет
        try:
            self.assertEqual([["UTC"]], world_db.psql(self.db, "show timezone"))
            code = world_db.main(["check", "--db", self.db, "--save", str(self.root / "pg.txt"), "--save-report",
                                  str(self.root / "link_report.tsv")], root=self.root, out=out)
            exp = self.root / "expected"
            exp.mkdir()
            (exp / "pg-check.txt").write_text((self.root / "pg.txt").read_text(encoding="utf-8"), encoding="utf-8")
            rep = (self.root / "link_report.tsv").read_text(encoding="utf-8")
            (exp / "link_report.tsv").write_text(rep, encoding="utf-8")
            again = io.StringIO()
            self.assertEqual(world_db.main(["check", "--db", self.db, "--expected", str(exp)], root=self.root,
                                           out=again), 0, again.getvalue())
            self.assertIn("отчёт связей (статус, строк, найдено, сирот) — как", again.getvalue())
            (exp / "link_report.tsv").write_text(rep.replace("bridge\t4\t2\t2", "bridge\t4\t3\t1"), encoding="utf-8")
            again = io.StringIO()
            self.assertEqual(world_db.main(["check", "--db", self.db, "--expected", str(exp)], root=self.root,
                                           out=again), 1)
        finally:
            os.environ.clear()
            os.environ.update(env_save)
        self.assertEqual(code, 0, out.getvalue())
        self.assertIn("ОБЩАЯ БАЗА В ПОРЯДКЕ", out.getvalue())
        self.assertEqual((self.root / "pg.txt").read_text(encoding="utf-8"),
                         "нарушений: клиентов без города — 0\nнарушений: точек без операций, операций без точки — "
                         "0, 0\nсправка: операций в мосте — 3\n")

    def test_not_valid_when_designed(self):
        """Допуск full у внешнего ключа: сирота заложена — ключ NOT VALID, новые строки проверяются."""
        links = [list(r) for r in LINKS]
        links[0][world_db.COLUMNS.index("orphans")] = "full"
        write_links(self.root, links)
        data = {"sto": {"customers": [[1, 1], [2, 2], [3, 9], [4, 3]], "orders": WORLD["sto"]["rows"]["orders"]}}
        self.build("full", data=data)
        self.assertEqual(self.report()["sto.customers.city_id>wld.cities"][:4], ["not_valid", "4", "3", "1"])
        self.assertEqual(self.q("select convalidated from pg_constraint where conname = "
                                "'x_sto_customers_city_id__wld_cities'"), [["f"]])
        r = self.psql(sql="insert into sto.customers values (5, 8)", ok=False)
        self.assertIn("x_sto_customers_city_id__wld_cities", r.stderr)

    def test_orphan_not_allowed_stops(self):
        data = {"bnk": dict(WORLD["bnk"]["rows"], clients=[[1, 1], [2, 77]])}
        err = self.build("full", data=data, fail_part="bnk")
        self.assertIn("связь bnk.clients.city_id>wld.cities: сирот 1 — по описи их не бывает", err)

    def test_slice_mode_expected_orphans(self):
        doc = {"links": {"bnk.ops.reference>sto.orders": {"rows_from": 4, "found": 2, "orphans": 2},
                         "bnk.ops.reference>sto.customers": {"orphans": 1}}}
        self.build("slice", slice_doc=doc)
        self.assertEqual(self.report()["bnk.ops.reference>sto.orders"][:4], ["bridge", "4", "2", "2"])
        self.assertEqual(self.q("select count(*) from meta.slice"), [["1"]])

    def test_slice_mode_more_orphans_stops(self):
        doc = {"links": {"bnk.ops.reference>sto.orders": {"orphans": 1},
                         "bnk.ops.reference>sto.customers": {"orphans": 1}}}
        err = self.build("slice", slice_doc=doc, fail_part="world")
        self.assertIn("связь bnk.ops.reference>sto.orders: сирот 2, в slice.json — 1", err)

    def test_slice_mode_fewer_orphans_stops(self):
        """Меньше сирот, чем в slice.json, — тоже стоп (в обе стороны): строки среза или цель — не те."""
        doc = {"links": {"bnk.ops.reference>sto.orders": {"orphans": 3},
                         "bnk.ops.reference>sto.customers": {"orphans": 1}}}
        err = self.build("slice", slice_doc=doc, fail_part="world")
        self.assertIn("связь bnk.ops.reference>sto.orders: сирот 2, в slice.json — 3", err)

    def fk_full(self, orphans, fail):
        """Внешний ключ с допуском full: в базе одна сирота (город 9), в slice.json — orphans."""
        links = [list(r) for r in LINKS]
        links[0][world_db.COLUMNS.index("orphans")] = "full"
        write_links(self.root, links)
        data = {"sto": {"customers": [[1, 1], [2, 2], [3, 9], [4, 3]], "orders": WORLD["sto"]["rows"]["orders"]}}
        doc = {"links": {"sto.customers.city_id>wld.cities": {"orphans": orphans},
                         "bnk.ops.reference>sto.orders": {"orphans": 2},
                         "bnk.ops.reference>sto.customers": {"orphans": 1}}}
        return self.build("slice", slice_doc=doc, data=data, fail_part="sto" if fail else None)

    def test_slice_mode_fk_orphans_equal(self):
        self.fk_full(1, False)
        self.assertEqual(self.report()["sto.customers.city_id>wld.cities"][:4], ["not_valid", "4", "3", "1"])

    def test_slice_mode_fk_more_orphans_stops(self):
        self.assertIn("связь sto.customers.city_id>wld.cities: сирот 1, в slice.json — 0", self.fk_full(0, True))

    def test_slice_mode_fk_fewer_orphans_stops(self):
        self.assertIn("связь sto.customers.city_id>wld.cities: сирот 1, в slice.json — 2", self.fk_full(2, True))

    def test_slice_mode_policy_zero_but_expected(self):
        """В описи сирот не бывает и в базе их нет, а в slice.json они есть — стоп: висевшие в full строки пропали."""
        doc = {"links": {"sto.customers.city_id>wld.cities": {"orphans": 1}}}
        err = self.build("slice", slice_doc=doc, fail_part="sto")
        self.assertIn("связь sto.customers.city_id>wld.cities: сирот 0, в slice.json — 1", err)

    def test_bridge_rows_without_arc_are_counted(self):
        """Строка, которая не подошла ни одной дуге (условию или правилу ключа), — в meta.bridge_report, не сирота."""
        self.build("full")
        # ключ заполнен у 8 операций: точка 1 (purchase, refund) — 4, точка клуба с c<id> — 2; без дуги — zz и cash 12
        self.assertEqual(self.q("select * from meta.bridge_report order by 1"),
                         [["bnk_ops", "bnk.ops.reference", "8", "6", "2"],
                          ["sup_mdm_records", "sup.mdm_records.source_key", "4", "3", "1"]])
        self.assertEqual(self.real_check("в две дуги"), ["0"])
        self.assertEqual(self.real_check("не подошли ни одной дуге"), ["2", "1"])

    def test_bridge_key_rule_not_matching_is_no_arc(self):
        """Точка клуба, а ключ без префикса c — не ссылка на клиента: строка без дуги, не сирота."""
        ops = [r for r in WORLD["bnk"]["rows"]["ops"] if r[0] != 6] + [[6, 2, "purchase", "9"]]
        self.build("full", data={"bnk": dict(WORLD["bnk"]["rows"], ops=ops)})
        self.assertEqual(self.report()["bnk.ops.reference>sto.customers"][:4], ["bridge", "1", "1", "0"])
        self.assertEqual(self.q("select rows_total, rows_in_arcs, rows_no_arc from meta.bridge_report "
                                "where bridge = 'bnk_ops'"), [["8", "5", "3"]])

    def test_link_numbers_against_slice_json(self):
        """Строк «откуда» и найдено у каждой связи — как насчитал инструмент среза; другое число или связи нет — видно."""
        n = {"sto.customers.city_id>wld.cities": (3, 3, 0), "bnk.clients.city_id>wld.cities": (2, 2, 0),
             "bnk.ops.reference>sto.orders": (4, 2, 2), "bnk.ops.reference>sto.customers": (2, 1, 1),
             "sup.mdm_records.source_key>sto.customers": (2, 2, 0), "sup.mdm_records.source_key>bnk.clients": (1, 1, 0)}
        doc = {"links": {k: dict(zip(("rows_from", "found", "orphans"), v)) for k, v in n.items()}}
        self.build("slice", slice_doc=doc)
        self.assertEqual(self.real_check("насчитал инструмент среза"), ["0, 0"])
        doc["links"]["bnk.clients.city_id>wld.cities"].update(rows_from=5, found=5)
        del doc["links"]["sup.mdm_records.source_key>bnk.clients"]
        self.psql(sql=f"update meta.slice set doc = $j${json.dumps(doc)}$j$::jsonb")
        self.assertEqual(self.real_check("насчитал инструмент среза"), ["1, 1"])

    def real_check(self, part):
        """Настоящие строки world/pg-check.sql, где есть part, — на поддельной базе; значения после последнего « — »."""
        lines = [x for x in (world_db.ROOT / "world" / "pg-check.sql").read_text(encoding="utf-8").splitlines()
                 if x.startswith("select ") and part in x]
        self.assertEqual(len(lines), 1, part)
        return [r[0].rsplit(" — ", 1)[-1] for r in self.q(lines[0])]

    def test_slice_members_against_truth(self):
        """Инварианты «срез ↔ истина»: у зёрен — те же люди и те же записи, вместе с профилем поддержки; у касаний строк
        истины нет; каждая поломка видна."""
        doc = {"links": {"bnk.ops.reference>sto.orders": {"orphans": 2}, "bnk.ops.reference>sto.customers": {"orphans": 1}}}
        self.build("slice", slice_doc=doc)
        members = ("insert into slice.slice_persons values (1, 0.001, 4, 2, 'seed'), (2, 0.002, 1, 1, 'seed'), "
                   "(7, 0.5, 1, 1, 'touch');"
                   "insert into slice.slice_records values (100000001, 'sto-data-v1', 'customers', '1', 1, 'seed'), "
                   "(200000001, 'bnk-data-v1', 'clients', '1', 1, 'seed'), "
                   "(100000002, 'sto-data-v1', 'customers', '2', 2, 'seed'), (900000001, null, null, 's1', 2, 'seed'), "
                   "(100000003, 'sto-data-v1', 'customers', '3', 7, 'touch');")
        persons, sets, same, support = ("без строки sup.persons", "не одни и те же", "без строки sup.mdm_records",
                                        "не у профиля поддержки")
        checks = {persons: ["0"], sets: ["0, 0"], same: ["0, 0"], support: ["0, 0"]}
        self.psql(sql=members)
        for part, want in checks.items():
            self.assertEqual(self.real_check(part), want, part)
        breaks = [
            ("insert into slice.slice_persons values (8, 0.003, 1, 1, 'seed')", persons, "1"),
            ("delete from slice.slice_records where record_id = 900000001", sets, "1, 0"),
            ("insert into slice.slice_records values (100000009, 'sto-data-v1', 'customers', '9', 2, 'seed')", sets, "0, 1"),
            ("insert into slice.slice_records values (100000009, 'sto-data-v1', 'customers', '9', 2, 'seed')", same, "1, 0"),
            ("update slice.slice_records set source_key = '5' where record_id = 100000001", same, "0, 1"),
            ("update slice.slice_records set dataset = null, source_table = null where record_id = 100000003", support, "1, 0"),
            ("update slice.slice_records set dataset = 'x', source_table = 'y' where record_id = 900000001", support, "0, 1"),
        ]
        for sql, part, want in breaks:
            self.psql(sql="truncate slice.slice_records, slice.slice_persons;" + members)
            self.psql(sql=sql)
            self.assertEqual(self.real_check(part), [want], sql)
        # набор без таблицы и таблица без набора — не бывает
        for vals in ("'sto-data-v1', null", "null, 'customers'"):
            r = self.psql(sql=f"insert into slice.slice_records values (100000010, {vals}, '1', 1, 'seed')", ok=False)
            self.assertIn("slice_records_dataset_check", r.stderr)

    def test_slice_mode_missing_number_stops(self):
        err = self.build("slice", slice_doc={"links": {}}, fail_part="world")
        self.assertIn("в slice.json числа нет", err)

    def test_slice_unknown_link_rejected(self):
        self.prepare("slice")
        r = self.psql(sql="select meta.register_slice('{\"links\": {\"нет.такой\": {\"orphans\": 0}}}'::jsonb)", ok=False)
        self.assertIn("связей нет в описи: нет.такой", r.stderr)

    def test_slice_json_only_in_slice_mode(self):
        self.prepare("full")
        r = self.psql(sql="select meta.register_slice('{\"links\": {}}'::jsonb)", ok=False)
        self.assertIn("только в режиме slice", r.stderr)

    def test_profile_mode_links_only_reference_tables(self):
        """Терпимо: sto — профиль small (заказы не как в full) — мост на sto.orders не ставится, ключи на «Мир» и на
        клиентов (таблица та же, что в full) — ставятся; сироты допуска 0 — не стоп."""
        small = {"customers": WORLD["sto"]["rows"]["customers"], "orders": [[10, 1]]}
        data = {"sto": small, "bnk": dict(WORLD["bnk"]["rows"], clients=[[1, 1], [2, 77]])}
        self.build("profile", profiles={"sto": "small", "bnk": "small"}, data=data)
        rep = self.report()
        self.assertEqual(rep["bnk.ops.reference>sto.orders"][0], "not_linked")
        self.assertEqual(rep["bnk.ops.reference>sto.customers"][0], "bridge")
        self.assertEqual(rep["sto.customers.city_id>wld.cities"][0], "validated")
        self.assertEqual(rep["bnk.clients.city_id>wld.cities"][:4], ["not_valid", "2", "1", "1"])
        self.assertEqual(rep["bnk.clients.id>sto.customers~truth"][0], "mdm")
        self.assertEqual(self.q("select table_name, same_as_full from meta.tables where schema_name = 'sto' order by 1"),
                         [["customers", "t"], ["orders", "f"]])

    def test_wld_must_be_full(self):
        self.prepare("profile")
        rel = self.root / "rel" / "wld"
        m = make_release(rel, "wld", WORLD["wld"], profile="small")
        self.psql(sql="create schema wld")
        self.psql("-f", "schema-tables.sql", "-f", "load-postgres.psql", cwd=rel, options="-csearch_path=wld")
        r = self.psql(sql=f"select meta.register_release('wld', $j${json.dumps(m)}$j$::jsonb, "
                          f"$j${json.dumps(m)}$j$::jsonb)", ok=False)
        self.assertIn("wld — всегда full", r.stderr)

    def test_rows_must_match_manifest(self):
        self.prepare("full")
        rel = self.root / "rel" / "wld"
        m = make_release(rel, "wld", WORLD["wld"])
        self.psql(sql="create schema wld")
        self.psql("-f", "schema-tables.sql", "-f", "load-postgres.psql", cwd=rel, options="-csearch_path=wld")
        self.psql(sql="delete from wld.cities where id = 3")
        r = self.psql(sql=f"select meta.register_release('wld', $j${json.dumps(m)}$j$::jsonb, "
                          f"$j${json.dumps(m)}$j$::jsonb)", ok=False)
        self.assertIn("в wld.cities строк 2, в manifest.json — 3", r.stderr)

    def test_unknown_part(self):
        self.prepare("full")
        r = self.psql("-v", "part=nope", "-f", self.sql, ok=False)
        self.assertIn("неизвестная часть", r.stderr)
        r = self.psql("-f", self.sql, ok=False)
        self.assertIn("нужна часть", r.stderr)

    def test_check_catches_broken_invariant(self):
        self.build("full")
        self.psql(sql="insert into bnk.merchants values (4, '0000')")
        out = io.StringIO()
        env_save = dict(os.environ)
        os.environ.update(self.env)
        try:
            code = world_db.main(["check", "--db", self.db], root=self.root, out=out)
        finally:
            os.environ.clear()
            os.environ.update(env_save)
        self.assertEqual(code, 1)
        self.assertIn("инвариантов с нарушениями — 1: нарушений: точек без операций, операций без точки — 1, 0",
                      out.getvalue())

    def test_finish_needs_all_datasets(self):
        self.prepare("full")
        r = self.psql("-v", "part=world", "-f", self.sql, ok=False)
        self.assertNotEqual(r.returncode, 0)


if __name__ == "__main__":
    unittest.main()
