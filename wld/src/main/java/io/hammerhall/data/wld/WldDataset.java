package io.hammerhall.data.wld;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.wld.build.ReferenceModule;
import io.hammerhall.data.wld.build.Rules;
import io.hammerhall.data.wld.build.Russia;
import io.hammerhall.data.wld.build.World;
import io.hammerhall.data.wld.build.WorldModule;
import io.hammerhall.data.wld.source.NsiData;
import io.hammerhall.data.wld.source.NsiSource;
import io.hammerhall.data.wld.source.SnapshotSource;
import io.hammerhall.data.wld.source.SourceData;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Набор {@code wld-data-v1} — «Мир»: контракт домена с ядром ({@link Dataset}). Генератор — импорт: вход — снимок
 * открытых источников {@code wld-source-YYYYMMDD.zip} (GeoNames, World Bank, Unicode CLDR, Wikidata) из выпуска этого
 * репозитория, выход — пять таблиц ({@link WldSchema}). Случайности нет: выпуск — функция снимка и профиля; профиль
 * меняет только порог населения городов ({@link Rules#minPopulation}). Паспорт — {@code wld/dataset.properties}.
 */
public final class WldDataset implements Dataset {
    public static final String CODE = "wld";
    public static final String GENERATOR_VERSION = "wld-gen 0.2.0";
    /** Случайности в наборе нет: seed в манифесте есть (как у всех наборов), на содержимое не влияет. */
    public static final long DEFAULT_SEED = 20261123L;
    /** Снимок источников: выпуск этого репозитория; файл и sha256 — те же, что в паспорте. */
    public static final String SNAPSHOT = "wld-source-20261123";
    public static final Input SOURCE = new Input("source", SNAPSHOT + ".zip", null,
            "c1dbea75bb4d06b11724ddb7e27135d3cf4667867a74e78fc99e635342babac9");
    /**
     * Снимок справочника (НСИ; часть {@code reference} снимка {@code wld-source-*}): только закреплённые версии пакетов —
     * тот же {@code fetch.py} собирает его побайтно; файл и sha256 — те же, что в паспорте ({@code input.nsi.*}).
     */
    public static final String NSI_SNAPSHOT = "wld-source-20261207";
    public static final Input NSI = new Input("nsi", NSI_SNAPSHOT + ".zip", null,
            "f5920344d0bf6392fab4266686eae6e5f1dc7b549ccb0e090f78831f955aeb66");
    /** Дата снимка (из его имени) — конец окна и «сейчас» выпуска; данные — с 1960 года (ряды World Bank). */
    public static final LocalDate SNAPSHOT_DATE = LocalDate.parse(SNAPSHOT.substring("wld-source-".length()),
            DateTimeFormatter.BASIC_ISO_DATE);
    public static final Period PERIOD = new Period(LocalDate.of(World.FIRST_YEAR, 1, 1), SNAPSHOT_DATE,
            SNAPSHOT_DATE.atStartOfDay(ZoneOffset.UTC).toInstant(), ZoneId.of("UTC"));
    /** Источники и лицензии снимка v1 (вход {@code source}) — для манифеста. */
    public static final String SOURCES = "GeoNames (CC BY 4.0), World Bank Open Data (CC BY 4.0), Unicode CLDR 49 "
            + "(Unicode License v3), Wikidata (CC0)";
    /** Источники и лицензии снимка справочника (вход {@code nsi}). */
    public static final String NSI_SOURCES = "Unicode CLDR 49 (Unicode License v3), IANA Time Zone Database (public domain), "
            + "holidays (MIT), iso-codes (LGPL-2.1-or-later)";
    /** Все источники выпуска — поле {@code source} манифеста. */
    public static final String ALL_SOURCES = SOURCES + ", IANA Time Zone Database (public domain), holidays (MIT), "
            + "iso-codes (LGPL-2.1-or-later); Russian Federation official documents: Labour Code, government decrees, Constitution "
            + "(not subject to copyright)";

    private final SnapshotSource source = new SnapshotSource();
    private final NsiSource nsi = new NsiSource();
    private final Exclusions exclusions;

    public WldDataset() {
        this(Exclusions.DEFAULT);
    }

    /** Набор с другими списками исключений — для тестов. */
    public WldDataset(Exclusions exclusions) {
        this.exclusions = exclusions;
    }

    public Exclusions exclusions() {
        return exclusions;
    }

    /** Снимок этого набора (после {@link #readInputs} — прочитан). */
    public SnapshotSource source() {
        return source;
    }

    /** Снимок справочника (после {@link #readInputs} — прочитан). */
    public NsiSource nsi() {
        return nsi;
    }

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Мир";
    }

    @Override
    public String version() {
        return WldSchema.VERSION;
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
        return WldSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new WorldModule(source, exclusions, SOURCE.sha256()), new ReferenceModule(source, nsi, exclusions));
    }

    @Override
    public Release.Docs docs() {
        return new WldDocs(source, nsi);
    }

    @Override
    public List<Input> inputs() {
        return List.of(SOURCE, NSI);
    }

    /**
     * Снимок: sha256 файла — против паспорта (в паспорте заглушка или другая сумма: {@code strict} — ошибка, иначе —
     * предупреждение), затем разбор ({@link SourceData#read}). Имя снимка в манифесте — из его {@code fetch.json}, не
     * из имени файла: тождество выпуска зависит только от содержимого.
     */
    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        if (!cfg.period().equals(PERIOD)) {
            throw new IllegalArgumentException("wld: окно задаёт снимок источников, --to не поддерживается");
        }
        SourceData d = source.load(cfg.input(SOURCE.name()));
        String have = source.sha256();
        String msg = SOURCE.sha256().matches("0+")
                ? "в паспорте нет sha256 снимка (input.source.sha256 — заглушка): сверить не с чем; у этого — " + have
                : !SOURCE.sha256().equals(have) ? SOURCE.file() + ": sha256 " + have + ", в паспорте " + SOURCE.sha256() : null;
        if (msg != null) {
            if (strict) throw new IllegalStateException(msg);
            System.out.println("ВНИМАНИЕ: " + msg);
        }
        if (!SNAPSHOT.equals(d.snapshot())) {
            String m = "снимок " + d.snapshot() + " (fetch.json), а набор собирается из " + SNAPSHOT;
            if (strict) throw new IllegalStateException(m);
            System.out.println("ВНИМАНИЕ: " + m);
        }
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("name", d.snapshot() + ".zip");
        in.put("release", d.snapshot());
        in.put("fetched_at", d.fetchedAt());
        in.put("license", SOURCES);
        in.put("sha256", have);

        NsiData n = nsi.load(cfg.input(NSI.name()));
        String haveNsi = nsi.sha256();
        String m2 = NSI.sha256().matches("0+")
                ? "в паспорте нет sha256 снимка справочника (input.nsi.sha256 — заглушка): сверить не с чем; у этого — " + haveNsi
                : !NSI.sha256().equals(haveNsi) ? NSI.file() + ": sha256 " + haveNsi + ", в паспорте " + NSI.sha256() : null;
        if (m2 == null && !NSI_SNAPSHOT.equals(n.snapshot())) {
            m2 = "снимок справочника " + n.snapshot() + " (fetch.json), а набор собирается из " + NSI_SNAPSHOT;
        }
        if (m2 != null) {
            if (strict) throw new IllegalStateException(m2);
            System.out.println("ВНИМАНИЕ: " + m2);
        }
        Map<String, Object> in2 = new LinkedHashMap<>();
        in2.put("name", n.snapshot() + ".zip");
        in2.put("release", n.snapshot());
        in2.put("part", n.part());
        in2.put("versions", n.versions());
        in2.put("license", NSI_SOURCES);
        in2.put("sha256", haveNsi);
        return List.of(in, in2);
    }

    /** Поля выпуска сверх полей ядра: источники, порог городов профиля, последний год рядов World Bank. */
    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", ALL_SOURCES);
        World w = ctx.has(WorldModule.WORLD) ? ctx.get(WorldModule.WORLD) : null;
        Map<String, Object> cities = new LinkedHashMap<>();
        cities.put("min_population", Rules.minPopulation(ctx.profile()));
        cities.put("capitals", "all capitals, whatever their population");
        m.put("cities", cities);
        m.put("world_bank_years", w == null || w.lastYear() == null ? null
                : World.FIRST_YEAR + "-" + w.lastYear());
        Map<String, Object> ref = new LinkedHashMap<>();
        ref.put("profiles", "reference tables are the same in every profile");
        ref.put("calendar", "Russia, " + Russia.FIRST_YEAR + "-" + Russia.LAST_YEAR + "; official (government decrees) "
                + Russia.DECREES.keySet().stream().min(Integer::compare).orElseThrow() + "-"
                + Russia.DECREES.keySet().stream().max(Integer::compare).orElseThrow() + ", later years forecast by the Labour Code");
        ref.put("holidays", Russia.FIRST_YEAR + "-" + Russia.LAST_YEAR + ", national (public), no subdivisions");
        ref.put("timezone_offsets", nsi.isLoaded() ? "January 1 and July 1, " + ReferenceModule.zoneYear(nsi.loaded()) + ", 12:00 UTC" : null);
        ref.put("timezone_transitions", Russia.FIRST_YEAR + "-01-01T00:00:00Z/" + (Russia.LAST_YEAR + 1) + "-01-01T00:00:00Z");
        m.put("reference", ref);
        return m;
    }

    /** Формат ядра; деньги — миллионы долларов США; даты и моменты — у справочника. */
    @Override
    public Map<String, Object> format() {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("encoding", "UTF-8");
        f.put("delimiter", "TAB");
        f.put("header", true);
        f.put("null", "empty field");
        f.put("decimal", "point, no trailing zeros");
        f.put("money", "millions of current US dollars, 2 digits, half-even");
        f.put("date", "ISO 8601, YYYY-MM-DD");
        f.put("time", "Unix seconds, UTC");
        f.put("offset", "minutes east of UTC");
        f.put("boolean", "t / f");
        f.put("compression", "gzip, mtime=0");
        return f;
    }
}
