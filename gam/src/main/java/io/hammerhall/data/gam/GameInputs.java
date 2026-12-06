package io.hammerhall.data.gam;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.gam.io.TsvIn;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Входы набора — полные выпуски «Мира» и Movie (у всех профилей одни и те же). Каждый файл читается один раз: сумма
 * sha256_tsv сверяется с паспортом, строки разбираются в {@link Loaded} — его берут модули {@code world} и
 * {@code people} ({@link #load}).
 */
public final class GameInputs {
    /** Вход: имя в паспорте, файл, выпуск, эталон sha256_tsv. */
    public record In(String name, String file, String release, String sha256Tsv) {
        public Dataset.Input input() {
            return new Dataset.Input(name, file, sha256Tsv, null);
        }
    }

    public static final List<In> INPUTS = List.of(
            new In("cities", "cities.tsv.gz", "wld-data-v1", "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
            new In("countries", "countries.tsv.gz", "wld-data-v1", "d1092f7e875d2cc9146b212529e36a242ed770a8bcbf72d7481832682419c1d1"),
            new In("movie_users", "users.tsv.gz", "mov-data-v1", "8dcfbeb7dc791ec5a13b52624d02ca2d8066926172f2efa396c9f952ba9d3339"),
            new In("movie_subscriptions", "subscriptions.tsv.gz", "mov-data-v1", "388b6eb71f2411b992380d66b788f98f3721ff7454d66e8a02f41bd949d96c4d"),
            new In("movie_devices", "devices.tsv.gz", "mov-data-v1", "36c6ee8b1ae43fe171590ce75b9bc18f15cd5f9c00f2563e078042874b5efd2b"));

    /** Город «Мира». */
    public record City(long id, String country, long population, double lat, double lon, String zone) {
    }

    /** Страна «Мира»: код alpha-3, alpha-2, столица (cities.id или 0). */
    public record Country(String code, String code2, long capital) {
    }

    /** Пользователь Movie: пол, год рождения, город, регистрация, удаление (0 — нет). */
    public record MovieUser(int id, int birthYear, long cityId, long registeredAt, long deletedAt) {
    }

    /** Подписка Movie: доступ — [startedAt, endsAt). */
    public record MovieSub(int id, int userId, long startedAt, long endsAt) {
    }

    /** Итог разбора входов. */
    public static final class Loaded {
        public final List<City> cities = new ArrayList<>();
        public final Map<Long, City> cityById = new HashMap<>();
        public final Map<String, Country> countries = new LinkedHashMap<>();
        public final List<MovieUser> movieUsers = new ArrayList<>();
        /** Подписки пользователя Movie по началу. */
        public final Map<Integer, List<MovieSub>> subsByUser = new HashMap<>();
        /** Первое появление приставки «Свартальвхейм Бокс» (Box и Box Pro) у пользователя Movie. */
        public final Map<Integer, Long> boxFirstSeen = new HashMap<>();
        public List<Map<String, Object>> manifest;
    }

    private static Config lastConfig;
    private static Loaded last;

    private GameInputs() {
    }

    /** {@link Dataset#readInputs}: разбор и сверка; итог запоминается для модулей. */
    public static synchronized List<Map<String, Object>> verify(Config cfg, boolean strict) throws IOException {
        Loaded l = parse(cfg, strict);
        lastConfig = cfg;
        last = l;
        return l.manifest;
    }

    /** Разобранные входы этого прогона (если {@link #verify} не звали — разобрать сейчас, расхождения — предупреждением). */
    public static synchronized Loaded load(Config cfg) throws IOException {
        if (last != null && cfg.equals(lastConfig)) return last;
        verify(cfg, false);
        return last;
    }

    private static Loaded parse(Config cfg, boolean strict) throws IOException {
        Loaded l = new Loaded();
        Map<String, TsvIn.Result> got = new HashMap<>();
        got.put("countries", TsvIn.read(cfg.input("countries"), r -> l.countries.put(r.get("code"),
                new Country(r.get("code"), r.get("code2"), r.isNull("capital") ? 0 : r.getLong("capital")))));
        got.put("cities", TsvIn.read(cfg.input("cities"), r -> {
            City c = new City(r.getLong("id"), r.get("country_code"), r.isNull("population") ? 0 : r.getLong("population"),
                    Double.parseDouble(r.get("latitude")), Double.parseDouble(r.get("longitude")), r.get("timezone"));
            l.cities.add(c);
            l.cityById.put(c.id(), c);
        }));
        got.put("movie_users", TsvIn.read(cfg.input("movie_users"), r -> l.movieUsers.add(new MovieUser(r.getInt("id"),
                r.getInt("birth_year"), r.getLong("city_id"), r.getLong("registered_at"),
                r.isNull("deleted_at") ? 0 : r.getLong("deleted_at")))));
        got.put("movie_subscriptions", TsvIn.read(cfg.input("movie_subscriptions"), r -> {
            MovieSub s = new MovieSub(r.getInt("id"), r.getInt("user_id"), r.getLong("started_at"), r.getLong("ends_at"));
            l.subsByUser.computeIfAbsent(s.userId(), k -> new ArrayList<>()).add(s);
        }));
        got.put("movie_devices", TsvIn.read(cfg.input("movie_devices"), r -> {
            String model = r.get("model");
            if (!model.startsWith("Svartalfheim Box")) return;
            l.boxFirstSeen.merge(r.getInt("user_id"), r.getLong("first_seen_at"), Math::min);
        }));
        for (List<MovieSub> subs : l.subsByUser.values()) {
            subs.sort((a, b) -> a.startedAt() != b.startedAt() ? Long.compare(a.startedAt(), b.startedAt())
                    : Integer.compare(a.id(), b.id()));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (In in : INPUTS) {
            TsvIn.Result r = got.get(in.name());
            if (r == null) throw new IllegalStateException("вход " + in.name() + " не прочитан");
            if (!r.sha256Tsv().equals(in.sha256Tsv())) {
                String msg = in.name() + " (" + cfg.input(in.name()) + "): sha256_tsv " + r.sha256Tsv() + ", в паспорте "
                        + in.sha256Tsv();
                if (strict) throw new IllegalStateException(msg);
                System.out.println("ВНИМАНИЕ: " + msg);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", in.file());
            m.put("input", in.name());
            m.put("release", in.release());
            m.put("rows", r.rows());
            m.put("sha256_tsv", r.sha256Tsv());
            out.add(m);
        }
        l.manifest = out;
        return l;
    }
}
