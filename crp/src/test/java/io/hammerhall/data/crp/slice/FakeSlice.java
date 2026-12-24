package io.hammerhall.data.crp.slice;

import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.world.WorldSlice;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Поддельные строки и контекст правил среза — для тестов правил набора без {@code full}. */
final class FakeSlice {
    private FakeSlice() {
    }

    /** Строка TSV в порядке полей таблицы; пустое поле — NULL. */
    static Row row(Table t, String tsv) {
        String[] f = tsv.split("\t", -1);
        if (f.length != t.columns().size()) throw new IllegalArgumentException(t.name() + ": полей " + f.length + ", а нужно " + t.columns().size());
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

    static OwnKeys keys(Long... ids) {
        Set<Long> s = Set.copyOf(Arrays.asList(ids));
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

    /** Контекст: таблица, «свои» ключи целей, малые справочники (таблица → ключ → поле → значение), доля, «сейчас». */
    static RuleContext context(String code, Table t, Map<String, OwnKeys> own, Map<String, Map<String, Map<String, String>>> lookups,
                               double share, Instant now) {
        return new RuleContext() {
            @Override
            public String code() {
                return code;
            }

            @Override
            public Table table() {
                return t;
            }

            @Override
            public int col(String name) {
                List<String> names = t.columns().stream().map(c -> c.name()).toList();
                int i = names.indexOf(name);
                if (i < 0) throw new IllegalArgumentException(t.name() + ": нет поля " + name);
                return i;
            }

            @Override
            public OwnKeys own(String target) {
                OwnKeys k = own.get(target);
                if (k == null) throw new IllegalArgumentException("не задан владелец " + target);
                return k;
            }

            @Override
            public Draw draw(String stream, long seed) {
                return new Draw() {
                    @Override
                    public boolean pick(long key) {
                        return WorldSlice.drawOwn(stream, seed, key) < share;
                    }

                    @Override
                    public boolean pick(String key) {
                        return WorldSlice.drawOwn(stream, seed, key) < share;
                    }
                };
            }

            @Override
            public Map<String, String> lookup(String table, String keyCol, String valueCol) {
                Map<String, Map<String, String>> rows = lookups.get(table);
                if (rows == null) throw new IllegalArgumentException("нет справочника " + table);
                Map<String, String> out = new HashMap<>();
                for (Map.Entry<String, Map<String, String>> e : rows.entrySet()) out.put(e.getKey(), e.getValue().get(valueCol));
                return out;
            }

            @Override
            public double share() {
                return share;
            }

            @Override
            public Instant now() {
                return now;
            }
        };
    }
}
