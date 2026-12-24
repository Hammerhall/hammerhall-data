package io.hammerhall.data.sup.slice;

import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.world.WorldSlice;
import io.hammerhall.data.sup.SupSchema;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Поддельные строки и контекст правил среза на схеме «Фенсалира» — для тестов правил без {@code full}. */
final class FakeSlice {
    private FakeSlice() {
    }

    /** Строка по полям таблицы: {@code "поле=значение"}; прочие — NULL. */
    static Row row(Table t, String... kv) {
        String[] f = new String[t.columns().size()];
        for (String s : kv) {
            int eq = s.indexOf('=');
            f[index(t, s.substring(0, eq))] = s.substring(eq + 1);
        }
        return new Row() {
            @Override
            public boolean isNull(int col) {
                return f[col] == null || f[col].isEmpty();
            }

            @Override
            public String text(int col) {
                return isNull(col) ? null : f[col];
            }

            @Override
            public long asLong(int col) {
                if (isNull(col)) throw new IllegalStateException("NULL в поле " + t.columns().get(col).name());
                return Long.parseLong(f[col]);
            }

            @Override
            public long ordinal() {
                return 0;
            }
        };
    }

    static int index(Table t, String name) {
        List<Column> c = t.columns();
        for (int i = 0; i < c.size(); i++) if (c.get(i).name().equals(name)) return i;
        throw new IllegalArgumentException(t.name() + ": нет поля " + name);
    }

    static Table table(String name) {
        return SupSchema.build().table(name);
    }

    /** Контекст: таблица, доля, «сейчас», свои ключи целей и малые справочники (строки «поле=значение»). */
    static final class Ctx implements RuleContext {
        final Table table;
        final double share;
        final Instant now;
        final Map<String, Set<String>> own = new HashMap<>();
        final Map<String, List<Map<String, String>>> rows = new HashMap<>();
        final List<String> declared = new ArrayList<>();

        Ctx(String table, double share, Instant now) {
            this.table = FakeSlice.table(table);
            this.share = share;
            this.now = now;
        }

        Ctx own(String target, String... keys) {
            own.computeIfAbsent(target, k -> new HashSet<>()).addAll(List.of(keys));
            return this;
        }

        Ctx row(String table, String... kv) {
            Map<String, String> m = new LinkedHashMap<>();
            for (String s : kv) {
                int eq = s.indexOf('=');
                m.put(s.substring(0, eq), s.substring(eq + 1));
            }
            rows.computeIfAbsent(table, k -> new ArrayList<>()).add(m);
            return this;
        }

        @Override
        public String code() {
            return "sup";
        }

        @Override
        public Table table() {
            return table;
        }

        @Override
        public int col(String name) {
            return index(table, name);
        }

        @Override
        public OwnKeys own(String target) {
            declared.add(target);
            Set<String> s = own.getOrDefault(target, Set.of());
            return new OwnKeys() {
                @Override
                public boolean contains(long key) {
                    return s.contains(Long.toString(key));
                }

                @Override
                public boolean containsText(String... fields) {
                    return s.contains(String.join("\t", fields));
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
            Map<String, String> m = new HashMap<>();
            for (Map<String, String> r : rows.getOrDefault(table, List.of())) m.put(r.get(keyCol), r.getOrDefault(valueCol, ""));
            return m;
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
