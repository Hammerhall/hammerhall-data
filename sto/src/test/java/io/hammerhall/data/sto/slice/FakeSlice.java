package io.hammerhall.data.sto.slice;

import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.world.WorldSlice;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Поддельные строки и подготовка правила — для тестов правил среза на строках таблиц набора. */
final class FakeSlice {
    private FakeSlice() {
    }

    /** Строка TSV таблицы (поля через TAB, пустое — NULL). */
    static Row row(String tsv) {
        String[] f = tsv.split("\t", -1);
        return new Row() {
            @Override
            public boolean isNull(int col) {
                return f[col].isEmpty();
            }

            @Override
            public String text(int col) {
                return f[col].isEmpty() ? null : f[col];
            }

            @Override
            public long asLong(int col) {
                return Long.parseLong(f[col]);
            }

            @Override
            public long ordinal() {
                return 0;
            }
        };
    }

    /** Подготовка: таблица, «свои» ключи владельцев (цель → id), доля и «сейчас»; объявленные владельцы — в {@code asked}. */
    static final class Context implements RuleContext {
        final Table table;
        final Map<String, Set<Long>> own;
        final double share;
        final Instant now;
        final List<String> asked = new java.util.ArrayList<>();

        Context(Table table, Map<String, Set<Long>> own, double share, Instant now) {
            this.table = table;
            this.own = new HashMap<>(own);
            this.share = share;
            this.now = now;
        }

        @Override
        public String code() {
            return "test";
        }

        @Override
        public Table table() {
            return table;
        }

        @Override
        public int col(String name) {
            List<Column> c = table.columns();
            for (int i = 0; i < c.size(); i++) if (c.get(i).name().equals(name)) return i;
            throw new IllegalArgumentException("нет поля " + name);
        }

        @Override
        public OwnKeys own(String target) {
            asked.add(target);
            Set<Long> s = own.getOrDefault(target, Set.of());
            return new OwnKeys() {
                @Override
                public boolean contains(long key) {
                    return s.contains(key);
                }

                @Override
                public boolean containsText(String... fields) {
                    return fields.length == 1 && s.contains(Long.parseLong(fields[0]));
                }
            };
        }

        @Override
        public Draw draw(String stream, long seed) {
            return new Draw() {
                @Override
                public boolean pick(long key) {
                    return WorldSlice.pickOwn(stream, seed, key, share);
                }

                @Override
                public boolean pick(String key) {
                    return WorldSlice.drawOwn(stream, seed, key) < share;
                }
            };
        }

        @Override
        public Map<String, String> lookup(String table, String keyCol, String valueCol) {
            throw new UnsupportedOperationException();
        }

        @Override
        public double share() {
            return share;
        }

        @Override
        public Instant now() {
            return now;
        }
    }
}
