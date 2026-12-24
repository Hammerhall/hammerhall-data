"""Тесты загрузчика общей базы мира (world/load-world.sh), обобщённого pg-check (world/pg-check-world.sh) и сверки дампа
(world/dump-world.sh) на крошечных поддельных выпусках двух наборов — без сети (скачивание — по file://), со своим
временным кластером Postgres 16 (нет initdb — тесты пропускаются):
python3 -X utf8 -I -m unittest discover -s tools -p 'test_*.py'"""
import gzip
import hashlib
import io
import json
import os
import shutil
import socket
import subprocess
import tarfile
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORLD = ROOT / "world"
BASH = shutil.which("bash")


def pg_bin():
    for d in [os.environ.get("PGBIN", ""), "/usr/lib/postgresql/16/bin", "/usr/local/opt/postgresql@16/bin",
              "/opt/homebrew/opt/postgresql@16/bin"]:
        if d and (Path(d) / "initdb").exists():
            return Path(d)
    found = shutil.which("initdb")
    return Path(found).parent if found else None


PGBIN = pg_bin()


def sha(b):
    return hashlib.sha256(b).hexdigest()


# Два набора: «wld» — справочник («Мир»: всегда full), «bbb» — читатель: города wld по city_id, свои заказы.
TABLES = {
    "wld": {
        "countries": ("code text NOT NULL, name text NOT NULL", "code text, name text", "code, name",
                      ["AA\tАландия", "BB\tБорея"], "ALTER TABLE countries ADD CONSTRAINT countries_pkey PRIMARY KEY (code);"),
        "cities": ("id integer NOT NULL, country_code text NOT NULL, name text NOT NULL",
                   "id integer, country_code text, name text", "id, country_code, name",
                   ["1\tAA\tАльфа", "2\tAA\tБета", "3\tBB\tГамма"],
                   "ALTER TABLE cities ADD CONSTRAINT cities_pkey PRIMARY KEY (id);\n"
                   "ALTER TABLE cities ADD CONSTRAINT cities_country_code_fkey FOREIGN KEY (country_code) REFERENCES countries (code);"),
    },
    "bbb": {
        "shops": ("id integer NOT NULL, city_id integer, name text NOT NULL", "id integer, city_id integer, name text",
                  "id, city_id, name", ["1\t1\tЛавка", "2\t3\tРынок", "3\t\tСклад"],
                  "ALTER TABLE shops ADD CONSTRAINT shops_pkey PRIMARY KEY (id);"),
        "orders": ("id bigint NOT NULL, shop_id integer NOT NULL, amount numeric(14,2) NOT NULL, at timestamptz NOT NULL",
                   "id bigint, shop_id integer, amount numeric(14,2), at bigint", "id, shop_id, amount, to_timestamp(at)",
                   ["%d\t%d\t%d.50\t%d" % (i, 1 + i % 3, 100 + i, 1767225600 + 3600 * i) for i in range(1, 41)],
                   "ALTER TABLE orders ADD CONSTRAINT orders_pkey PRIMARY KEY (id);\n"
                   "ALTER TABLE orders ADD CONSTRAINT orders_shop_id_fkey FOREIGN KEY (shop_id) REFERENCES shops (id);\n"
                   "CREATE INDEX orders_shop_id_idx ON orders (shop_id);"),
    },
}
SMALL = {"orders": lambda rows: rows[::4]}  # small у bbb — каждая четвёртая строка заказов

# Поддельный world-links.sql по стыку DESIGN.md: части — переменной psql part; meta.calls — журнал вызовов.
LINKS = r"""
select :'part' = 'prepare' as p_prepare, :'part' = 'world' as p_world, :'part' = 'bbb' as p_bbb \gset
\if :p_prepare
create schema meta; create schema bridge; create schema mdm; create schema slice;
create table meta.calls (n serial primary key, what text not null);
create table meta.settings (key text primary key, value text);
create table meta.link_report (link_id text primary key, status text not null);
create table meta.releases (code text primary key, version text, profile text, tables int);
create table slice.slice_persons (person_id bigint primary key, weight int not null);
create table slice.slice_records (dataset text, table_name text, key text, person_id bigint, primary key (dataset, table_name, key));
comment on schema meta is 'Каталог общей базы';
create function meta.start(m text, p text) returns void language sql as $$
  insert into meta.calls (what) values ('start ' || m || ' ' || p);
  insert into meta.settings values ('mode', m), ('profile', p) $$;
create function meta.register_slice(d jsonb) returns void language sql as $$
  insert into meta.calls (what) values ('slice ' || (d ->> 'profile')) $$;
create function meta.register_release(c text, m jsonb, f jsonb) returns void language sql as $$
  insert into meta.calls (what) values ('release ' || c || ' ' || coalesce(m ->> 'profile', 'full') || ' ' || jsonb_array_length(f -> 'files'));
  insert into meta.releases values (c, m ->> 'version', coalesce(m ->> 'profile', 'full'), jsonb_array_length(m -> 'files')) $$;
\endif
\if :p_bbb
insert into meta.calls (what) values ('fk bbb');
alter table bbb.shops add constraint x_bbb_shops_city_id__wld_cities foreign key (city_id) references wld.cities (id) not valid;
create index xi_bbb_shops_city_id on bbb.shops (city_id);
insert into meta.link_report values ('L1', 'not_valid');
\endif
\if :p_world
insert into meta.calls (what) values ('world');
insert into meta.link_report values ('L2', 'task');
\endif
"""

# pg-check.sql набора bbb: два инварианта (один со словом «нарушений», один — по правилу) и справка.
PGCHECK_BBB = """select 'заказы: сумма не больше нуля — нарушений ' || count(*) from orders where amount <= 0;
select 'заказы без магазина: ' || count(*) from orders o where not exists (select 1 from shops s where s.id = o.shop_id);
select 'справка: заказов — ' || count(*) from orders;
select 'магазины: без города — нарушений ' || count(*) from shops where city_id is null;
"""
PGCHECK_WLD = "select 'города: страна есть — нарушений ' || count(*) from cities c where not exists (select 1 from countries x where x.code = c.country_code);\n"
RULES = ("dataset;match;kind;keys;note\n"
         "bbb;заказы без магазина: ;invariant;;без слова «нарушений»\n"
         "bbb;магазины: без города — ;not_for_slice;нарушений;склад без города — только в профилях\n")


def tsv_bytes(cols, rows):
    names = [c.split()[0] for c in cols.split(", ")]
    return ("\t".join(names) + "\n" + "".join(r + "\n" for r in rows)).encode("utf-8")


def release(code, profile, rows_filter=True):
    """{имя файла: байты} папки выпуска набора в профиле (full, small)."""
    files, entries, ddl_t, ddl_l, ddl_c = {}, [], [], [], []
    ddl_t.append("-- %s-data-v1 — таблицы\n" % code)
    ddl_l.append("\\set ON_ERROR_STOP 1\nSET client_encoding = 'UTF8';\n")
    ddl_c.append("-- %s-data-v1 — ключи\n" % code)
    for t, (cols, load_cols, select, rows, cons) in TABLES[code].items():
        if profile != "full" and rows_filter and t in SMALL:
            rows = SMALL[t](rows)
        tsv = tsv_bytes(load_cols, rows)
        gz = gzip.compress(tsv, mtime=0)
        files[t + ".tsv.gz"] = gz
        entries.append({"name": t + ".tsv.gz", "table": t, "rows": len(rows), "bytes": len(gz), "sha256": sha(gz),
                        "sha256_tsv": sha(tsv)})
        ddl_t.append("CREATE TABLE %s (%s);\nCOMMENT ON TABLE %s IS 'Таблица %s';\n" % (t, cols, t, t))
        ddl_l.append("CREATE TEMP TABLE _load_%s (%s);\n\\copy _load_%s FROM PROGRAM 'gzip -dc %s.tsv.gz' WITH (FORMAT text, HEADER true, NULL '')\n"
                     "INSERT INTO %s SELECT %s FROM _load_%s;\nDROP TABLE _load_%s;\n" % (t, load_cols, t, t, t, select, t, t))
        ddl_c.append(cons + "\n")
    m = {"version": "%s-data-v1" % code}
    if profile != "full":
        m["profile"] = profile
    m["files"] = entries
    files["manifest.json"] = json.dumps(m, ensure_ascii=False, indent=1).encode("utf-8")
    files["schema-tables.sql"] = "".join(ddl_t).encode("utf-8")
    files["load-postgres.psql"] = "".join(ddl_l).encode("utf-8")
    files["schema-constraints.sql"] = "".join(ddl_c).encode("utf-8")
    return files


def write(d, files):
    d.mkdir(parents=True, exist_ok=True)
    for n, b in files.items():
        (d / n).write_bytes(b)


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class Cluster:
    """Временный кластер Postgres: под root — в пространстве имён пользователя (unshare), как tools/pg-check.sh."""

    def __init__(self, root):
        self.data, self.port = root / "pgdata", free_port()
        self.env = dict(os.environ, PGHOST="127.0.0.1", PGPORT=str(self.port), PGUSER="postgres", LC_ALL="C.UTF-8")
        for k in [k for k in self.env if k.startswith("GITHUB_")]:  # тест в CI — не в сводку и среду настоящего прогона
            del self.env[k]
        self.env.pop("PGPASSWORD", None)
        self.env.pop("PGOPTIONS", None)
        self.env.pop("PGDATABASE", None)
        self.env["PATH"] = "%s:%s" % (PGBIN, os.environ["PATH"])

    def run(self, *args):
        cmd = [str(PGBIN / args[0])] + list(args[1:])
        if os.geteuid() == 0:
            cmd = ["unshare", "--user", "--map-user=1000", "--map-group=1000"] + cmd
        subprocess.run(cmd, check=True, env=self.env, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def start(self):
        self.run("initdb", "-D", str(self.data), "-U", "postgres", "-E", "UTF8", "--locale=C.UTF-8", "-A", "trust")
        self.run("pg_ctl", "-D", str(self.data), "-o", "-k '' -c listen_addresses=127.0.0.1 -p %d -c fsync=off" % self.port,
                 "-l", str(self.data.parent / "pg.log"), "-w", "start")

    def stop(self):
        self.run("pg_ctl", "-D", str(self.data), "-m", "immediate", "-w", "stop")

    def sql(self, db, query):
        r = subprocess.run(["psql", "-X", "-At", "-F", "\t", "-v", "ON_ERROR_STOP=1", "-d", db, "-c", query],
                           env=self.env, capture_output=True, text=True, check=True)
        return r.stdout.strip()


@unittest.skipUnless(BASH and os.name != "nt" and PGBIN and shutil.which("unshare" if os.geteuid() == 0 else "bash"),
                     "нужны bash и Postgres 16 (initdb)")
class LoadWorldTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        cls.pg = Cluster(Path(cls.tmp.name))
        cls.pg.start()

    @classmethod
    def tearDownClass(cls):
        cls.pg.stop()
        cls.tmp.cleanup()

    def setUp(self):
        self.dir = Path(tempfile.mkdtemp(dir=self.tmp.name))
        self.repo = self.dir / "repo"
        (self.repo / "world").mkdir(parents=True)
        for f in ("load-world.sh", "pg-check-world.sh", "dump-world.sh"):
            shutil.copy(WORLD / f, self.repo / "world" / f)
        (self.repo / "world" / "pg-check-rules.csv").write_text(RULES, encoding="utf-8")
        for code, text in (("wld", PGCHECK_WLD), ("bbb", PGCHECK_BBB)):
            (self.repo / code).mkdir()
            (self.repo / code / "pg-check.sql").write_text(text, encoding="utf-8")
        self.links = self.dir / "world-links.sql"
        self.links.write_text(LINKS, encoding="utf-8")
        # готовые файлы (--from): wld — full, bbb — small и full
        self.src = self.dir / "src"
        write(self.src / "wld" / "full", release("wld", "full"))
        write(self.src / "bbb" / "full", release("bbb", "full"))
        write(self.src / "bbb" / "small", release("bbb", "small"))
        self.cache = self.dir / "cache"
        self.db = "w%d" % (abs(hash(self.id())) % 10 ** 8)

    def tearDown(self):
        self.pg.sql("postgres", 'drop database if exists "%s" with (force)' % self.db)
        self.pg.sql("postgres", 'drop database if exists "%s_restored" with (force)' % self.db)

    def load(self, *args, env=None, ok=True):
        cmd = ["bash", str(self.repo / "world" / "load-world.sh"), "--datasets", "wld bbb", "--db", self.db,
               "--cache", str(self.cache), "--links", str(self.links)] + list(args)
        r = subprocess.run(cmd, env=dict(self.pg.env, **(env or {})), capture_output=True, text=True, cwd=self.dir)
        out = r.stdout + r.stderr
        if ok:
            self.assertEqual(r.returncode, 0, out)
        else:
            self.assertNotEqual(r.returncode, 0, out)
        return out

    def passport(self, drop=None, slice_sha=None):
        """world.properties в формате выпуска базы: inputs, input.<код>.{release,sha256}, full.<код>.<таблица>, slice.*."""
        lines = ["inputs=wld bbb"]
        for c in ("wld", "bbb"):
            full = release(c, "full")
            lines += ["input.%s.file=manifest.json" % c, "input.%s.release=%s-data-v1" % (c, c),
                      "input.%s.sha256=%s" % (c, sha(full["manifest.json"]))]
            lines += ["full.%s.%s=%s" % (c, f["table"], f["sha256_tsv"]) for f in json.loads(full["manifest.json"])["files"]]
        lines += ["slice.release=%s" % ("world-slice-20261224" if slice_sha else ""), "slice.small.sha256=%s" % (slice_sha or ""),
                  "slice.medium.sha256="]
        pp = self.dir / "world.properties"
        pp.write_text("".join(l + "\n" for l in lines if l != drop and not l.startswith(str(drop) + "=")), encoding="utf-8")
        return pp

    def calls(self):
        return self.pg.sql(self.db, "select string_agg(what, ' | ' order by n) from meta.calls")

    # ------------------------------------------------------------ загрузка

    def test_profile_from_folder(self):
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        self.assertIn("режим profile (small) — терпимо", out)
        self.assertEqual(self.calls(), "start profile small | release wld full 2 | release bbb small 2 | fk bbb | world")
        self.assertEqual(self.pg.sql(self.db, "select count(*) from bbb.orders"), "10")
        self.assertEqual(self.pg.sql(self.db, "select count(*) from wld.cities"), "3")
        self.assertEqual(self.pg.sql(self.db, "select convalidated from pg_constraint where conname = 'x_bbb_shops_city_id__wld_cities'"), "f")
        self.assertEqual(self.pg.sql(self.db, "select obj_description('wld.cities'::regclass)"), "Таблица cities")
        self.assertIn("| `bbb` | 2 | 13 |", out)
        self.assertIn("Связи (meta.link_report): not_valid 1, task 1.", out)
        self.assertFalse(self.cache.joinpath("wld").exists(), "с --from ничего не качается")

    def test_without_links_only_dataset_schemas(self):
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", "--links", "none")
        self.assertIn("world-links.sql: нет — только схемы наборов", out)
        self.assertEqual(self.pg.sql(self.db, "select string_agg(nspname, ' ' order by nspname) from pg_namespace where nspname in ('wld', 'bbb', 'meta')"), "bbb wld")

    def test_download_by_url_with_parts_then_cache(self):
        rels = self.dir / "releases"
        part = None
        for code in ("wld", "bbb"):
            full = release(code, "full")
            d = rels / ("%s-data-v1" % code)
            write(d, {n: b for n, b in full.items() if n != "orders.tsv.gz"})
            if "orders.tsv.gz" in full:  # больше порога — частями .001, .002, .003 (как split -n 3 в data.yml)
                b = full["orders.tsv.gz"]
                k = (len(b) + 2) // 3
                for i in range(3):
                    (d / ("orders.tsv.gz.%03d" % (i + 1))).write_bytes(b[i * k:(i + 1) * k])
                part = k
        for code in ("wld", "bbb"):
            for n, b in release(code, "full").items():
                if n.endswith(".tsv.gz") and n != "orders.tsv.gz":
                    self.assertLessEqual(len(b), part, "частями — только заказы")
            buf = io.BytesIO()
            with tarfile.open(fileobj=buf, mode="w") as tar:
                for n, b in release(code, "small").items():
                    ti = tarfile.TarInfo("%s-data-v1-small/%s" % (code, n))
                    ti.size = len(b)
                    tar.addfile(ti, io.BytesIO(b))
            (d / ("%s-data-v1-small.tar" % code)).write_bytes(buf.getvalue())
        env = {"WORLD_BASE_URL": rels.as_uri(), "WORLD_PART_BYTES": str(part)}
        out = self.load("--profile", "small", "--passport", "none", env=env)
        self.assertIn("скачан и распакован bbb-data-v1-small.tar", out)
        self.assertEqual(self.pg.sql(self.db, "select count(*) from bbb.orders"), "10")
        # full: части склеены, сверены, загружены строго
        pp = self.passport()
        out = self.load("--profile", "full", "--passport", str(pp), "--replace", env=env)
        self.assertIn("скачан bbb-data-v1/orders.tsv.gz (3 частей, склеен)", out)
        self.assertEqual(self.pg.sql(self.db, "select count(*) from bbb.orders"), "40")
        # второй раз — из кэша, без сети и без папки выпусков
        shutil.rmtree(rels)
        out = self.load("--profile", "full", "--passport", str(pp), "--offline", "--check-only")
        self.assertNotIn("скачан", out)
        self.assertIn("входы сверены (--check-only)", out)

    def test_strict_full_needs_passport(self):
        out = self.load("--profile", "full", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("строгий режим без паспорта", out)
        pp = self.dir / "world.properties"
        pp.write_text("input.wld.sha256=%s\ninput.bbb.sha256=%s\n" % ("0" * 64, "0" * 64), encoding="utf-8")
        out = self.load("--profile", "full", "--from", str(self.src), "--offline", "--passport", str(pp), ok=False)
        self.assertIn("wld: manifest.json выпуска full — не тот, что в паспорте", out)
        self.assertEqual(self.pg.sql("postgres", "select count(*) from pg_database where datname = '%s'" % self.db), "0",
                         "сверка — до базы")
        # sha256_tsv таблиц full — паспорту (full.<код>.<таблица>)
        pp = self.passport(drop="full.bbb.orders")
        out = self.load("--profile", "full", "--from", str(self.src), "--offline", "--passport", str(pp), ok=False)
        self.assertIn("bbb: таблицы и sha256_tsv выпуска full — не как в паспорте", out)
        out = self.load("--profile", "full", "--from", str(self.src), "--offline", "--passport", str(self.passport()))
        self.assertIn("режим full — строго", out)
        self.assertEqual(self.pg.sql(self.db, "select count(*) from bbb.orders"), "40")

    def test_corrupt_file_stops_before_database(self):
        p = self.src / "bbb" / "small" / "orders.tsv.gz"
        p.write_bytes(gzip.compress(gzip.decompress(p.read_bytes()).replace(b"101.50", b"999.50"), mtime=0))
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("bbb: orders.tsv.gz — ни sha256 файла, ни sha256_tsv не как в манифесте", out)
        self.assertEqual(self.pg.sql("postgres", "select count(*) from pg_database where datname = '%s'" % self.db), "0")

    def test_other_gzip_bytes_same_content(self):
        p = self.src / "bbb" / "small" / "orders.tsv.gz"
        p.write_bytes(gzip.compress(gzip.decompress(p.read_bytes()), compresslevel=1, mtime=12345))
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        self.assertIn("(у 1 — по содержимому: другие байты gzip)", out)

    def test_rows_not_as_manifest(self):
        d = self.src / "bbb" / "small"
        m = json.loads((d / "manifest.json").read_text(encoding="utf-8"))
        m["files"][1]["rows"] = 11
        (d / "manifest.json").write_text(json.dumps(m, ensure_ascii=False, indent=1), encoding="utf-8")
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("bbb: строк в таблицах — не как в manifest.json", out)

    def test_ddl_must_be_release_ddl(self):
        p = self.src / "bbb" / "small" / "schema-constraints.sql"
        p.write_text(p.read_text(encoding="utf-8") + "-- правка\n", encoding="utf-8")
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("bbb: schema-constraints.sql строк — не тот, что у выпуска bbb-data-v1 (full)", out)

    def test_tables_must_be_full_tables(self):
        d = self.src / "bbb" / "small"
        m = json.loads((d / "manifest.json").read_text(encoding="utf-8"))
        m["files"] = m["files"][:1]
        (d / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("bbb: таблицы", out)
        self.assertIn("не те, что в full", out)

    def test_existing_database(self):
        self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("база %s уже есть" % self.db, out)
        self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", "--replace")

    def test_check_only_without_psql(self):
        """--check-only — без Postgres: JSON разбирает свой awk; в PATH — только оболочка и обычные утилиты."""
        bindir = self.dir / "bin"
        bindir.mkdir()
        for t in ("bash", "sh", "env", "awk", "sed", "grep", "cut", "sort", "diff", "tr", "wc", "head", "tail", "cat",
                  "mkdir", "rm", "cp", "mv", "date", "dirname", "basename", "sha256sum", "gzip", "tar", "curl", "seq",
                  "ls", "touch", "uname"):
            w = shutil.which(t, path="/usr/local/bin:/usr/bin:/bin")
            if w:
                (bindir / t).symlink_to(w)
        d = self.src / "bbb" / "small"
        m = json.loads((d / "manifest.json").read_text(encoding="utf-8"))
        m["note"] = 'кавычка " и \\ обратная, \u00e9, табуляция\t'
        m["nested"] = [[1, 2.5e3, -0.1], {"a": [], "b": {}}, True, False, None]
        (d / "manifest.json").write_text(json.dumps(m), encoding="utf-8")  # одной строкой, \u-экранирование
        env = {"PATH": str(bindir)}
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", "--check-only", env=env)
        self.assertIn("bbb: bbb-data-v1 small — таблиц 2, строк 13", out)
        self.assertIn("входы сверены (--check-only)", out)
        self.assertNotIn("сервер:", out)
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", env=env, ok=False)
        self.assertIn("нет psql в PATH", out)
        (d / "manifest.json").write_text(json.dumps(m)[:-3], encoding="utf-8")
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", "--check-only", env=env, ok=False)
        self.assertIn("manifest.json: JSON — ", out)

    def test_json_with_dollar_tag(self):
        d = self.src / "bbb" / "small"
        m = json.loads((d / "manifest.json").read_text(encoding="utf-8"))
        m["note"] = "$hhj$"
        (d / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        out = self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none", ok=False)
        self.assertIn("так JSON не передать", out)

    def slice_dir(self):
        s = self.dir / "slice"
        for code, prof in (("wld", "full"), ("bbb", "world-small")):
            files = release(code, prof)
            m = json.loads(files["manifest.json"])
            m["world_slice"] = {"profile": "world-small", "seed": 20261207, "share": "0.005", "weight": 4,
                                "full_manifest_sha256": sha(release(code, "full")["manifest.json"])}
            files["manifest.json"] = json.dumps(m, ensure_ascii=False, indent=1).encode("utf-8")
            write(s / code, files)
        man = json.loads(release("bbb", "world-small")["manifest.json"])
        doc = {"version": "world-slice-v1", "profile": "world-small", "datasets": {
            "wld": {"tables": {f["table"]: {"rows": f["rows"], "sha256_tsv": f["sha256_tsv"]}
                               for f in json.loads(release("wld", "full")["manifest.json"])["files"]}},
            "bbb": {"tables": {f["table"]: {"rows": f["rows"], "sha256_tsv": f["sha256_tsv"]} for f in man["files"]}}}}
        (s / "slice.json").write_text(json.dumps(doc), encoding="utf-8")
        write(s / "slice", {"slice_persons.tsv.gz": gzip.compress(b"person_id\tweight\n7\t4\n9\t1\n", mtime=0),
                            "slice_records.tsv.gz": gzip.compress(b"dataset\ttable_name\tkey\tperson_id\nbbb\torders\t4\t7\n", mtime=0)})
        return s, self.passport()

    def test_slice_strict(self):
        s, pp = self.slice_dir()
        out = self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(pp))
        self.assertIn("срез: строки и sha256_tsv 4 таблиц — как в slice.json", out)
        self.assertEqual(self.calls(), "start slice world-small | slice world-small | release wld full 2 | "
                                       "release bbb world-small 2 | fk bbb | world")
        self.assertEqual(self.pg.sql(self.db, "select count(*) from slice.slice_persons"), "2")
        self.assertEqual(self.pg.sql(self.db, "select key from slice.slice_records"), "4")
        self.assertIn("снимка в паспорте нет (slice.release пуст)", out)
        # slice.json — паспорту, когда снимок записан
        pp = self.passport(slice_sha=sha((s / "slice.json").read_bytes()))
        out = self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(pp), "--replace")
        self.assertIn("slice.json: world-small — как в паспорте (снимок world-slice-20261224)", out)
        pp = self.passport(slice_sha="0" * 64)
        out = self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(pp), "--replace", ok=False)
        self.assertIn("slice.json — не тот, что в паспорте", out)
        # массивы вместо объектов в slice.json — тоже читаются
        doc = json.loads((s / "slice.json").read_text(encoding="utf-8"))
        arr = dict(doc, datasets=[{"code": c, "tables": [dict(v, table=t) for t, v in d["tables"].items()]}
                                  for c, d in doc["datasets"].items()])
        (s / "slice.json").write_text(json.dumps(arr), encoding="utf-8")
        self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(self.passport()), "--replace")
        # поле world_slice — из того же full
        m = json.loads((s / "bbb" / "manifest.json").read_text(encoding="utf-8"))
        m["world_slice"]["full_manifest_sha256"] = "0" * 64
        (s / "bbb" / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        out = self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(self.passport()), "--replace", ok=False)
        self.assertIn("bbb: world_slice.full_manifest_sha256 — не sha256 manifest.json выпуска full", out)
        (s / "slice.json").write_text(json.dumps(doc), encoding="utf-8")
        m["world_slice"]["full_manifest_sha256"] = sha(release("bbb", "full")["manifest.json"])
        (s / "bbb" / "manifest.json").write_text(json.dumps(m), encoding="utf-8")
        doc["datasets"]["bbb"]["tables"]["orders"]["rows"] = 9
        (s / "slice.json").write_text(json.dumps(doc), encoding="utf-8")
        out = self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(self.passport()), "--replace", ok=False)
        self.assertIn("срез: строки или sha256_tsv таблиц — не как в slice.json", out)

    # ------------------------------------------------------------ pg-check по схемам

    def pg_check(self, *args, ok=True):
        r = subprocess.run(["bash", str(self.repo / "world" / "pg-check-world.sh"), "--db", self.db, "--datasets", "wld bbb",
                            "--out", str(self.dir / "pgc")] + list(args), env=self.pg.env, capture_output=True, text=True)
        out = r.stdout + r.stderr
        self.assertEqual(r.returncode == 0, ok, out)
        return out

    def test_pg_check_stops_on_violation(self):
        self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        out = self.pg_check(ok=False)  # склад без города — нарушение в профиле
        self.assertIn("bbb: строк 4, инвариантов 3, с нарушениями 1", out)
        self.assertIn("НАРУШЕНИЕ: магазины: без города — нарушений 1", out)
        self.assertIn("wld: строк 1, инвариантов 1, с нарушениями 0", out)
        lines = (self.dir / "pgc" / "bbb.lines.tsv").read_text(encoding="utf-8").splitlines()
        self.assertEqual([l.split("\t")[0] for l in lines], ["invariant", "invariant", "reference", "invariant"])
        self.pg.sql(self.db, "update bbb.shops set city_id = 2 where city_id is null")
        out = self.pg_check()
        self.assertIn("итого: наборов 2, строк 5, инвариантов 4, с нарушениями 0", out)
        # нарушение по правилу (строка без слова «нарушений»)
        self.pg.sql(self.db, "alter table bbb.orders drop constraint orders_shop_id_fkey; update bbb.orders set shop_id = 99 where id = 5")
        out = self.pg_check(ok=False)
        self.assertIn("НАРУШЕНИЕ: заказы без магазина: 1", out)

    def test_pg_check_not_for_slice_and_expected(self):
        s, pp = self.slice_dir()
        self.load("--slice", str(s), "--from", str(self.src), "--offline", "--passport", str(pp))
        out = self.pg_check()  # режим slice — из meta.settings: «без города» — только справка
        self.assertIn("(режим slice;", out)
        self.assertIn("bbb: строк 4, инвариантов 2, не для среза 1, с нарушениями 0", out)
        exp = self.dir / "expected"
        exp.mkdir()
        for c in ("wld", "bbb"):
            shutil.copy(self.dir / "pgc" / ("%s.txt" % c), exp / ("%s.txt" % c))
        self.pg_check("--expected", str(exp))
        (exp / "bbb.txt").write_text((exp / "bbb.txt").read_text(encoding="utf-8").replace("заказов — 10", "заказов — 11"),
                                     encoding="utf-8")
        out = self.pg_check("--expected", str(exp), ok=False)
        self.assertIn("вывод — не как в ожиданиях", out)

    # ------------------------------------------------------------ дамп

    def test_dump_restore_compare(self):
        self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        self.pg.sql(self.db, "update bbb.shops set city_id = 2 where city_id is null")  # инварианты — 0
        dump = self.dir / "out" / "w.dump"
        r = subprocess.run(["bash", str(self.repo / "world" / "dump-world.sh"), "all", "--db", self.db, "--file", str(dump),
                            "--pg-check", "--jobs", "2"], env=self.pg.env, capture_output=True, text=True)
        out = r.stdout + r.stderr
        self.assertEqual(r.returncode, 0, out)
        self.assertIn("(1) pg_restore --no-owner --exit-on-error -j 2", out)
        self.assertIn("(2) описание схем — как у загруженной", out)
        self.assertIn("NOT VALID 1", out)
        self.assertIn("(3) отпечатки всех 10 таблиц", out)
        self.assertIn("(4) pg-check наборов по схемам — тот же вывод", out)
        self.assertIn("дамп сверен", out)
        # сверка ловит разницу: строка и ключ в восстановленной
        rdb = self.db + "_restored"
        self.pg.sql(rdb, "update bbb.orders set amount = amount + 1 where id = 5; alter table bbb.shops validate constraint x_bbb_shops_city_id__wld_cities")
        w = dump.parent / "w.check"
        subprocess.run(["bash", str(self.repo / "world" / "dump-world.sh"), "describe", "--db", rdb, "--out", str(w / "again")],
                       env=self.pg.env, check=True, capture_output=True)
        r = subprocess.run(["bash", str(self.repo / "world" / "dump-world.sh"), "compare", str(w / "loaded"), str(w / "again")],
                           env=self.pg.env, capture_output=True, text=True)
        self.assertEqual(r.returncode, 1, r.stdout)
        self.assertIn("(2) НЕТ: описание схем", r.stdout)
        self.assertIn("(3) НЕТ: отпечатки строк", r.stdout)
        self.assertIn("bbb.orders", r.stdout)

    def test_dump_stops_on_dataset_invariants(self):
        self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        r = subprocess.run(["bash", str(self.repo / "world" / "dump-world.sh"), "all", "--db", self.db, "--file",
                            str(self.dir / "w.dump"), "--pg-check"], env=self.pg.env, capture_output=True, text=True)
        self.assertEqual(r.returncode, 1, r.stdout + r.stderr)
        self.assertIn("pg-check наборов по схемам загруженной — НЕТ: 1 нарушений", r.stdout)
        self.assertIn("(4) НЕТ: инварианты наборов в загруженной нарушены", r.stdout)
        self.assertIn("(3) отпечатки всех", r.stdout)  # сверка дампа при этом прошла

    def test_dump_drop_loaded(self):
        self.load("--profile", "small", "--from", str(self.src), "--offline", "--passport", "none")
        dump = self.dir / "w.dump"
        r = subprocess.run(["bash", str(self.repo / "world" / "dump-world.sh"), "all", "--db", self.db, "--file", str(dump),
                            "--drop-loaded"], env=self.pg.env, capture_output=True, text=True)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("загруженная база %s удалена" % self.db, r.stdout)
        self.assertEqual(self.pg.sql("postgres", "select count(*) from pg_database where datname = '%s'" % self.db), "0")


if __name__ == "__main__":
    unittest.main()
