package io.hammerhall.data.wld;

import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.wld.build.Reference;
import io.hammerhall.data.wld.build.ReferenceModule;
import io.hammerhall.data.wld.build.World;
import io.hammerhall.data.wld.source.NsiData;
import io.hammerhall.data.wld.source.SourceData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Справочник из крошечных снимков ({@link TinySnapshot}, {@link TinyNsi}): правила по таблицам. */
class ReferenceTest {
    static Reference build(Path nsi) throws IOException {
        SourceData src = SourceData.read(TinySnapshot.path());
        World w = World.build(src, Profile.SMALL, Exclusions.DEFAULT);
        NsiData d = NsiData.read(nsi);
        return Reference.build(w, src, d, Exclusions.DEFAULT, ReferenceModule.zoneYear(d));
    }

    static Reference tiny() throws IOException {
        return build(TinyNsi.path());
    }

    static <T, K> Map<K, T> by(List<T> rows, Function<T, K> key) {
        return rows.stream().collect(Collectors.toMap(key, Function.identity()));
    }

    @Test
    @DisplayName("Валюты: история CLDR как есть; основная — первая без даты конца и законная; знаки — свои, иначе общие")
    void currencies() throws IOException {
        Reference r = tiny();
        assertEquals(List.of("EUR", "JPY", "QMX", "QNF", "USD", "XPP", "XRR", "XXX"),
                r.currencies().stream().map(Reference.Currency::code).toList(), "MAD — только у страны вне набора");
        Map<String, Reference.Currency> c = by(r.currencies(), Reference.Currency::code);
        assertEquals(new Reference.Currency("EUR", "978", "Euro", "евро", "€", "€", 2, 2), c.get("EUR"));
        assertEquals(0, c.get("JPY").minorUnits());
        assertEquals(3, c.get("XPP").minorUnits());
        assertEquals(0, c.get("XPP").cashMinorUnits(), "в наличных — свои знаки");
        assertNull(c.get("XRR").nameRu());
        Map<String, Reference.CountryDetail> d = by(r.details(), Reference.CountryDetail::countryCode);
        assertEquals("EUR", d.get("QMA").currencyCode(), "переходный период: первая в списке без даты конца");
        assertEquals("USD", d.get("QRA").currencyCode(), "первая в списке ушла из хода");
        assertEquals("JPY", d.get("QNA").currencyCode());
        assertNull(d.get("QTA").currencyCode(), "XXX — не законное средство");
        List<Reference.CountryCurrency> qm = r.countryCurrencies().stream().filter(x -> x.countryCode().equals("QMA")).toList();
        assertEquals(List.of(new Reference.CountryCurrency("QMA", 1, "EUR", TinyNsi.d("2026-01-01"), null, true, true),
                new Reference.CountryCurrency("QMA", 2, "QMX", TinyNsi.d("1999-01-01"), TinyNsi.d("2026-01-31"), true, false)), qm);
        assertTrue(r.countryCurrencies().stream().anyMatch(x -> x.currencyCode().equals("QNF") && !x.tender() && x.validFrom() == null));
        assertEquals(List.of("QTA"), r.stats().get("countries_without_currency"));
    }

    @Test
    @DisplayName("Реквизиты: GeoNames как есть, неделя и меры CLDR (своё значение, иначе общее; -alt- — нет), флаг из alpha-2")
    void details() throws IOException {
        Map<String, Reference.CountryDetail> d = by(tiny().details(), Reference.CountryDetail::countryCode);
        Reference.CountryDetail qm = d.get("QMA");
        assertEquals("900", qm.numericCode());
        assertEquals(".qm", qm.tld());
        assertEquals("1", qm.phoneCode());
        assertNull(qm.postalCodeFormat());
        assertEquals("mon", qm.firstDay(), "QM-alt-variant не берётся");
        assertEquals("sun", d.get("QNA").firstDay());
        assertEquals("fri", d.get("QRA").weekendStart());
        assertEquals("sat", d.get("QRA").weekendEnd());
        assertEquals("US", d.get("QPA").measurementSystem());
        assertEquals("US-Letter", d.get("QPA").paperSize());
        assertEquals("metric", qm.measurementSystem());
        assertEquals("🇶🇲", qm.flag());
        assertEquals("🇷🇺", Reference.flag("RU"));
    }

    @Test
    @DisplayName("Коды стран: страны набора и бывшие ISO 3166-3; код alpha-3 нынешней страны у бывшей не берётся")
    void codes() throws IOException {
        Reference r = tiny();
        assertEquals(List.of("QMA", "QNA", "QOL", "QPA", "QRA", "QTA", "QXA"), r.codes().stream().map(Reference.CountryCode::code).toList());
        Map<String, Reference.CountryCode> c = by(r.codes(), Reference.CountryCode::code);
        assertEquals(new Reference.CountryCode("QOL", "QO", "QOHH", "901", "former", "Old Qumland", "Старая Кумландия", 1990), c.get("QOL"));
        assertNull(c.get("QXA").nameRu(), "перевод = английскому — нет перевода");
        assertEquals(new Reference.CountryCode("QMA", "QM", null, "900", "current", "Qumland", "Кумландия", null), c.get("QMA"));
        assertEquals(List.of("QMA"), r.stats().get("former_codes_taken_by_current"));
    }

    @Test
    @DisplayName("Регионы: admin1 стран набора без исключённых, по стране и названию; у не-России — без русских полей")
    void subdivisions() throws IOException {
        Reference r = tiny();
        assertEquals(List.of("QMA Lower Province QM.02", "QMA Ninth Province QM.09", "QMA Upper Province QM.01", "QNA Coast QN.01",
                "QPA Isles QP.01"), r.subdivisions().stream().map(s -> s.countryCode() + " " + s.name() + " " + s.code()).toList());
        assertTrue(r.subdivisions().stream().allMatch(s -> s.nameRu() == null && s.isoCode() == null && s.federalDistrict() == null));
        assertEquals(9001, r.subdivisions().get(2).geonameid());
        assertEquals(8, r.districts().size());
    }

    @Test
    @DisplayName("Языки: весь ISO 639-3 и коды языков стран (с письменностью — поля базового); названия: CLDR → Wikidata → ISO")
    void languages() throws IOException {
        Map<String, Reference.Language> l = by(tiny().languages(), Reference.Language::code);
        assertEquals(List.of("ar", "de", "en", "fr", "it", "qab", "qab-Latn", "qiz", "qne", "qrr", "ru", "sr", "sr-Latn", "xxa", "zh",
                "zh-Hant"), tiny().languages().stream().map(Reference.Language::code).toList(),
                "qab, qrr — коды Wikidata вне таблицы ISO (выведенные); qzz — без английской метки, не берётся");
        assertEquals(new Reference.Language("de", "de", null, "de", "ger", "deu", "individual", "living", false, "German", "немецкий"), l.get("de"),
                "перевод iso-codes — последним: CLDR раньше");
        assertEquals(new Reference.Language("zh-Hant", "zh", "Hant", "zh", "chi", "zho", "macrolanguage", "living", false, "Traditional Chinese",
                "китайский, традиционное письмо"), l.get("zh-Hant"));
        assertEquals("Xxan", l.get("xxa").name(), "Wikidata раньше названия ISO");
        assertEquals("старый", l.get("xxa").nameRu(), "русская метка — у элемента с меньшим Q (как у языков стран)");
        assertEquals("extinct", l.get("xxa").type());
        assertEquals("Qizish", l.get("qiz").name(), "только ISO");
        assertEquals("кизский", l.get("qiz").nameRu(), "перевод iso-codes");
        assertNull(l.get("qne").nameRu());
        assertEquals("special", l.get("qne").scope());
        assertEquals("Qrran", l.get("qrr").name());
        assertTrue(l.get("qrr").retired(), "код Wikidata вне действующей таблицы ISO 639-3 — выведенный");
        assertEquals("qrr", l.get("qrr").iso6393());
        assertNull(l.get("qrr").scope());
        assertTrue(l.get("qab").retired());
        assertEquals("Qabic (Latin)", l.get("qab-Latn").name());
        assertEquals("Serbian (Latin)", l.get("sr-Latn").name());
    }

    @Test
    @DisplayName("Пояса: zone.tab стран набора без исключённых, старые имена к ним; смещения, без летнего, пояс Windows; переходы")
    void zones() throws IOException {
        Reference r = tiny();
        assertEquals(List.of("Africa/Lagos", "Antarctica/Troll", "Asia/Tokyo", "Europe/Berlin", "Europe/Busingen", "Europe/Old_Berlin",
                "Japan", "Pacific/Auckland", "Pacific/Qumtest"), r.timezones().stream().map(Reference.Timezone::id).toList(),
                "без исключённого пояса и старых имён, ведущих вне набора");
        Map<String, Reference.Timezone> z = by(r.timezones(), Reference.Timezone::id);
        assertEquals(new Reference.Timezone("Europe/Berlin", "QMA", "Europe/Berlin", 60, 120, 60, "W. Europe Standard Time"),
                z.get("Europe/Berlin"), "имя CLDR — старое имя: через канонический пояс; территория страны");
        assertEquals(new Reference.Timezone("Europe/Old_Berlin", "QMA", "Europe/Berlin", 60, 120, 60, "W. Europe Standard Time"),
                z.get("Europe/Old_Berlin"));
        assertEquals("QMA", z.get("Europe/Busingen").countryCode(), "строка zone.tab — её страна");
        assertEquals("QNA", z.get("Japan").countryCode(), "старое имя — страна канонического");
        assertEquals("Tokyo Standard Time", z.get("Asia/Tokyo").windowsZone(), "чужая территория — 001");
        assertEquals(new Reference.Timezone("Pacific/Auckland", "QPA", "Pacific/Auckland", 780, 720, 720, "New Zealand Standard Time"),
                z.get("Pacific/Auckland"));
        assertEquals(0, z.get("Antarctica/Troll").standardOffset());
        assertNull(z.get("Antarctica/Troll").windowsZone());
        List<Reference.Transition> berlin = r.transitions().stream().filter(t -> t.zone().equals("Europe/Berlin")).toList();
        assertEquals(12, berlin.size(), "по два в год, 2025–2030");
        assertEquals(new Reference.Transition("Europe/Berlin", TinyNsi.utc("2025-03-30T01:00:00"), 60, 120, true, "CEST"), berlin.getFirst());
        assertTrue(r.transitions().stream().noneMatch(t -> t.zone().equals("Europe/Old_Berlin")), "у старых имён переходов нет");
        assertEquals(List.of(new Reference.Transition("Pacific/Qumtest", TinyNsi.utc("2025-07-01T00:00:00"), 720, 780, false, null),
                        new Reference.Transition("Pacific/Qumtest", TinyNsi.utc("2026-01-01T00:00:00"), 780, 840, false, null)),
                r.transitions().stream().filter(t -> t.zone().equals("Pacific/Qumtest")).toList(), "цифровое обозначение — пусто");
        assertTrue(r.transitions().stream().noneMatch(t -> t.zone().equals("Asia/Tokyo")));
        assertEquals(Reference.abbreviation("+03"), null);
        assertEquals("MSK", Reference.abbreviation("MSK"));
    }

    @Test
    @DisplayName("Праздники: строки пакета у стран набора как есть (перенесённый, оценочный); нет России — нет календаря")
    void holidays() throws IOException {
        Reference r = tiny();
        assertEquals(5 * 6 * 3 + 2, r.holidays().size(), "EH — вне набора");
        Reference.Holiday est = r.holidays().stream().filter(Reference.Holiday::estimated).findFirst().orElseThrow();
        assertEquals(new Reference.Holiday("QNA", TinyNsi.d("2026-03-20"), "Eid al-Fitr, day 1 (estimated)", "Eid", null, false, true,
                "holidays"), est);
        assertEquals(1, r.holidays().stream().filter(Reference.Holiday::observed).count());
        Reference.Holiday ny = r.holidays().stream().filter(h -> h.countryCode().equals("QMA")).findFirst().orElseThrow();
        assertEquals(new Reference.Holiday("QMA", TinyNsi.d("2025-01-01"), "New Year's Day", "Neujahr", null, false, false, "holidays"), ny);
        assertEquals("Новый год", r.holidays().stream().filter(h -> h.countryCode().equals("QNA")).findFirst().orElseThrow().nameRu());
        assertTrue(r.calendar().isEmpty(), "России в крошечном наборе нет");
        assertEquals(List.of(), r.stats().get("countries_without_holidays"));
    }

    @Test
    @DisplayName("Ошибки снимка справочника: часть base, нет пояса, нет названия валюты")
    void broken(@TempDir Path tmp) throws IOException {
        Path base = TinyNsi.with(tmp, Map.of("fetch.json", TinySnapshot.utf8("{\"snapshot\": \"wld-source-20261207\"}")));
        assertThrows(IOException.class, () -> NsiData.read(base), "снимок без part — часть base");
        Path noZone = TinyNsi.with(tmp, java.util.Collections.singletonMap("tzdata/zoneinfo/Asia/Tokyo", null));
        assertThrows(IllegalStateException.class, () -> build(noZone));
        Path noName = TinyNsi.with(tmp, Map.of("cldr/cldr-numbers-full/main/en/currencies.json",
                TinySnapshot.utf8(TinyNsi.currencies("en", TinyNsi.m("EUR", new String[]{"Euro"})))));
        assertThrows(IllegalStateException.class, () -> build(noName));
    }
}
