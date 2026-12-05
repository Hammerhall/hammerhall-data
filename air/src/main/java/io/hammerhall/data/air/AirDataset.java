package io.hammerhall.data.air;

import io.hammerhall.data.air.dump.DumpScan;
import io.hammerhall.data.air.dump.DumpSource;
import io.hammerhall.data.air.dump.PgValues;
import io.hammerhall.data.air.load.NetworkModule;
import io.hammerhall.data.air.load.SalesModule;
import io.hammerhall.data.air.select.Seasonality;
import io.hammerhall.data.air.select.Selection;
import io.hammerhall.data.air.world.World;
import io.hammerhall.data.air.world.WorldSource;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Набор {@code air-data-v1} — «Авиаперевозки»: контракт домена с ядром ({@link Dataset}). Генератор здесь — импорт:
 * вход — выгрузка демобазы Postgres Pro «Авиаперевозки» 2.0 (pg_dump текстом): {@code demo-20250901-730d} изменённого
 * генератора {@code air/gen} (сеть из 304 аэропортов), частями. Разбор — тот же, что у прежней сборки на Python и
 * DuckDB (сверено на выгрузке первого выпуска — {@code RealDumpTest}). Паспорт — {@code air/dataset.properties}. Ещё
 * два входа — страны и города набора «Мир» ({@code wld-data-v1}): страна, рынок и город аэропорта.
 *
 * <p>Выгрузка — одним файлом (вход {@code dump}) или частями ({@code dump1 … dumpN}: файл, разрезанный по байтам,
 * {@code …sql.gz.part-000}, {@code …part-001}, …): части читаются подряд одним потоком, у каждой — своя sha256 в
 * паспорте ({@link #DUMP_PARTS}).
 *
 * <p>Два прохода по выгрузке: первый ({@link #readInputs}) — sha256, справочники, ключи билетов и перелётов; второй
 * (модуль продаж) — строки броней, билетов, перелётов и талонов отбора. Профиль {@code small} — подмножество броней
 * {@code full} ({@link Selection}); справочники и рейсы — целиком в любом профиле.
 */
public final class AirDataset implements Dataset {
    public static final String CODE = "air";
    public static final String GENERATOR_VERSION = "air-gen 0.3.0";
    /** Seed влияет только на выборку броней профиля меньше {@code full}. */
    public static final long DEFAULT_SEED = 20250901L;
    /**
     * Окно данных выгрузки: продажи — с 01.09.2025, рейсы — 01.10.2025 … 30.10.2027; «сейчас» — 01.09.2027 00:00 UTC
     * (рейсы до него прилетели или отменены, после — по расписанию). Окно задаёт выгрузка: {@code --to} не меняет данные
     * и не принимается.
     */
    public static final Period PERIOD = new Period(LocalDate.of(2025, 9, 1), Period.COMMON_TO, Period.COMMON_NOW,
            ZoneId.of("UTC"));
    /**
     * Выгрузка демобазы — снимок в выпуске {@link #DUMP_RELEASE}: одним файлом — вход {@code dump}; частями (по
     * порядку) — {@code dump1 … dumpN}, имя файла части — {@code <выгрузка>.sql.gz.part-000} и т. д. (как пишет
     * {@code split -b … -d -a 3}). sha256 каждой части — та же, что в паспорте ({@code input.<вход>.sha256}).
     */
    public static final List<Input> DUMP_PARTS = List.of(
            new Input("dump1", "demo-20250901-730d.sql.gz.part-000", null,
                    "4b60d0f92521c789e2743f5c095195314561d176e2a582786e7d18924b9d0e26"),
            new Input("dump2", "demo-20250901-730d.sql.gz.part-001", null,
                    "48310a8d990fd6e3fb7776f011e05158d57106df95186eff97ed762a5f2942e3"));
    public static final String DUMP_RELEASE = "air-source-20261128";
    public static final String SOURCE = "Postgres Pro demo database «Airlines» 2.0, modified generator (air/gen), "
            + "demo-20250901-730d (730 days), MIT © 2025 Postgres Professional";
    /** Лицензия выгрузки — для манифеста. */
    public static final String DUMP_LICENSE = "MIT, Copyright (c) 2025 Postgres Professional";
    /**
     * Города набора «Мир» ({@code cities.tsv.gz} выпуска {@link #WORLD_RELEASE}): город аэропорта. Сумма содержимого —
     * та же, что в паспорте ({@code input.cities.sha256_tsv}).
     */
    public static final Input CITIES = new Input("cities", World.CITIES_FILE,
            "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f", null);
    /** Страны набора «Мир» ({@code countries.tsv.gz}): код страны ISO 3166-1 alpha-3 и рынок аэропорта. */
    public static final Input COUNTRIES = new Input("countries", World.COUNTRIES_FILE,
            "d1092f7e875d2cc9146b212529e36a242ed770a8bcbf72d7481832682419c1d1", null);
    public static final String WORLD_RELEASE = "wld-data-v1";
    /** Лицензия «Мира» в части, которую берёт сборка (коды стран, часть света, города — GeoNames). */
    public static final String WORLD_LICENSE = "GeoNames (CC BY 4.0), via wld-data-v1";

    private final List<Input> dumpParts;
    private final DumpSource source;
    private final WorldSource world = new WorldSource();

    /** Набор с выгрузкой паспорта ({@link #DUMP_PARTS}). */
    public AirDataset() {
        this(DUMP_PARTS);
    }

    /** Набор с другой раскладкой выгрузки (для тестов: та же выгрузка частями). */
    AirDataset(List<Input> dumpParts) {
        if (dumpParts.isEmpty()) throw new IllegalArgumentException("нет частей выгрузки");
        for (int i = 0; i < dumpParts.size(); i++) {
            String want = dumpParts.size() == 1 ? "dump" : "dump" + (i + 1);
            if (!dumpParts.get(i).name().equals(want)) {
                throw new IllegalArgumentException("часть выгрузки " + (i + 1) + " — вход " + want + ", а не " + dumpParts.get(i).name());
            }
        }
        this.dumpParts = List.copyOf(dumpParts);
        List<String> names = new ArrayList<>();
        for (Input in : dumpParts) names.add(in.name());
        this.source = new DumpSource(names);
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Авиаперевозки";
    }

    @Override
    public String version() {
        return AirSchema.VERSION;
    }

    @Override
    public String generatorVersion() {
        return GENERATOR_VERSION;
    }

    @Override
    public long defaultSeed() {
        return DEFAULT_SEED;
    }

    @Override
    public Period period() {
        return PERIOD;
    }

    @Override
    public Schema schema() {
        return AirSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new NetworkModule(source, world), new SalesModule(source, world));
    }

    @Override
    public Release.Docs docs() {
        return new AirDocs();
    }

    /** Входы: части выгрузки по порядку, затем города и страны «Мира». */
    @Override
    public List<Input> inputs() {
        List<Input> out = new ArrayList<>(dumpParts);
        out.add(CITIES);
        out.add(COUNTRIES);
        return List.copyOf(out);
    }

    /** Части выгрузки этого набора (входы {@code dump} или {@code dump1 … dumpN}). */
    public List<Input> dumpParts() {
        return dumpParts;
    }

    /**
     * Первый проход по выгрузке ({@link DumpScan}) и сверка sha256 каждой её части с паспортом — в том же проходе;
     * затем страны и города «Мира» и их {@code sha256_tsv}. В паспорте суммы нет (заглушка до выкладки снимка) или
     * она другая: {@code strict} — ошибка, иначе — предупреждение. В манифест — по записи на часть выгрузки и на файл
     * «Мира».
     */
    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        if (!cfg.period().equals(PERIOD)) {
            throw new IllegalArgumentException("air: окно задаёт выгрузка, --to не поддерживается");
        }
        DumpScan s = source.scan(cfg);
        List<String> problems = new ArrayList<>();
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < dumpParts.size(); i++) {
            Input want = dumpParts.get(i);
            String have = s.result.parts().get(i).sha256();
            if (want.sha256() == null || want.sha256().isEmpty()) {
                problems.add("в паспорте нет sha256 выгрузки (input." + want.name() + ".sha256 — заглушка): сверить не с чем; у "
                        + s.result.parts().get(i).file() + " — " + have);
            } else if (!want.sha256().equals(have)) {
                problems.add(want.file() + ": sha256 " + have + ", в паспорте " + want.sha256());
            }
            Map<String, Object> in = new LinkedHashMap<>();
            in.put("name", want.file());
            in.put("release", DUMP_RELEASE);
            in.put("license", DUMP_LICENSE);
            in.put("sha256", have);
            out.add(in);
        }
        World w = world.load(cfg.input(CITIES.name()), cfg.input(COUNTRIES.name()));
        String[][] sums = {{CITIES.file(), CITIES.name(), CITIES.sha256Tsv(), w.citiesSha256Tsv(), Integer.toString(w.cityCount())},
                {COUNTRIES.file(), COUNTRIES.name(), COUNTRIES.sha256Tsv(), w.countriesSha256Tsv(),
                        Integer.toString(w.countries().size())}};
        for (String[] x : sums) {
            if (x[2] == null || x[2].isEmpty() || x[2].matches("0+")) {
                problems.add("в паспорте нет sha256_tsv " + x[0] + " (input." + x[1] + ".sha256_tsv — заглушка): сверить не с чем; у этого — " + x[3]);
            } else if (!x[2].equals(x[3])) {
                problems.add(x[0] + ": sha256_tsv " + x[3] + ", в паспорте " + x[2] + " — не " + WORLD_RELEASE);
            }
            Map<String, Object> in = new LinkedHashMap<>();
            in.put("name", x[0]);
            in.put("release", WORLD_RELEASE);
            in.put("license", WORLD_LICENSE);
            in.put("rows", Long.parseLong(x[4]));
            in.put("sha256_tsv", x[3]);
            out.add(in);
        }
        if (!problems.isEmpty()) {
            if (strict) throw new IllegalStateException(String.join("; ", problems));
            for (String p : problems) System.out.println("ВНИМАНИЕ: " + p);
        }
        return out;
    }

    /**
     * Поля выпуска {@code air-data-v1} сверх полей ядра: источник, «сейчас», последняя продажа выгрузки, брони выгрузки
     * и оставленные моделью (и у скольких регион решён по подрегиону страны), модель отбора, счёт стран, рынков и городов
     * аэропортов, сеть маршрутов; у профиля меньше {@code full} — ещё его выборка.
     */
    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", SOURCE);
        m.put("now", PERIOD.now().toString());
        DumpScan s = source.scanned();
        m.put("last_booking", s == null ? null : s.lastBooking);
        Selection.Stats st = ctx.has(NetworkModule.SELECTION) ? ctx.get(NetworkModule.SELECTION).stats() : null;
        m.put("bookings_total", st == null ? null : st.bookings());
        m.put("bookings_kept", st == null ? null : st.keptByModel());
        m.put("bookings_region_by_subregion", st == null ? null : st.regionBySubregion());
        m.put("selection", Seasonality.manifest());
        NetworkModule.Places pl = ctx.has(NetworkModule.PLACES) ? ctx.get(NetworkModule.PLACES) : null;
        Map<String, Object> ap = new LinkedHashMap<>();
        ap.put("airports", pl == null ? null : pl.airports());
        ap.put("country_code", pl == null ? null : pl.withCountry());
        ap.put("market", pl == null ? null : pl.withMarket());
        ap.put("city_by_name", pl == null ? null : pl.cityByName());
        ap.put("city_nearest", pl == null ? null : pl.cityNearest());
        ap.put("no_city", pl == null ? null : pl.noCity());
        ap.put("city_max_km", (long) World.MAX_KM);
        m.put("airports_places", ap);
        Map<String, Object> net = new LinkedHashMap<>();
        net.put("airports", pl == null ? null : pl.network());
        net.put("countries", pl == null ? null : pl.networkCountries());
        net.put("by_market", pl == null ? null : new LinkedHashMap<>(pl.networkByMarket()));
        net.put("without_market", pl == null ? null : pl.networkWithoutMarket());
        m.put("network", net);
        if (ctx.profile() != Profile.FULL) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("unit", "booking");
            p.put("key", "unit(seed, 'air.small', fnv64(book_ref)) < scale, among bookings kept by selection");
            p.put("scale", String.valueOf(ctx.profile().scale()));
            p.put("bookings", st == null ? null : st.inProfile());
            m.put("profile_sample", p);
        }
        return m;
    }

    /** Формат выпуска {@code air-data-v1}; время — по {@link PgValues#ROUNDING}. */
    @Override
    public Map<String, Object> format() {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("encoding", "UTF-8");
        f.put("delimiter", "TAB");
        f.put("header", true);
        f.put("null", "empty field");
        f.put("time", PgValues.timeFormatNote());
        f.put("boolean", "t / f");
        f.put("money", "decimal string, 2 digits, as in the source");
        f.put("compression", "gzip, mtime=0");
        return f;
    }

    /** Как у выпуска {@code air-data-v1} (CPython, gzip 9): при том же содержимом совпадают и байты файлов. */
    @Override
    public int gzipLevel() {
        return 9;
    }

    @Override
    public GzipTsvFile.Header gzipHeader() {
        return GzipTsvFile.Header.CPYTHON;
    }
}
