package io.hammerhall.data.mov.slice;

import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Role;
import io.hammerhall.data.core.slice.RoleFile;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceCli;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.mov.MovDataset;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Роли среза «Кино»: файл ролей против схемы и правила кода на поддельных строках. */
class MovSliceRulesTest {
    static final Schema SCHEMA = new MovDataset().schema();
    static final List<String> ORDER = List.of("wld", "air", "sto", "auc", "mov", "gam", "spt", "bnk", "net", "crp", "sup", "hld");

    // ---------------------------------------------------------------- поддельные строки и контекст

    /** Строка таблицы из TSV (пустое поле — NULL). */
    static Row row(Table t, String tsv) {
        String[] f = tsv.split("\t", -1);
        assertEquals(t.columns().size(), f.length, "полей в строке " + t.name());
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

    /** Контекст правила: «свои» ключи владельцев (цель → ключи) и малые справочники (таблица → строки поле → значение). */
    static final class Ctx implements RuleContext {
        final Table table;
        final Map<String, Set<Long>> own = new HashMap<>();
        final Map<String, Map<String, String>> lookups = new HashMap<>();
        final List<String> asked = new ArrayList<>();

        Ctx(String table) {
            this.table = SCHEMA.table(table);
        }

        Ctx own(String target, long... keys) {
            Set<Long> s = new TreeSet<>();
            for (long k : keys) s.add(k);
            own.put(target, s);
            return this;
        }

        @Override
        public String code() {
            return "mov";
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
            throw new UnsupportedOperationException("жребий правилам «Кино» не нужен");
        }

        @Override
        public Map<String, String> lookup(String t, String keyCol, String valueCol) {
            Map<String, String> m = lookups.get(t + "." + keyCol + "." + valueCol);
            if (m == null) throw new IllegalArgumentException("нет справочника " + t);
            return m;
        }

        @Override
        public double share() {
            return 0.005;
        }

        @Override
        public Instant now() {
            return Instant.parse("2027-09-01T00:00:00Z");
        }
    }

    static SliceRule rule(String name, Ctx ctx) {
        SliceRule r = new SliceRules().rules().get(name);
        r.bind(ctx);
        return r;
    }

    /** Строка таблицы из пар «поле=значение» (прочие поля — пусто). */
    static String tsv(String table, String... pairs) {
        Table t = SCHEMA.table(table);
        Map<String, String> v = new LinkedHashMap<>();
        for (String p : pairs) {
            int eq = p.indexOf('=');
            v.put(p.substring(0, eq), p.substring(eq + 1));
        }
        List<String> out = new ArrayList<>();
        for (Column c : t.columns()) out.add(v.getOrDefault(c.name(), ""));
        for (String k : v.keySet()) assertTrue(t.columns().stream().anyMatch(c -> c.name().equals(k)), table + ": нет поля " + k);
        return String.join("\t", out);
    }

    // ---------------------------------------------------------------- файл ролей

    @Test
    void roleFileMatchesSchema() throws IOException {
        RoleFile.Roles roles = RoleFile.read("mov", SliceCli.root().resolve("mov").resolve(RoleFile.NAME));
        List<String> errors = RoleFile.validate(roles, c -> {
            if (!c.equals("mov")) throw new IllegalArgumentException("ссылка на набор " + c);
            return SCHEMA;
        }, ORDER, new SliceRules().rules().keySet());
        assertEquals(List.of(), errors);
        assertEquals(SCHEMA.tables().size(), roles.tables().size());
        assertEquals(Role.ROOT, roles.of("users").role());
        assertEquals(Role.RULE, roles.of("movies").role());
        assertEquals(Role.WORLD, roles.of("catalog").role());
        for (String t : List.of("people", "actors", "directors", "places", "companies", "series", "awards")) {
            assertEquals(Role.TOUCHED, roles.of(t).role(), t);
        }
        assertEquals(Role.PAIR, roles.of("review_votes").role());
        assertEquals(Role.PAIR, roles.of("follows").role());
        assertEquals(Role.RULE, roles.of("cdc_events").role());
    }

    // ---------------------------------------------------------------- фильмы и люди каталога

    @Test
    void moviesOfCatalogOnly() {
        Ctx ctx = new Ctx("movies");
        ctx.lookups.put("catalog.movie_id.movie_id", Map.of("42", "42", "7", "7"));
        SliceRule r = rule("CatalogMovies", ctx);
        Table t = SCHEMA.table("movies");
        assertTrue(r.keep(row(t, tsv("movies", "id=42", "title=Q", "year=1999", "rank=5.0"))));
        assertTrue(r.keep(row(t, tsv("movies", "id=7", "title=Q", "year=1999", "rank=5.0"))));
        assertFalse(r.keep(row(t, tsv("movies", "id=43", "title=Q", "year=1999", "rank=5.0"))));
        assertEquals(List.of(), ctx.asked, "фильмы не объявляют владельцев (каталог — справочником, иначе круг с FK catalog → movies)");
    }

    @Test
    void peopleOfCatalogMovies() {
        Ctx ctx = new Ctx("people_countries").own("roles.actor_id", 1, 2).own("movies_directors.director_id", 3)
                .own("movies_crew.person_id", 4);
        SliceRule r = rule("CatalogPeople", ctx);
        Table t = SCHEMA.table("people_countries");
        for (long p : new long[]{1, 2, 3, 4}) assertTrue(r.keep(row(t, tsv("people_countries", "person_id=" + p, "country_code=RUS"))), "человек " + p);
        assertFalse(r.keep(row(t, tsv("people_countries", "person_id=5", "country_code=RUS"))));
        assertEquals(List.of("roles.actor_id", "movies_directors.director_id", "movies_crew.person_id"), ctx.asked);
    }

    // ---------------------------------------------------------------- журнал изменений

    static final String SUBS = "svartalfheim.public.subscriptions", RATINGS = "svartalfheim.public.ratings",
            ITEMS = "svartalfheim.public.collection_items";

    static String cdc(String topic, String op, String key) {
        return tsv("cdc_events", "topic=" + topic, "kafka_partition=0", "kafka_offset=17", "op=" + op, "key=" + key,
                "emitted_at=1777831499", "emitted_ms=333");
    }

    @Test
    void cdcEventBelongsToItsRow() {
        Ctx ctx = new Ctx("cdc_events").own("subscriptions", 5).own("ratings", 9).own("collections", 35);
        SliceRule r = rule("CdcOwner", ctx);
        Table t = SCHEMA.table("cdc_events");
        assertTrue(r.keep(row(t, cdc(SUBS, "u", "{\"id\":5}"))));
        assertFalse(r.keep(row(t, cdc(SUBS, "u", "{\"id\":6}"))));
        assertTrue(r.keep(row(t, cdc(RATINGS, "c", "{\"id\":9}"))));
        assertFalse(r.keep(row(t, cdc(RATINGS, "c", "{\"id\":5}"))), "ключ оценки — не ключ подписки");
        // удалённый фильм подборки и его надгробие: строки collection_items нет — владелец по collection_id ключа
        assertTrue(r.keep(row(t, cdc(ITEMS, "d", "{\"collection_id\":35,\"movie_id\":117037697}"))));
        assertTrue(r.keep(row(t, cdc(ITEMS, "", "{\"collection_id\":35,\"movie_id\":117037697}"))));
        assertFalse(r.keep(row(t, cdc(ITEMS, "u", "{\"collection_id\":3,\"movie_id\":35}"))), "movie_id — не владелец");
        assertEquals(List.of("subscriptions", "ratings", "collections"), ctx.asked);
        assertThrows(IllegalStateException.class, () -> r.keep(row(t, cdc("svartalfheim.public.views", "c", "{\"id\":5}"))));
    }

    @Test
    void jsonKeyField() {
        assertEquals(17, SliceRules.CdcOwner.field("{\"id\":17}", "id"));
        assertEquals(3, SliceRules.CdcOwner.field("{\"collection_id\":3,\"movie_id\":42}", "collection_id"));
        assertEquals(42, SliceRules.CdcOwner.field("{\"collection_id\":3,\"movie_id\":42}", "movie_id"));
        assertThrows(IllegalStateException.class, () -> SliceRules.CdcOwner.field("{\"movie_id\":42}", "id"));
        assertThrows(IllegalStateException.class, () -> SliceRules.CdcOwner.field("{\"id\":\"x\"}", "id"));
    }

    @Test
    void rulesAreNamedInRoleFile() throws IOException {
        RoleFile.Roles roles = RoleFile.read("mov", SliceCli.root().resolve("mov").resolve(RoleFile.NAME));
        Set<String> used = new TreeSet<>();
        for (var r : roles.tables().values()) if (r.rule() != null) used.add(r.rule());
        assertEquals(new TreeSet<>(new SliceRules().rules().keySet()), used);
    }
}
