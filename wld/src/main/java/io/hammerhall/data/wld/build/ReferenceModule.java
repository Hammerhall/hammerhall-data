package io.hammerhall.data.wld.build;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.wld.Exclusions;
import io.hammerhall.data.wld.source.NsiData;
import io.hammerhall.data.wld.source.NsiSource;
import io.hammerhall.data.wld.source.SnapshotSource;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Модуль справочника (НСИ): после {@link WorldModule} — из собранного мира, снимка v1 (регионы, реквизиты) и снимка
 * справочника ({@code nsi}) пишет одиннадцать таблиц, одни во всех профилях ({@link Reference}).
 */
public final class ReferenceModule implements Module {
    public static final Key<Reference> REFERENCE = Key.of("wld.reference");

    private final SnapshotSource source;
    private final NsiSource nsi;
    private final Exclusions exclusions;

    public ReferenceModule(SnapshotSource source, NsiSource nsi, Exclusions exclusions) {
        this.source = source;
        this.nsi = nsi;
        this.exclusions = exclusions;
    }

    @Override
    public String name() {
        return "reference";
    }

    @Override
    public List<String> tables() {
        return List.of("languages", "country_details", "country_codes", "currencies", "country_currencies", "subdivisions",
                "federal_districts", "timezones", "timezone_transitions", "holidays", "work_calendar");
    }

    /** Год смещений поясов — год снимка справочника ({@code wld-source-YYYYMMDD}). */
    public static int zoneYear(NsiData d) {
        return Integer.parseInt(d.snapshot().substring("wld-source-".length(), "wld-source-".length() + 4));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(WorldModule.WORLD);
        NsiData d = nsi.load(ctx.config().input("nsi"));
        Reference r = Reference.build(w, source.loaded(), d, exclusions, zoneYear(d));
        ctx.put(REFERENCE, r);
        ctx.log("справочник " + d.snapshot() + " (" + d.versions() + "): " + r.stats());

        TableSink s = ctx.sink("languages");
        for (Reference.Language l : r.languages()) {
            s.add(l.code(), l.baseCode(), l.script(), l.iso6391(), l.iso6392b(), l.iso6393(), l.scope(), l.type(), l.retired(), l.name(),
                    l.nameRu());
        }
        ctx.close("languages");

        s = ctx.sink("country_details");
        for (Reference.CountryDetail c : r.details()) {
            s.add(c.countryCode(), c.numericCode(), c.currencyCode(), c.phoneCode(), c.tld(), c.postalCodeFormat(), c.firstDay(),
                    c.weekendStart(), c.weekendEnd(), c.measurementSystem(), c.paperSize(), c.flag());
        }
        ctx.close("country_details");

        s = ctx.sink("country_codes");
        for (Reference.CountryCode c : r.codes()) {
            s.add(c.code(), c.code2(), c.code4(), c.numericCode(), c.kind(), c.name(), c.nameRu(),
                    c.withdrawn() == null ? null : c.withdrawn().shortValue());
        }
        ctx.close("country_codes");

        s = ctx.sink("currencies");
        for (Reference.Currency c : r.currencies()) {
            s.add(c.code(), c.numericCode(), c.name(), c.nameRu(), c.symbol(), c.symbolNarrow(), (short) c.minorUnits(),
                    (short) c.cashMinorUnits());
        }
        ctx.close("currencies");

        s = ctx.sink("country_currencies");
        for (Reference.CountryCurrency c : r.countryCurrencies()) {
            s.add(c.countryCode(), (short) c.position(), c.currencyCode(), c.validFrom(), c.validTo(), c.tender(), c.primary());
        }
        ctx.close("country_currencies");

        s = ctx.sink("subdivisions");
        for (Reference.Subdivision c : r.subdivisions()) {
            s.add(c.countryCode(), c.name(), c.code(), c.nameAscii(), Math.toIntExact(c.geonameid()), c.nameRu(), c.isoCode(),
                    c.federalDistrict());
        }
        ctx.close("subdivisions");

        s = ctx.sink("federal_districts");
        for (Russia.District c : r.districts()) s.add(c.code(), c.name(), c.nameRu());
        ctx.close("federal_districts");

        s = ctx.sink("timezones");
        for (Reference.Timezone z : r.timezones()) {
            s.add(z.id(), z.countryCode(), z.canonical(), z.offsetJan(), z.offsetJul(), z.standardOffset(), z.windowsZone());
        }
        ctx.close("timezones");

        s = ctx.sink("timezone_transitions");
        for (Reference.Transition t : r.transitions()) {
            s.add(t.zone(), t.at(), t.offsetBefore(), t.offsetAfter(), t.dst(), t.abbreviation());
        }
        ctx.close("timezone_transitions");

        s = ctx.sink("holidays");
        for (Reference.Holiday h : r.holidays()) {
            s.add(h.countryCode(), h.date(), h.name(), h.nameLocal(), h.nameRu(), h.observed(), h.estimated(), h.source());
        }
        ctx.close("holidays");

        s = ctx.sink("work_calendar");
        for (Reference.CalendarDay c : r.calendar()) {
            s.add(c.countryCode(), c.date(), c.kind(), c.shortened(), (short) c.hours(), c.basis(), c.official());
        }
        ctx.close("work_calendar");
    }

    /** Самопроверки справочника (§ «Самопроверки» README): валюты, календарь России, пояса, праздники. */
    @Override
    @SuppressWarnings("unchecked")
    public void check(GenContext ctx, CheckReport report) {
        Reference r = ctx.get(REFERENCE);
        World w = ctx.get(WorldModule.WORLD);

        // валюты: без основной валюты — только страны части света Antarctica
        List<String> noCurrency = new ArrayList<>((List<String>) r.stats().get("countries_without_currency"));
        for (World.Country c : w.countries()) if (c.continent().equals("Antarctica")) noCurrency.remove(c.code());
        report.expectNone("валюты: у каждой страны, кроме Антарктики, есть основная", noCurrency,
                "без основной валюты — " + r.stats().get("countries_without_currency"));
        List<String> badDigits = new ArrayList<>();
        Map<String, Integer> digits = new HashMap<>();
        for (Reference.Currency c : r.currencies()) {
            digits.put(c.code(), c.minorUnits());
            if (!Set.of(0, 2, 3, 4).contains(c.minorUnits())) badDigits.add(c.code() + " " + c.minorUnits());
        }
        for (Map.Entry<String, Integer> e : Map.of("JPY", 0, "KRW", 0, "RUB", 2).entrySet()) {
            if (digits.containsKey(e.getKey()) && !digits.get(e.getKey()).equals(e.getValue())) badDigits.add(e.getKey() + " " + digits.get(e.getKey()));
        }
        report.expectNone("валюты: знаков 0, 2, 3 или 4; JPY и KRW — 0, RUB — 2", badDigits, "валют " + r.currencies().size()
                + "; основная по CLDR не как в GeoNames — " + r.stats().get("currency_mismatch_geonames"));

        // календарь России
        if (!r.calendar().isEmpty()) {
            Map<Integer, int[]> perYear = new TreeMap<>();
            List<String> bad = new ArrayList<>();
            for (Reference.CalendarDay d : r.calendar()) {
                int[] a = perYear.computeIfAbsent(d.date().getYear(), k -> new int[2]);
                if (d.kind().equals("working") || d.kind().equals("working_weekend")) a[0]++;
                a[1] += d.hours();
                if (Russia.holiday(d.date()) != null && !d.kind().equals("holiday")) bad.add(d.date() + " — праздник ст. 112, а " + d.kind());
                if (d.date().equals(LocalDate.of(2027, 2, 20)) && !d.kind().equals("working_weekend")) bad.add("2027-02-20 — " + d.kind());
            }
            for (int y = 2025; y <= 2027; y++) {
                int[] a = perYear.get(y);
                if (a[0] != 247 || a[1] != 1972) bad.add(y + ": рабочих дней " + a[0] + ", часов " + a[1] + " (нужно 247 и 1972)");
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, int[]> e : perYear.entrySet()) {
                sb.append(e.getKey()).append(" — ").append(e.getValue()[0]).append(" дн., ").append(e.getValue()[1]).append(" ч; ");
            }
            report.expectNone("календарь России: 2025–2027 — по 247 рабочих дней и 1972 часа, 20.02.2027 рабочая, праздники ст. 112 "
                    + "нерабочие", bad, sb.toString().strip());
            report.ok("праздники России по правилам и строки пакета holidays", russiaVsPackage(r, nsi.loaded()));
        }

        // пояса
        List<String> badZones = new ArrayList<>();
        Map<String, Reference.Timezone> byId = new HashMap<>();
        for (Reference.Timezone z : r.timezones()) byId.put(z.id(), z);
        for (Reference.Timezone z : r.timezones()) {
            for (int o : new int[]{z.offsetJan(), z.offsetJul()}) {
                if (o % 15 != 0 || o < -720 || o > 840) badZones.add(z.id() + " " + o);
            }
            Reference.Timezone c = byId.get(z.canonical());
            if (c == null || !c.canonical().equals(c.id())) badZones.add(z.id() + " → " + z.canonical() + " — не канонический за один шаг");
            if (exclusions.zone(z.id())) badZones.add(z.id() + " — в списке исключённых");
        }
        Reference.Timezone msk = byId.get("Europe/Moscow");
        if (msk != null && (msk.offsetJan() != 180 || msk.offsetJul() != 180)) badZones.add("Europe/Moscow " + msk.offsetJan() + "/" + msk.offsetJul());
        Set<String> cityZones = new HashSet<>();
        for (World.City c : w.cities()) if (c.timezone() != null && !byId.containsKey(c.timezone())) cityZones.add(c.timezone());
        badZones.addAll(cityZones);
        report.expectNone("пояса: смещения кратны 15 мин и в −12…+14 ч, Europe/Moscow +180, старое имя → канонический за шаг, "
                + "пояс каждого города есть", badZones, "поясов " + r.timezones().size() + " (старых имён " + r.stats().get("timezone_aliases")
                + "), переходов " + r.transitions().size());

        // праздники
        Map<String, Map<Integer, Integer>> per = new TreeMap<>();
        List<String> badHolidays = new ArrayList<>();
        for (Reference.Holiday h : r.holidays()) {
            int y = h.date().getYear();
            if (y < Russia.FIRST_YEAR || y > Russia.LAST_YEAR) badHolidays.add(h.countryCode() + " " + h.date());
            per.computeIfAbsent(h.countryCode(), k -> new TreeMap<>()).merge(y, 1, Integer::sum);
        }
        List<String> emptyYears = new ArrayList<>();
        for (Map.Entry<String, Map<Integer, Integer>> e : per.entrySet()) {
            for (int y = Russia.FIRST_YEAR; y <= Russia.LAST_YEAR; y++) {
                int n = e.getValue().getOrDefault(y, 0);
                if (n == 0) emptyYears.add(e.getKey() + " " + y);
                else if (n < 3 || n > 40) badHolidays.add(e.getKey() + " " + y + ": " + n);
            }
        }
        report.expectNone("праздники: даты 2025–2030, у страны в году с праздниками — от 3 до 40", badHolidays, "стран с праздниками "
                + per.size() + ", строк " + r.holidays().size() + "; стран без строк пакета — " + r.stats().get("countries_without_holidays")
                + "; годов без строк у страны с праздниками — " + emptyYears);
    }

    /** Россия: строки по правилам против строк пакета holidays (дата, названия, перенос) по годам; расхождения — списком. */
    static String russiaVsPackage(Reference r, NsiData d) {
        Map<Integer, List<String>> diff = new TreeMap<>();
        Set<String> ours = new java.util.TreeSet<>(), theirs = new java.util.TreeSet<>();
        for (Reference.Holiday h : r.holidays()) {
            if (h.countryCode().equals("RUS")) ours.add(h.date() + " " + h.name() + " | " + h.nameRu() + " | " + h.observed());
        }
        for (NsiData.Holiday h : d.holidays()) {
            if (h.country().equals("RU")) theirs.add(h.date() + " " + h.nameEn() + " | " + h.nameLocal() + " | " + h.observed());
        }
        for (String s : ours) if (!theirs.contains(s)) diff.computeIfAbsent(Integer.parseInt(s.substring(0, 4)), k -> new ArrayList<>()).add("+" + s);
        for (String s : theirs) if (!ours.contains(s)) diff.computeIfAbsent(Integer.parseInt(s.substring(0, 4)), k -> new ArrayList<>()).add("−" + s);
        if (diff.isEmpty()) return "совпали все " + ours.size() + " строк";
        StringBuilder sb = new StringBuilder("совпали, кроме (+ — только по правилам, − — только у пакета): ");
        for (Map.Entry<Integer, List<String>> e : diff.entrySet()) {
            sb.append(e.getKey()).append(Russia.DECREES.containsKey(e.getKey()) ? " (официальный)" : " (прогноз)").append(": ")
                    .append(String.join("; ", e.getValue())).append(". ");
        }
        return sb.toString().strip();
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(
                Aggregate.countEq("languages", "scope", "macrolanguage"),
                Aggregate.distinct("country_details", "currency_code"),
                Aggregate.countEq("country_codes", "kind", "former"),
                Aggregate.sum("currencies", "minor_units"),
                Aggregate.countEq("country_currencies", "is_primary", "t"),
                Aggregate.distinct("subdivisions", "country_code"),
                Aggregate.nulls("subdivisions", "federal_district"),
                Aggregate.distinct("timezones", "canonical"),
                Aggregate.sum("timezones", "offset_jan"),
                Aggregate.sum("timezone_transitions", "offset_after"),
                Aggregate.distinct("holidays", "country_code"),
                Aggregate.countEq("holidays", "observed", "t"),
                Aggregate.countEq("holidays", "estimated", "t"),
                Aggregate.countEq("work_calendar", "kind", "working"),
                Aggregate.sum("work_calendar", "hours"));
    }
}
