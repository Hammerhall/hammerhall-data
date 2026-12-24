"""Разбор DDL выпуска набора (schema-tables.sql, schema-constraints.sql): таблицы, столбцы и типы, первичные ключи,
уникальные, внешние ключи. Формат — тот, что пишет ядро генераторов (одна инструкция на строку у ограничений)."""
import re
from pathlib import Path

_CREATE = re.compile(r'^CREATE TABLE (\w+) \($')
_COL = re.compile(r'^\s+(\w+)\s+(.+?)(,)?$')
_PK = re.compile(r'^ALTER TABLE (\w+) ADD CONSTRAINT \w+ PRIMARY KEY \(([^)]*)\);$')
_UQ = re.compile(r'^ALTER TABLE (\w+) ADD CONSTRAINT \w+ UNIQUE \(([^)]*)\);$')
_FK = re.compile(r'^ALTER TABLE (\w+) ADD CONSTRAINT (\w+) FOREIGN KEY \(([^)]*)\) REFERENCES (\w+) \(([^)]*)\);$')


def _cols(s):
    return tuple(c.strip() for c in s.split(','))


class Table:
    def __init__(self, name):
        self.name = name
        self.columns = []      # имена в порядке DDL (= порядок полей TSV)
        self.types = {}
        self.not_null = set()
        self.pk = None
        self.unique = []
        self.fks = []          # (столбцы, таблица, столбцы цели)

    def idx(self, col):
        return self.columns.index(col)

    def __repr__(self):
        return 'Table(%s)' % self.name


class Schema:
    def __init__(self, folder):
        folder = Path(folder)
        self.tables = {}
        self.order = []        # порядок таблиц в DDL
        cur = None
        for line in (folder / 'schema-tables.sql').read_text(encoding='utf-8').splitlines():
            m = _CREATE.match(line)
            if m:
                cur = Table(m.group(1))
                self.tables[cur.name] = cur
                self.order.append(cur.name)
                continue
            if cur is not None:
                if line.startswith(');'):
                    cur = None
                    continue
                m = _COL.match(line)
                if m:
                    name, typ = m.group(1), m.group(2)
                    nn = typ.endswith(' NOT NULL')
                    if nn:
                        typ = typ[:-len(' NOT NULL')]
                        cur.not_null.add(name)
                    cur.columns.append(name)
                    cur.types[name] = typ
        for line in (folder / 'schema-constraints.sql').read_text(encoding='utf-8').splitlines():
            m = _PK.match(line)
            if m:
                self.tables[m.group(1)].pk = _cols(m.group(2))
                continue
            m = _UQ.match(line)
            if m:
                self.tables[m.group(1)].unique.append(_cols(m.group(2)))
                continue
            m = _FK.match(line)
            if m:
                self.tables[m.group(1)].fks.append((_cols(m.group(3)), m.group(4), _cols(m.group(5))))
