package io.hammerhall.data.mov.slice;

import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Особые случаи среза мира набора «Кино» ({@code mov/slice-roles.csv}, роль {@code rule}). Генератор набора их не
 * зовёт — файлы выпуска не меняются.
 *
 * <ul>
 *   <li>{@code CatalogMovies} — {@code movies}: своя строка — фильм каталога кинотеатра ({@code catalog.movie_id});
 *       прочие фильмы попадают в срез только касанием (строкой, без строк Wikidata).</li>
 *   <li>{@code CatalogPeople} — {@code people_countries}: человек фильма каталога — актёр, режиссёр или член группы
 *       своих строк {@code roles}, {@code movies_directors}, {@code movies_crew}.</li>
 *   <li>{@code CdcOwner} — {@code cdc_events}: событие журнала — своё своей строки: тема → таблица, ключ (JSON) →
 *       {@code subscriptions.id}, {@code ratings.id}, у {@code collection_items} — {@code collection_id} подборки.
 *       Удаления и надгробия фильмов подборок держатся ключом: строки в {@code collection_items} у них нет.</li>
 * </ul>
 */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    @Override
    public Map<String, SliceRule> rules() {
        Map<String, SliceRule> m = new LinkedHashMap<>();
        m.put("CatalogMovies", new CatalogMovies());
        m.put("CatalogPeople", new CatalogPeople());
        m.put("CdcOwner", new CdcOwner());
        return m;
    }

    /** Фильм каталога: id ∈ {@code DISTINCT catalog.movie_id}. Каталог — ряд мира целиком, читается справочником. */
    static final class CatalogMovies implements SliceRule {
        private int id;
        private long[] catalog;

        @Override
        public void bind(RuleContext ctx) {
            id = ctx.col("id");
            catalog = ctx.lookup("catalog", "movie_id", "movie_id").keySet().stream().mapToLong(Long::parseLong).sorted().toArray();
        }

        @Override
        public boolean keep(Row row) {
            return Arrays.binarySearch(catalog, row.asLong(id)) >= 0;
        }
    }

    /** Человек фильма каталога: {@code person_id} — среди своих {@code roles.actor_id}, {@code movies_directors.director_id}, {@code movies_crew.person_id}. */
    static final class CatalogPeople implements SliceRule {
        static final List<String> OWNERS = List.of("roles.actor_id", "movies_directors.director_id", "movies_crew.person_id");
        private int person;
        private OwnKeys[] owners;

        @Override
        public void bind(RuleContext ctx) {
            person = ctx.col("person_id");
            owners = OWNERS.stream().map(ctx::own).toArray(OwnKeys[]::new);
        }

        @Override
        public boolean keep(Row row) {
            long p = row.asLong(person);
            for (OwnKeys o : owners) if (o.contains(p)) return true;
            return false;
        }
    }

    /** Событие журнала изменений — своё строки темы: подписка, оценка, подборка (по ключу события). */
    static final class CdcOwner implements SliceRule {
        private int topic, key;
        private OwnKeys subscriptions, ratings, collections;

        @Override
        public void bind(RuleContext ctx) {
            topic = ctx.col("topic");
            key = ctx.col("key");
            subscriptions = ctx.own("subscriptions");
            ratings = ctx.own("ratings");
            collections = ctx.own("collections");
        }

        @Override
        public boolean keep(Row row) {
            String t = row.text(topic), k = row.text(key);
            String table = t.substring(t.lastIndexOf('.') + 1);
            return switch (table) {
                case "subscriptions" -> subscriptions.contains(field(k, "id"));
                case "ratings" -> ratings.contains(field(k, "id"));
                case "collection_items" -> collections.contains(field(k, "collection_id"));
                default -> throw new IllegalStateException("cdc_events: тема без владельца — " + t);
            };
        }

        /** Целое поле {@code name} компактного JSON ключа ({@code {"id":17}}, {@code {"collection_id":3,"movie_id":42}}). */
        static long field(String json, String name) {
            String head = "\"" + name + "\":";
            int at = json.indexOf(head);
            if (at < 0) throw new IllegalStateException("cdc_events: в ключе " + json + " нет поля " + name);
            int i = at + head.length(), j = i;
            if (j < json.length() && json.charAt(j) == '-') j++;
            while (j < json.length() && Character.isDigit(json.charAt(j))) j++;
            if (j == i) throw new IllegalStateException("cdc_events: поле " + name + " ключа " + json + " — не целое");
            return Long.parseLong(json.substring(i, j));
        }
    }
}
