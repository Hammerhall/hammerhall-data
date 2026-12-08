package io.hammerhall.data.wld.build;

import io.hammerhall.data.wld.Exclusions;
import io.hammerhall.data.wld.source.GeoNames;
import io.hammerhall.data.wld.source.NsiData;
import io.hammerhall.data.wld.source.SourceData;
import io.hammerhall.data.wld.source.Tzif;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Справочник (НСИ) — функция двух снимков и списков исключений ({@link #build}): одиннадцать таблиц, одни во всех
 * профилях. Набор стран — тот же, что у {@link World} (244); строки новых таблиц — только у них (и у бывших стран в
 * кодах стран). Правила — README набора, «Справочник»; по одному месту в коде на правило.
 */
public final class Reference {
    /** Окно переходов поясов: с 1 января первого года календаря до 1 января года после последнего (UTC). */
    public static final long TRANSITIONS_FROM = LocalDate.of(Russia.FIRST_YEAR, 1, 1).toEpochSecond(java.time.LocalTime.MIDNIGHT, ZoneOffset.UTC);
    public static final long TRANSITIONS_TO = LocalDate.of(Russia.LAST_YEAR + 1, 1, 1).toEpochSecond(java.time.LocalTime.MIDNIGHT, ZoneOffset.UTC);

    public record CountryDetail(String countryCode, String numericCode, String currencyCode, String phoneCode, String tld,
                                String postalCodeFormat, String firstDay, String weekendStart, String weekendEnd,
                                String measurementSystem, String paperSize, String flag) {
    }

    public record Currency(String code, String numericCode, String name, String nameRu, String symbol, String symbolNarrow,
                           int minorUnits, int cashMinorUnits) {
    }

    public record CountryCurrency(String countryCode, int position, String currencyCode, LocalDate validFrom,
                                  LocalDate validTo, boolean tender, boolean primary) {
    }

    public record CountryCode(String code, String code2, String code4, String numericCode, String kind, String name,
                              String nameRu, Integer withdrawn) {
    }

    public record Subdivision(String countryCode, String name, String code, String nameAscii, long geonameid, String nameRu,
                              String isoCode, String federalDistrict) {
    }

    public record Language(String code, String baseCode, String script, String iso6391, String iso6392b, String iso6393,
                           String scope, String type, boolean retired, String name, String nameRu) {
    }

    public record Timezone(String id, String countryCode, String canonical, int offsetJan, int offsetJul, int standardOffset,
                           String windowsZone) {
    }

    public record Transition(String zone, long at, int offsetBefore, int offsetAfter, boolean dst, String abbreviation) {
    }

    public record Holiday(String countryCode, LocalDate date, String name, String nameLocal, String nameRu, boolean observed,
                          boolean estimated, String source) {
    }

    public record CalendarDay(String countryCode, LocalDate date, String kind, boolean shortened, int hours, String basis,
                              boolean official) {
    }

    public static final List<String> DAYS = List.of("mon", "tue", "wed", "thu", "fri", "sat", "sun");
    public static final Map<String, String> SCOPES = Map.of("I", "individual", "M", "macrolanguage", "S", "special");
    public static final Map<String, String> TYPES = Map.of("L", "living", "E", "extinct", "A", "ancient", "H", "historical",
            "C", "constructed", "S", "special");

    private final List<CountryDetail> details;
    private final List<Currency> currencies;
    private final List<CountryCurrency> countryCurrencies;
    private final List<CountryCode> codes;
    private final List<Subdivision> subdivisions;
    private final List<Russia.District> districts;
    private final List<Language> languages;
    private final List<Timezone> timezones;
    private final List<Transition> transitions;
    private final List<Holiday> holidays;
    private final List<CalendarDay> calendar;
    private final Map<String, Object> stats;

    private Reference(List<CountryDetail> details, List<Currency> currencies, List<CountryCurrency> countryCurrencies,
                      List<CountryCode> codes, List<Subdivision> subdivisions, List<Language> languages,
                      List<Timezone> timezones, List<Transition> transitions, List<Holiday> holidays,
                      List<CalendarDay> calendar, Map<String, Object> stats) {
        this.details = List.copyOf(details);
        this.currencies = List.copyOf(currencies);
        this.countryCurrencies = List.copyOf(countryCurrencies);
        this.codes = List.copyOf(codes);
        this.subdivisions = List.copyOf(subdivisions);
        this.districts = Russia.DISTRICTS;
        this.languages = List.copyOf(languages);
        this.timezones = List.copyOf(timezones);
        this.transitions = List.copyOf(transitions);
        this.holidays = List.copyOf(holidays);
        this.calendar = List.copyOf(calendar);
        this.stats = java.util.Collections.unmodifiableMap(stats);
    }

    public List<CountryDetail> details() {
        return details;
    }

    public List<Currency> currencies() {
        return currencies;
    }

    public List<CountryCurrency> countryCurrencies() {
        return countryCurrencies;
    }

    public List<CountryCode> codes() {
        return codes;
    }

    public List<Subdivision> subdivisions() {
        return subdivisions;
    }

    public List<Russia.District> districts() {
        return districts;
    }

    public List<Language> languages() {
        return languages;
    }

    public List<Timezone> timezones() {
        return timezones;
    }

    public List<Transition> transitions() {
        return transitions;
    }

    public List<Holiday> holidays() {
        return holidays;
    }

    public List<CalendarDay> calendar() {
        return calendar;
    }

    /** Счётчики и списки сборки — для журнала и самопроверки. */
    public Map<String, Object> stats() {
        return stats;
    }

    private static String nz(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    /** Флаг страны — два символа-индикатора региона Unicode из кода alpha-2. */
    public static String flag(String code2) {
        StringBuilder sb = new StringBuilder();
        for (char c : code2.toCharArray()) {
            if (c < 'A' || c > 'Z') throw new IllegalArgumentException("код alpha-2 — латинские заглавные: " + code2);
            sb.appendCodePoint(0x1F1E6 + (c - 'A'));
        }
        return sb.toString();
    }

    /** Значение территории CLDR; нет своего — общее ({@code 001}). */
    static String territory(Map<String, String> m, String iso2, String what) {
        String v = m.containsKey(iso2) ? m.get(iso2) : m.get("001");
        if (v == null) throw new IllegalStateException("CLDR: нет " + what + " ни для " + iso2 + ", ни общего (001)");
        return v;
    }

    /** Основная валюта: первая в списке CLDR, без даты конца и законное средство платежа; нет — {@code null}. */
    public static String primaryCurrency(List<NsiData.CurrencyUse> uses) {
        for (NsiData.CurrencyUse u : uses) if (u.to() == null && u.tender()) return u.code();
        return null;
    }

    /** Обозначение пояса: цифровое ({@code +03}, {@code -05}) — «обозначения нет». */
    public static String abbreviation(String a) {
        return a == null || a.isEmpty() || a.charAt(0) == '+' || a.charAt(0) == '-' ? null : a;
    }

    static int minutes(int seconds, String what) {
        if (seconds % 60 != 0) throw new IllegalStateException(what + ": смещение " + seconds + " с — не целое число минут");
        return seconds / 60;
    }

    /** Собрать справочник. */
    public static Reference build(World w, SourceData src, NsiData nsi, Exclusions ex, int zoneYear) {
        Map<String, Object> stats = new LinkedHashMap<>();
        Map<String, String> code3 = new LinkedHashMap<>();
        Map<String, World.Country> byCode = new LinkedHashMap<>();
        for (World.Country c : w.countries()) {
            code3.put(c.code2(), c.code());
            byCode.put(c.code(), c);
        }
        Map<String, GeoNames.CountryDetails> gn = new HashMap<>();
        for (GeoNames.CountryDetails d : src.details()) gn.putIfAbsent(d.iso2(), d);

        // ---- валюты
        List<CountryDetail> details = new ArrayList<>();
        List<CountryCurrency> countryCurrencies = new ArrayList<>();
        Set<String> currencyCodes = new TreeSet<>();
        List<String> mismatch = new ArrayList<>(), noCurrency = new ArrayList<>();
        for (World.Country c : w.countries()) {
            String iso2 = c.code2();
            List<NsiData.CurrencyUse> uses = nsi.currencyUse().getOrDefault(iso2, List.of());
            String primary = primaryCurrency(uses);
            if (primary == null) noCurrency.add(c.code());
            int pos = 0;
            boolean primaryTaken = false;
            for (NsiData.CurrencyUse u : uses) {
                pos++;
                boolean isPrimary = !primaryTaken && u.code().equals(primary) && u.to() == null && u.tender();
                if (isPrimary) primaryTaken = true;
                countryCurrencies.add(new CountryCurrency(c.code(), pos, u.code(), u.from(), u.to(), u.tender(), isPrimary));
                currencyCodes.add(u.code());
            }
            GeoNames.CountryDetails d = gn.get(iso2);
            if (d == null) throw new IllegalStateException("countryInfo.txt: нет строки " + iso2);
            // расхождение с GeoNames — права CLDR (у неё даты), сборка печатает
            if (!java.util.Objects.equals(nz(d.currency()), primary)) mismatch.add(iso2 + ": GeoNames " + d.currency() + ", CLDR " + primary);
            details.add(new CountryDetail(c.code(), nz(d.numeric()), primary, nz(d.phone()), nz(d.tld()), nz(d.postalFormat()),
                    territory(nsi.week().get("firstDay"), iso2, "firstDay"),
                    territory(nsi.week().get("weekendStart"), iso2, "weekendStart"),
                    territory(nsi.week().get("weekendEnd"), iso2, "weekendEnd"),
                    territory(nsi.measurement().get("measurementSystem"), iso2, "measurementSystem"),
                    territory(nsi.measurement().get("paperSize"), iso2, "paperSize"), flag(iso2)));
        }
        stats.put("countries_without_currency", noCurrency);

        NsiData.Fraction def = nsi.fractions().get("DEFAULT");
        if (def == null || def.digits() == null) throw new IllegalStateException("CLDR currencyData: нет fractions.DEFAULT._digits");
        List<Currency> currencies = new ArrayList<>();
        Map<String, NsiData.CurrencyName> en = nsi.currencyNames().get("en"), ru = nsi.currencyNames().get("ru");
        for (String code : currencyCodes) {
            NsiData.CurrencyName n = en.get(code);
            if (n == null || n.name() == null) throw new IllegalStateException("CLDR en: нет названия валюты " + code);
            NsiData.CurrencyName r = ru.get(code);
            NsiData.Fraction f = nsi.fractions().get(code);
            int digits = f != null && f.digits() != null ? f.digits() : def.digits();
            int cash = f != null && f.cashDigits() != null ? f.cashDigits() : digits;
            currencies.add(new Currency(code, nsi.currencyNumeric().get(code), n.name(), r == null ? null : r.name(), n.symbol(),
                    n.narrow(), digits, cash));
        }

        // ---- коды стран: нынешние и бывшие (ISO 3166-3)
        List<CountryCode> codes = new ArrayList<>();
        Map<String, String> numericOf = new HashMap<>();
        for (CountryDetail d : details) numericOf.put(d.countryCode(), d.numericCode());
        for (World.Country c : w.countries()) {
            codes.add(new CountryCode(c.code(), c.code2(), null, numericOf.get(c.code()), "current", c.name(), c.nameRu(), null));
        }
        Map<String, String> ru3166 = nsi.ruNames().get("3166-3");
        List<String> formerSkipped = new ArrayList<>();
        for (NsiData.Former f : nsi.formerCountries()) {
            if (f.alpha3() == null) throw new IllegalStateException("ISO 3166-3: запись без alpha_3: " + f.name());
            if (byCode.containsKey(f.alpha3())) {
                formerSkipped.add(f.alpha3());
                continue;
            }
            String nameRu = ru3166.get(f.name());
            Integer year = f.withdrawal() == null ? null : Integer.parseInt(f.withdrawal().substring(0, 4));
            codes.add(new CountryCode(f.alpha3(), f.alpha2(), f.alpha4(), f.numeric(), "former", f.name(),
                    nameRu == null || nameRu.equals(f.name()) ? null : nameRu, year));
        }
        codes.sort(Comparator.comparing(CountryCode::code));
        stats.put("former_codes_taken_by_current", formerSkipped);

        // ---- регионы
        Map<String, List<String>> cldrSub = nsi.subdivisionCodes();
        List<Subdivision> subdivisions = new ArrayList<>();
        Set<String> ruSeen = new TreeSet<>();
        for (GeoNames.Admin1 a : src.admin1Rows()) {
            int dot = a.code().indexOf('.');
            if (dot != 2) throw new IllegalStateException("admin1CodesASCII.txt: код «" + a.code() + "» — не CC.ADM1");
            String c3 = code3.get(a.code().substring(0, 2));
            if (c3 == null || ex.region(a.code())) continue;
            if (nz(a.name()) == null) throw new IllegalStateException("admin1CodesASCII.txt: у " + a.code() + " нет названия");
            String nameRu = null, iso = null, district = null;
            if (c3.equals("RUS")) {
                Russia.Subject s = Russia.SUBJECTS.get(a.code());
                if (s == null) throw new IllegalStateException("регион России " + a.code() + " (" + a.name() + ") — нет в Russia.SUBJECTS");
                ruSeen.add(a.code());
                String cldr = s.iso().toLowerCase(Locale.ROOT).replace("-", "");
                if (!cldrSub.getOrDefault("RU", List.of()).contains(cldr)) {
                    throw new IllegalStateException("код " + s.iso() + " (" + a.code() + ") — нет среди регионов России в CLDR");
                }
                nameRu = s.nameRu();
                iso = s.iso();
                district = s.district();
            }
            subdivisions.add(new Subdivision(c3, a.name(), a.code(), nz(a.asciiName()), a.geonameid(), nameRu, iso, district));
        }
        if (byCode.containsKey("RUS")) {
            Set<String> typed = new TreeSet<>(Russia.SUBJECTS.keySet());
            typed.removeAll(ruSeen);
            if (!typed.isEmpty()) throw new IllegalStateException("Russia.SUBJECTS: этих регионов нет в admin1CodesASCII.txt: " + typed);
        }
        subdivisions.sort(Comparator.comparing(Subdivision::countryCode).thenComparing(Subdivision::name));

        // ---- языки
        List<Language> languages = languages(w, src, nsi);

        // ---- пояса
        List<Timezone> timezones = new ArrayList<>();
        List<Transition> transitions = new ArrayList<>();
        zones(nsi, ex, code3, zoneYear, timezones, transitions, stats);

        // ---- праздники и календарь
        List<Holiday> holidays = new ArrayList<>();
        List<CalendarDay> calendar = new ArrayList<>();
        boolean russia = byCode.containsKey("RUS");
        for (int y = Russia.FIRST_YEAR; russia && y <= Russia.LAST_YEAR; y++) {
            Russia.Year ry = Russia.year(y);
            for (Russia.HolidayRow h : ry.holidays()) {
                holidays.add(new Holiday("RUS", h.date(), h.name(), h.nameRu(), h.nameRu(), h.observed(), false, "rules"));
            }
            for (Russia.Day d : ry.days()) {
                calendar.add(new CalendarDay("RUS", d.date(), d.kind(), d.shortened(), d.hours(), d.basis(), d.official()));
            }
        }
        Set<String> withRows = new TreeSet<>();
        if (russia) withRows.add("RU");
        for (NsiData.Holiday h : nsi.holidays()) {
            String c3 = code3.get(h.country());
            if (c3 == null || h.country().equals("RU")) continue;
            if (h.date().getYear() < Russia.FIRST_YEAR || h.date().getYear() > Russia.LAST_YEAR) continue;
            withRows.add(h.country());
            holidays.add(new Holiday(c3, h.date(), h.nameEn(), h.nameLocal(), nz(h.nameRu()), h.observed(), h.estimated(), "holidays"));
        }
        holidays.sort(Comparator.comparing(Holiday::countryCode).thenComparing(Holiday::date).thenComparing(Holiday::name));
        List<String> noHolidays = new ArrayList<>();
        for (World.Country c : w.countries()) if (!withRows.contains(c.code2())) noHolidays.add(c.code());
        stats.put("countries_without_holidays", noHolidays);
        stats.put("currency_mismatch_geonames", mismatch);
        return new Reference(details, currencies, countryCurrencies, codes, subdivisions, languages, timezones, transitions,
                holidays, calendar, stats);
    }

    /**
     * Языки: каждая запись ISO 639-3 (код — ISO 639-1, иначе 639-3), каждый код ISO 639-3 из Wikidata (снимок v1), которого
     * нет в действующей таблице ({@code retired}: выведен из стандарта; без английской метки — не берётся), и каждый код
     * языков стран ({@code country_languages}, с письменностью — {@code zh-Hant}; его базовый код — тоже строка); у кода с
     * письменностью поля ISO — его базового языка. Название — как у языков стран ({@link Rules#languageName}: CLDR, CLDR
     * базового с письменностью, Wikidata по коду), иначе Wikidata по коду ISO 639-3, иначе название ISO 639-3 (по-русски —
     * перевод iso-codes; нет — пусто).
     */
    static List<Language> languages(World w, SourceData src, NsiData nsi) {
        Map<String, String> langEn = src.languages().get("en"), langRu = src.languages().get("ru"),
                scrEn = src.scripts().get("en"), scrRu = src.scripts().get("ru");
        Map<String, String> wdEn = src.languageLabels().en(), wdRu = src.languageLabels().ru();
        Map<String, String> isoRu = nsi.ruNames().get("639-3");
        Map<String, NsiData.IsoLanguage> iso = new LinkedHashMap<>();
        for (NsiData.IsoLanguage l : nsi.isoLanguages()) {
            String code = l.alpha2() != null ? l.alpha2() : l.alpha3();
            if (iso.put(code, l) != null) throw new IllegalStateException("ISO 639-3: код " + code + " дважды");
        }
        Set<String> alpha3 = new java.util.HashSet<>();
        for (NsiData.IsoLanguage l : nsi.isoLanguages()) alpha3.add(l.alpha3());
        Set<String> codes = new TreeSet<>(iso.keySet());
        Set<String> retired = new TreeSet<>();
        for (String c : wdEn.keySet()) {
            if (c.matches("[a-z]{3}") && !alpha3.contains(c) && !iso.containsKey(c)) retired.add(c);
        }
        codes.addAll(retired);
        for (World.Language l : w.languages()) {
            codes.add(l.languageCode());
            codes.add(Rules.baseLanguage(l.languageCode()));
        }
        List<Language> out = new ArrayList<>();
        for (String code : codes) {
            int dash = code.indexOf('-');
            String base = dash < 0 ? code : code.substring(0, dash);
            String script = dash < 0 ? null : code.substring(dash + 1);
            if (script != null && !script.matches("[A-Z][a-z]{3}")) {
                throw new IllegalStateException("код языка " + code + ": после «-» — не письменность ISO 15924");
            }
            NsiData.IsoLanguage e = iso.get(base);
            String name = nz(Rules.languageName(code, langEn, scrEn, wdEn));
            String nameRu = nz(Rules.languageName(code, langRu, scrRu, wdRu));
            if (script == null && e != null) {
                if (name == null) name = nz(wdEn.get(e.alpha3()));
                if (name == null) name = e.name();
                if (nameRu == null) nameRu = nz(wdRu.get(e.alpha3()));
                if (nameRu == null) {
                    String t = isoRu.get(e.name());
                    nameRu = t == null || t.equals(e.name()) ? null : t;
                }
            }
            if (name == null) throw new IllegalStateException("язык " + code + ": нет названия по-английски");
            boolean old = retired.contains(code);
            out.add(new Language(code, base, script, e == null ? null : e.alpha2(), e == null ? null : e.bibliographic(),
                    e != null ? e.alpha3() : old ? code : null, e == null ? null : scope(e.scope(), code),
                    e == null ? null : type(e.type(), code), old, name, nameRu));
        }
        return out;
    }

    private static String scope(String s, String code) {
        String v = SCOPES.get(s);
        if (v == null) throw new IllegalStateException("ISO 639-3 " + code + ": scope «" + s + "»");
        return v;
    }

    private static String type(String s, String code) {
        String v = TYPES.get(s);
        if (v == null) throw new IllegalStateException("ISO 639-3 " + code + ": type «" + s + "»");
        return v;
    }

    /**
     * Пояса: строки {@code zone.tab} стран набора, кроме исключённых поясов, и цели тех из них, что сами — старые имена;
     * плюс все старые имена ({@code L} в {@code tzdata.zi}), ведущие к взятым поясам (кроме строк {@code zone.tab}
     * стран вне набора и исключённых). Страна — из {@code zone.tab} по имени, иначе — страна канонического пояса.
     * Смещения — тип времени канонического пояса в {@code zoneYear}-01-01 и {@code zoneYear}-07-01, 12:00 UTC; без летнего
     * — меньшее из двух (летнее время — прибавка; «отрицательное» летнее время tz у Ирландии и Марокко — так же). Пояс Windows — запись {@code windowsZones},
     * где есть сам пояс или его каноническое имя (имена CLDR — через старые имена): территория страны пояса, затем
     * {@code 001}, затем первая по порядку файла. Переходы — у канонических поясов, моменты в окне
     * {@link #TRANSITIONS_FROM}…{@link #TRANSITIONS_TO}.
     */
    static void zones(NsiData nsi, Exclusions ex, Map<String, String> code3, int zoneYear, List<Timezone> out,
                      List<Transition> transitions, Map<String, Object> stats) {
        Map<String, String> links = nsi.links();
        Map<String, String> countryOf = new HashMap<>();
        Set<String> outside = new java.util.HashSet<>();
        Set<String> rows = new TreeSet<>();
        for (NsiData.ZoneTab z : nsi.zoneTab()) {
            String c3 = code3.get(z.country());
            if (c3 == null) {
                outside.add(z.zone());
                continue;
            }
            if (ex.zone(z.zone())) continue;
            if (countryOf.put(z.zone(), c3) != null) throw new IllegalStateException("zone.tab: пояс " + z.zone() + " дважды");
            rows.add(z.zone());
            rows.add(links.getOrDefault(z.zone(), z.zone()));
        }
        for (Map.Entry<String, String> l : links.entrySet()) {
            if (links.containsKey(l.getValue())) {
                throw new IllegalStateException("tzdata.zi: " + l.getKey() + " → " + l.getValue() + " — цель сама старое имя");
            }
            if (rows.contains(l.getValue()) && !outside.contains(l.getKey()) && !ex.zone(l.getKey())) rows.add(l.getKey());
        }
        // пояса Windows: каноническое имя → записи по порядку файла
        Map<String, List<NsiData.WindowsZone>> windows = new HashMap<>();
        for (NsiData.WindowsZone m : nsi.windowsZones()) {
            for (String z : m.zones()) windows.computeIfAbsent(links.getOrDefault(z, z), k -> new ArrayList<>()).add(m);
        }
        Map<String, Tzif> parsed = new HashMap<>();
        long jan = LocalDate.of(zoneYear, 1, 1).toEpochSecond(java.time.LocalTime.NOON, ZoneOffset.UTC);
        long jul = LocalDate.of(zoneYear, 7, 1).toEpochSecond(java.time.LocalTime.NOON, ZoneOffset.UTC);
        int aliases = 0;
        for (String id : rows) {
            String canonical = links.getOrDefault(id, id);
            if (!id.equals(canonical)) aliases++;
            String c3 = countryOf.containsKey(id) ? countryOf.get(id) : countryOf.get(canonical);
            Tzif t = parsed.computeIfAbsent(canonical, k -> tzif(nsi, k));
            Tzif.Type a = t.at(jan), b = t.at(jul);
            int std = Math.min(minutes(a.offset(), id), minutes(b.offset(), id));
            String iso2 = null;
            if (c3 != null) for (Map.Entry<String, String> e : code3.entrySet()) if (e.getValue().equals(c3)) iso2 = e.getKey();
            String win = null;
            List<NsiData.WindowsZone> cands = windows.getOrDefault(canonical, List.of());
            for (NsiData.WindowsZone m : cands) if (m.territory().equals(iso2)) {
                win = m.windows();
                break;
            }
            if (win == null) for (NsiData.WindowsZone m : cands) if (m.territory().equals("001")) {
                win = m.windows();
                break;
            }
            if (win == null && !cands.isEmpty()) win = cands.getFirst().windows();
            out.add(new Timezone(id, c3, canonical, minutes(a.offset(), id), minutes(b.offset(), id), std, win));
            if (id.equals(canonical)) {
                for (Tzif.Transition tr : t.transitions(TRANSITIONS_FROM, TRANSITIONS_TO)) {
                    transitions.add(new Transition(id, tr.at(), minutes(tr.before().offset(), id), minutes(tr.after().offset(), id),
                            tr.after().dst(), abbreviation(tr.after().abbreviation())));
                }
            }
        }
        stats.put("timezone_aliases", (long) aliases);
    }

    private static Tzif tzif(NsiData nsi, String zone) {
        byte[] b = nsi.tzif().get(zone);
        if (b == null) throw new IllegalStateException("tzdata: нет файла TZif пояса " + zone);
        try {
            return Tzif.parse(b, "tzdata/zoneinfo/" + zone);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
