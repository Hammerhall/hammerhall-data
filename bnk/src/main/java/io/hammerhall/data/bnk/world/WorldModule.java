package io.hammerhall.data.bnk.world;

import io.hammerhall.data.bnk.io.TsvIn;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Merchant;
import io.hammerhall.data.bnk.model.Organization;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Модуль {@code world}: 14 банков, 70 MCC, ≈ 60 тыс. выдуманных точек (по городам «Мира»), ≈ 20 тыс. организаций,
 * синтетические курсы 10 валют к рублю по дням окна, ключевая ставка. Связанные точки — «Кременъ», «Свартальвхейм» и
 * авиакомпания (id 1–3), а в конце справочника — «Вигрид» и клубы лиги «Девять миров» (сайт и приложение клуба, касса
 * стадиона): в них платят только связанные платежи, повседневные покупки их не выбирают. Справочник одинаков во всех
 * профилях: от профиля не зависит ничего, кроме окна (курсы — по дням окна).
 */
public final class WorldModule implements Module {
    public static final String NAME = "world";

    /** 14 банков набора: «Драупнир» и тринадцать иностранных. */
    public static final List<Bank> BANKS = List.of(
            new Bank(1, "draupnir", "Драупнир", "RUS", "RUB", List.of("mir"), "sbp", "Europe/Moscow"),
            new Bank(2, "gungnir", "Gungnir Bank", "USA", "USD", List.of("visa", "mastercard"), "ach", "America/New_York"),
            new Bank(3, "andvari", "Andvari Bank", "GBR", "GBP", List.of("visa", "mastercard"), "faster_payments", "Europe/London"),
            new Bank(4, "brisingamen", "Brisingamen Bank", "DEU", "EUR", List.of("visa", "mastercard"), "sepa_instant", "Europe/Berlin"),
            new Bank(5, "skidbladnir", "Banque Skidbladnir", "FRA", "EUR", List.of("visa", "mastercard"), "sepa_instant", "Europe/Paris"),
            new Bank(6, "gjallar", "Banca Gjallar", "ITA", "EUR", List.of("visa", "mastercard"), "sepa_instant", "Europe/Rome"),
            new Bank(7, "hringhorni", "Banco Hringhorni", "ESP", "EUR", List.of("visa", "mastercard"), "sepa_instant", "Europe/Madrid"),
            new Bank(8, "megingjord", "Banco Megingjord", "BRA", "BRL", List.of("mastercard", "visa"), "pix", "America/Sao_Paulo"),
            new Bank(9, "gullinbursti", "Gullinbursti Bank", "CHN", "CNY", List.of("unionpay", "visa", "mastercard"), "ibps", "Asia/Shanghai"),
            new Bank(10, "svalinn", "Svalinn Bank", "IND", "INR", List.of("visa", "mastercard"), "upi", "Asia/Kolkata"),
            new Bank(11, "gleipnir", "Gleipnir Bank", "JPN", "JPY", List.of("visa", "mastercard"), "zengin", "Asia/Tokyo"),
            new Bank(12, "hofund", "Hofund Bank", "KOR", "KRW", List.of("visa", "mastercard"), "kftc", "Asia/Seoul"),
            new Bank(13, "sessrumnir", "Sessrumnir Bank", "TUR", "TRY", List.of("visa", "mastercard"), "fast", "Europe/Istanbul"),
            new Bank(14, "valaskjalf", "Valaskjalf Bank", "ARE", "AED", List.of("visa", "mastercard"), "aani", "Asia/Dubai"));

    // ---------------------------------------------------------------- объёмы справочника

    /** Точек (без банкоматов): «Драупнир» — 30 % (у него ≈ 46 % клиентов), остальное — по √ населения стран. */
    static final int MERCHANTS = 62_000;
    static final double HOME_MERCHANT_SHARE = 0.30;
    /** Доля онлайн-точек в квоте страны. */
    static final double ONLINE_SHARE = 0.12;
    static final int ORGANIZATIONS = 20_000;
    static final double HOME_ORG_SHARE = 0.40;
    /** Как часто покупка — в городе клиента (если там есть точка с таким MCC). */
    static final double OWN_CITY = 0.85;
    /** Как часто работодатель — в городе клиента. */
    static final double OWN_CITY_EMPLOYER = 0.70;
    /** MCC связанных точек игры и лиги: игра — цифровые товары: игры; клубы лиги — спортивные клубы. */
    static final String GAME_MCC = "5816";
    static final String CLUB_MCC = "7941";

    /** Уровень цен страны к России (для медианного чека). */
    static final Map<String, Double> PRICE_LEVEL = Map.ofEntries(Map.entry("RUS", 1.0), Map.entry("USA", 2.6),
            Map.entry("GBR", 2.4), Map.entry("DEU", 2.2), Map.entry("FRA", 2.2), Map.entry("ITA", 2.0),
            Map.entry("ESP", 1.8), Map.entry("BRA", 1.0), Map.entry("CHN", 1.1), Map.entry("IND", 0.45),
            Map.entry("JPN", 1.6), Map.entry("KOR", 1.7), Map.entry("TUR", 1.0), Map.entry("ARE", 2.0));

    /** Поправки к весам MCC по стране: «страна:mcc» → множитель. */
    static final Map<String, Double> MCC_TWEAK = new HashMap<>();

    static {
        tweak("USA", 1.8, "5541");
        tweak("USA", 1.4, "5814", "5812");
        tweak("USA", 0.5, "4111");
        tweak("GBR", 1.3, "4111", "5813");
        for (String eu : new String[]{"DEU", "FRA", "ITA", "ESP"}) {
            tweak(eu, 1.6, "5462");
            tweak(eu, 1.3, "4111", "5812");
        }
        tweak("CHN", 1.8, "4816", "4899", "5815", "5816", "5817");
        tweak("CHN", 1.3, "4111", "5814");
        tweak("JPN", 1.7, "4111");
        tweak("JPN", 2.0, "5499");
        tweak("KOR", 1.5, "4816", "4899", "5815", "5816", "5817");
        tweak("KOR", 1.3, "5814");
        tweak("IND", 1.6, "5499");
        tweak("IND", 1.2, "4816", "5817");
        tweak("IND", 0.6, "5812", "5813");
        tweak("ARE", 1.3, "5812", "5541");
        tweak("ARE", 0.3, "5813");
        tweak("TUR", 1.4, "5499");
        tweak("BRA", 1.2, "5812", "5814");
        tweak("RUS", 1.4, "4121");
        tweak("RUS", 1.1, "5814");
    }

    private static void tweak(String country, double k, String... mcc) {
        for (String m : mcc) MCC_TWEAK.put(country + ":" + m, k);
    }

    // ---------------------------------------------------------------- курсы

    /** Валюты набора (кроме рубля) — порядок строк {@code fx_rates}. */
    static final String[] FX = {"AED", "BRL", "CNY", "EUR", "GBP", "INR", "JPY", "KRW", "TRY", "USD"};
    /** Рублей за доллар на начало окна; единиц валюты за доллар; годовая волатильность и снос кросс-курса к доллару. */
    static final double USD_RUB_START = 82.0;
    static final double USD_RUB_VOL = 0.13;
    static final double USD_RUB_DRIFT = 0.05;
    static final Map<String, double[]> CROSS = Map.ofEntries(
            Map.entry("USD", new double[]{1.0, 0, 0}),
            Map.entry("AED", new double[]{3.6725, 0, 0}),
            Map.entry("EUR", new double[]{0.852, 0.07, 0}),
            Map.entry("GBP", new double[]{0.743, 0.07, 0}),
            Map.entry("CNY", new double[]{7.12, 0.03, 0}),
            Map.entry("INR", new double[]{88.8, 0.04, 0.03}),
            Map.entry("JPY", new double[]{148.0, 0.09, 0}),
            Map.entry("KRW", new double[]{1395.0, 0.08, 0}),
            Map.entry("BRL", new double[]{5.32, 0.14, 0.02}),
            Map.entry("TRY", new double[]{41.6, 0.08, 0.25}));

    // ---------------------------------------------------------------- ключевая ставка

    /** Решения о ключевой ставке: день решения, ставка, прогноз ли (после 23.10.2026 — прогноз). */
    static final Object[][] KEY_DECISIONS = {
            {"2025-09-12", 17.0, false}, {"2025-10-24", 16.5, false}, {"2025-12-19", 16.0, false},
            {"2026-02-13", 15.5, false}, {"2026-03-20", 15.0, false}, {"2026-04-24", 14.5, false},
            {"2026-06-19", 14.25, false}, {"2026-07-24", 14.0, false},
            {"2026-12-18", 13.5, true}, {"2027-02-12", 13.0, true}, {"2027-04-23", 12.5, true},
            {"2027-07-23", 12.0, true}};

    private final Impl world = new Impl();

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> tables() {
        return List.of("banks", "mcc", "merchants", "organizations", "fx_rates", "key_rates");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        long t0 = System.nanoTime();
        world.build(ctx);
        TableSink banks = ctx.sink("banks");
        for (Bank b : BANKS) {
            banks.add(b.id(), b.code(), b.name(), b.country(), b.currency(), String.join(",", b.schemes()), b.domesticRail());
        }
        ctx.close("banks");
        TableSink mcc = ctx.sink("mcc");
        for (Mcc m : world.mccs) mcc.add(m.code, m.nameRu, m.nameEn, m.category);
        ctx.close("mcc");
        TableSink merchants = ctx.streamSink("merchants");
        for (int i = 0; i < world.merchants.size(); i++) {
            Merchant m = world.merchants.get(i);
            int bank = world.atmBank[i];
            merchants.add(m.id(), m.name(), m.mcc(), m.country(), m.cityId() == 0 ? null : m.cityId(), m.online(),
                    bank == 0 ? null : bank);
        }
        ctx.close("merchants");
        TableSink orgs = ctx.streamSink("organizations");
        for (Organization o : world.orgs) {
            orgs.add(o.id(), o.name(), o.country(), o.cityId() == 0 ? null : o.cityId(), o.industry());
        }
        ctx.close("organizations");
        TableSink fx = ctx.streamSink("fx_rates");
        for (int d = 0; d < world.days; d++) {
            LocalDate day = world.fxFrom.plusDays(d);
            if (day.isBefore(ctx.period().from()) || day.isAfter(ctx.period().to())) continue;
            for (int c = 0; c < FX.length; c++) {
                fx.add(day, FX[c], BigDecimal.valueOf(world.rate[c][d]).setScale(6, RoundingMode.HALF_UP));
            }
        }
        ctx.close("fx_rates");
        TableSink kr = ctx.sink("key_rates");
        for (KeyRate k : world.keyRates) {
            kr.add(k.validFrom, k.decided, BigDecimal.valueOf(k.rate).setScale(2, RoundingMode.HALF_UP), k.forecast);
        }
        ctx.close("key_rates");
        ctx.put(World.KEY, world);
        ctx.log(String.format("world: банков %d, MCC %d, точек %d (онлайн %d, банкоматов %d), организаций %d, курсов %d дн., %.1f с",
                BANKS.size(), world.mccs.size(), world.merchants.size(), world.onlineCount, world.atmCount,
                world.orgs.size(), world.days, (System.nanoTime() - t0) / 1e9));
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Map<String, Integer> byCountry = new TreeMap<>();
        for (Merchant m : world.merchants) byCountry.merge(m.country(), 1, Integer::sum);
        List<String> poor = new ArrayList<>();
        for (Bank b : BANKS) if (byCountry.getOrDefault(b.country(), 0) < 500) poor.add(b.country());
        report.expectNone("world: у каждой страны банков ≥ 500 точек", poor, byCountry.toString());
        List<String> noAtm = new ArrayList<>();
        for (Bank b : BANKS) if (world.atmsByBank.get(b.id()) == null) noAtm.add(b.code());
        report.expectNone("world: у каждого банка есть банкоматы", noAtm, "банкоматов " + world.atmCount);
        List<String> badFx = new ArrayList<>();
        for (int c = 0; c < FX.length; c++) {
            for (int d = 0; d < world.days; d++) {
                if (!(world.rate[c][d] > 0)) {
                    badFx.add(FX[c] + "@" + d);
                    break;
                }
            }
        }
        report.expectNone("world: курсы положительны", badFx, FX.length + " валют × " + world.days + " дн.");
        report.expect("world: связанные точки — 1, 2, 3", world.kremen.id() == 1 && world.cinema.id() == 2
                && world.airline.id() == 3, world.kremen.name() + ", " + world.cinema.name() + ", " + world.airline.name());
        // в пулах повседневных покупок — только точки [3, ordinaryEnd)
        List<int[]> pools = new ArrayList<>();
        for (int[][][] pool : new int[][][][]{world.offline, world.online, world.cityMcc}) {
            for (int[][] byMcc : pool) for (int[] l : byMcc) if (l != null) pools.add(l);
        }
        List<String> pooled = new ArrayList<>();
        for (int[] l : pools) for (int i : l) if (i < 3 || i >= world.ordinaryEnd) pooled.add("#" + (i + 1));
        int clubs = world.clubOnline.size();
        report.expectNone("world: «Вигрид» и клубы лиги — в конце справочника (MCC " + GAME_MCC + " и " + CLUB_MCC
                        + "), вне повседневных покупок", pooled,
                world.game.name() + " #" + world.game.id() + ", клубов " + clubs + " (точек " + 2 * clubs + ", #"
                        + (world.game.id() + 1) + "–" + world.merchants.size() + ")");
    }

    // ---------------------------------------------------------------- справочники из ресурсов

    record Mcc(int idx, String code, String nameRu, String nameEn, String category, double weight, double online,
               double medianRub, Map<String, String[]> kinds) {
    }

    record KeyRate(LocalDate decided, LocalDate validFrom, double rate, boolean forecast) {
    }

    /** Основы названий страны (names.tsv). */
    record Lexicon(String lang, String[] core, String[] a, String[] b, String[] legal, String[] org, String[] ind,
                   String[] tail) {
    }

    record City(long id, String name, String nameRu, String country, long population, String zone) {
    }

    static List<String[]> resource(String name) throws IOException {
        List<String[]> out = new ArrayList<>();
        try (InputStream in = WorldModule.class.getResourceAsStream("/io/hammerhall/data/bnk/world/" + name)) {
            if (in == null) throw new IOException("нет ресурса " + name);
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line = br.readLine();
            while ((line = br.readLine()) != null) {
                if (line.isBlank()) continue;
                out.add(line.split("\t", -1));
            }
        }
        return out;
    }

    static List<Mcc> loadMcc() throws IOException {
        String[] langs = {"ru", "en", "de", "fr", "it", "es", "pt", "tr", "ja"};
        List<Mcc> out = new ArrayList<>();
        for (String[] f : resource("mcc.tsv")) {
            Map<String, String[]> kinds = new HashMap<>();
            for (int i = 0; i < langs.length; i++) kinds.put(langs[i], f[7 + i].split("\\|"));
            out.add(new Mcc(out.size(), f[0], f[1], f[2], f[3], Double.parseDouble(f[4]), Double.parseDouble(f[5]),
                    Double.parseDouble(f[6]), kinds));
        }
        return out;
    }

    static Map<String, Lexicon> loadNames() throws IOException {
        Map<String, Map<String, String>> raw = new HashMap<>();
        for (String[] f : resource("names.tsv")) raw.computeIfAbsent(f[0], k -> new HashMap<>()).put(f[1], f[2]);
        Map<String, Lexicon> out = new HashMap<>();
        for (var e : raw.entrySet()) {
            Map<String, String> m = e.getValue();
            out.put(e.getKey(), new Lexicon(m.get("lang"), split(m.get("core")), split(m.get("a")), split(m.get("b")),
                    split(m.get("legal")), split(m.get("org")), split(m.get("ind")), split(m.get("tail"))));
        }
        return out;
    }

    private static String[] split(String s) {
        return s == null || s.isEmpty() ? new String[0] : s.split("\\|", -1);
    }

    // ---------------------------------------------------------------- реализация мира

    static final class Impl implements World {
        final List<Mcc> mccs = new ArrayList<>();
        final Map<String, Mcc> mccByCode = new HashMap<>();
        final List<Merchant> merchants = new ArrayList<>();
        int[] atmBank;
        final List<Organization> orgs = new ArrayList<>();
        final Map<String, Integer> countryIdx = new HashMap<>();
        /** [страна][mcc] → номера точек (офлайн), [страна][mcc] → онлайн. */
        int[][][] offline;
        int[][][] online;
        /** город → номер в {@link #cityMcc}; [город][mcc] → номера точек. */
        final LongIntMap cityIdx = new LongIntMap(1 << 15);
        int[][][] cityMcc;
        final Map<Integer, int[]> atmsByBank = new HashMap<>();
        final Map<Long, int[]> atmsByBankCity = new HashMap<>();
        /** [страна] → номера организаций; город → номера организаций. */
        int[][] orgsByCountry;
        final Map<Long, int[]> orgsByCity = new HashMap<>();
        /** Города стран банков: id → пояс, страна; по стране — накопленные веса для выбора по населению. */
        final LongIntMap cityRow = new LongIntMap(1 << 17);
        final List<City> cities = new ArrayList<>();
        long[][] countryCities;
        double[][] countryCityCum;
        Merchant kremen;
        Merchant cinema;
        Merchant airline;
        /** Повседневные точки и банкоматы — номера [3, ordinaryEnd); дальше — «Вигрид» и клубы лиги. */
        int ordinaryEnd;
        Merchant game;
        /** Клуб лиги ({@code clubs.id}) → точки: сайт и приложение, касса стадиона. */
        final Map<Integer, Merchant> clubOnline = new TreeMap<>();
        final Map<Integer, Merchant> clubBox = new TreeMap<>();
        int onlineCount;
        int atmCount;
        final Map<String, Map<String, Double>> weightsByCountry = new HashMap<>();
        final Map<String, Long> medianCache = new java.util.concurrent.ConcurrentHashMap<>();
        final List<KeyRate> keyRates = new ArrayList<>();
        LocalDate fxFrom;
        int days;
        double[][] rate;
        final Map<String, Integer> fxIdx = new HashMap<>();

        void build(GenContext ctx) throws IOException {
            for (Mcc m : loadMcc()) {
                mccs.add(m);
                mccByCode.put(m.code, m);
            }
            Map<String, Lexicon> names = loadNames();
            for (int i = 0; i < BANKS.size(); i++) countryIdx.put(BANKS.get(i).country(), i);
            loadCities(ctx);
            buildMerchants(ctx, names);
            buildOrganizations(ctx, names);
            buildFx(ctx);
            buildKeyRates(ctx);
            for (Bank b : BANKS) {
                Map<String, Double> w = new LinkedHashMap<>();
                for (Mcc m : mccs) {
                    if (m.weight <= 0) continue;
                    w.put(m.code, m.weight * MCC_TWEAK.getOrDefault(b.country() + ":" + m.code, 1.0));
                }
                weightsByCountry.put(b.country(), java.util.Collections.unmodifiableMap(w));
            }
        }

        // ------------------------------------------------------------ города

        private void loadCities(GenContext ctx) throws IOException {
            Set<String> countries = new HashSet<>();
            for (Bank b : BANKS) countries.add(b.country());
            Set<String> known = new HashSet<>();
            TsvIn.read(ctx.config().input("countries"), r -> known.add(r.get("code")));
            for (String c : countries) {
                if (!known.contains(c)) throw new IOException("страны " + c + " нет в «Мире» (countries.tsv.gz)");
            }
            TsvIn.read(ctx.config().input("cities"), r -> {
                String c = r.get("country_code");
                if (!countries.contains(c)) return;
                long pop = r.isNull("population") ? 0 : r.getLong("population");
                City city = new City(r.getLong("id"), r.get("name"), r.get("name_ru"), c, pop, r.get("timezone"));
                cityRow.put(city.id(), cities.size());
                cities.add(city);
            });
            // города страны — по убыванию населения (затем по id): крупные — первыми
            List<List<City>> byCountry = new ArrayList<>();
            for (int i = 0; i < BANKS.size(); i++) byCountry.add(new ArrayList<>());
            for (City c : cities) byCountry.get(countryIdx.get(c.country())).add(c);
            countryCities = new long[BANKS.size()][];
            countryCityCum = new double[BANKS.size()][];
            for (int i = 0; i < BANKS.size(); i++) {
                List<City> l = byCountry.get(i);
                l.sort((x, y) -> x.population() != y.population() ? Long.compare(y.population(), x.population())
                        : Long.compare(x.id(), y.id()));
                countryCities[i] = new long[l.size()];
                countryCityCum[i] = new double[l.size()];
                double s = 0;
                for (int k = 0; k < l.size(); k++) {
                    countryCities[i][k] = l.get(k).id();
                    s += Math.pow(Math.max(1, l.get(k).population()), 0.9);
                    countryCityCum[i][k] = s;
                }
                if (l.isEmpty()) throw new IOException("в «Мире» нет городов страны " + BANKS.get(i).country());
            }
        }

        private long sampleCity(int ci, Rng r) {
            double[] cum = countryCityCum[ci];
            double x = r.nextDouble() * cum[cum.length - 1];
            int k = Arrays.binarySearch(cum, x);
            if (k < 0) k = -k - 1;
            return countryCities[ci][Math.min(k, cum.length - 1)];
        }

        private City cityOf(long id) {
            int row = cityRow.get(id);
            return row < 0 ? null : cities.get(row);
        }

        // ------------------------------------------------------------ точки

        private int[] quotas(int total, double homeShare) {
            int[] q = new int[BANKS.size()];
            double[] w = new double[BANKS.size()];
            double sum = 0;
            for (int i = 1; i < BANKS.size(); i++) {
                long pop = 0;
                for (long id : countryCities[i]) pop += cityOf(id).population();
                w[i] = Math.sqrt(pop);
                sum += w[i];
            }
            q[0] = (int) Math.round(total * homeShare);
            int rest = total - q[0];
            for (int i = 1; i < BANKS.size(); i++) q[i] = (int) Math.round(rest * w[i] / sum);
            return q;
        }

        private void buildMerchants(GenContext ctx, Map<String, Lexicon> names) {
            kremen = addMerchant(new Merchant(1, "Кременъ", "5732", "RUS", 0, true), 0);
            cinema = addMerchant(new Merchant(2, "Свартальвхейм", "4899", "RUS", 0, true), 0);
            airline = addMerchant(new Merchant(3, "PG Airlines", "4511", "RUS", 0, true), 0);
            List<Integer> atmBanks = new ArrayList<>(List.of(0, 0, 0));
            int[] q = quotas(MERCHANTS, HOME_MERCHANT_SHARE);
            int nm = mccs.size();
            double wsum = 0;
            for (Mcc m : mccs) if (!m.code.equals("6011") && !m.code.equals("4511")) wsum += Math.sqrt(m.weight + 0.05);
            // точки по странам: офлайн — по MCC (√ веса: мелких категорий тоже хватает), города — по населению
            for (int ci = 0; ci < BANKS.size(); ci++) {
                Bank b = BANKS.get(ci);
                Lexicon lx = names.get(b.country());
                Set<String> seen = new HashSet<>();
                int offlineQuota = (int) Math.round(q[ci] * (1 - ONLINE_SHARE));
                int onlineQuota = q[ci] - offlineQuota;
                for (Mcc m : mccs) {
                    if (m.code.equals("6011") || m.code.equals("4511") || m.online >= 1.0) continue;
                    int n = Math.max(3, (int) Math.round(offlineQuota * Math.sqrt(m.weight + 0.05) / wsum));
                    Rng r = ctx.stream("bnk.world.merchants").at(ci, m.idx);
                    for (int k = 0; k < n; k++) {
                        long city = sampleCity(ci, r);
                        String name = merchantName(lx, m, r);
                        for (int t = 0; t < 5 && seen.contains(city + "/" + m.code + "/" + name); t++) name = merchantName(lx, m, r);
                        name = unique(seen, city + "/" + m.code, name, lx.lang());
                        addMerchant(new Merchant(merchants.size() + 1, name, m.code, b.country(), city, false), 0);
                        atmBanks.add(0);
                    }
                }
                double osum = 0;
                for (Mcc m : mccs) if (m.online > 0 && !m.code.equals("4511")) osum += m.online * Math.sqrt(m.weight + 0.05);
                for (Mcc m : mccs) {
                    if (m.online <= 0 || m.code.equals("4511")) continue;
                    int n = Math.max(2, (int) Math.round(onlineQuota * m.online * Math.sqrt(m.weight + 0.05) / osum));
                    Rng r = ctx.stream("bnk.world.online").at(ci, m.idx);
                    for (int k = 0; k < n; k++) {
                        String name = merchantName(lx, m, r);
                        for (int t = 0; t < 5 && seen.contains("online/" + m.code + "/" + name); t++) name = merchantName(lx, m, r);
                        name = unique(seen, "online/" + m.code, name, lx.lang());
                        addMerchant(new Merchant(merchants.size() + 1, name, m.code, b.country(), 0, true), 0);
                        atmBanks.add(0);
                        onlineCount++;
                    }
                }
                // банкоматы банка: в крупных городах, число — по населению
                int topCities = b.home() ? 400 : 40;
                long[] cs = countryCities[ci];
                for (int k = 0; k < Math.min(topCities, cs.length); k++) {
                    City city = cityOf(cs[k]);
                    int n = (int) Math.max(1, Math.min(b.home() ? 12 : 6, city.population() / (b.home() ? 120_000 : 400_000)));
                    for (int j = 0; j < n; j++) {
                        String cityName = lx.lang().equals("ru") && !city.nameRu().isEmpty() ? city.nameRu() : city.name();
                        String name = atmName(b, lx.lang(), cityName, j + 1, n);
                        addMerchant(new Merchant(merchants.size() + 1, name, "6011", b.country(), city.id(), false), b.id());
                        atmBanks.add(b.id());
                        atmCount++;
                    }
                }
            }
            // «Вигрид» и клубы лиги — в конце справочника: только связанные платежи (повседневные покупки их не выбирают)
            ordinaryEnd = merchants.size();
            game = addMerchant(new Merchant(merchants.size() + 1, "Вигрид", GAME_MCC, "RUS", 0, true), 0);
            atmBanks.add(0);
            for (SportClub c : sportClubs(ctx)) {
                if (!"RUS".equals(cityCountry(c.cityId()))) {
                    throw new IllegalStateException("клуб " + c.id() + ": город " + c.cityId() + " не в России");
                }
                clubOnline.put(c.id(), addMerchant(new Merchant(merchants.size() + 1, "ФК «" + c.nameRu() + "»", CLUB_MCC,
                        "RUS", 0, true), 0));
                atmBanks.add(0);
                clubBox.put(c.id(), addMerchant(new Merchant(merchants.size() + 1, "ФК «" + c.nameRu() + "», касса стадиона",
                        CLUB_MCC, "RUS", c.cityId(), false), 0));
                atmBanks.add(0);
            }
            atmBank = atmBanks.stream().mapToInt(Integer::intValue).toArray();
            // индексы для выбора: в порядке создания (случайном по отношению к имени) — первые популярнее
            offline = new int[BANKS.size()][nm][];
            online = new int[BANKS.size()][nm][];
            List<List<List<Integer>>> off = new ArrayList<>();
            List<List<List<Integer>>> on = new ArrayList<>();
            for (int ci = 0; ci < BANKS.size(); ci++) {
                List<List<Integer>> a = new ArrayList<>();
                List<List<Integer>> o = new ArrayList<>();
                for (int k = 0; k < nm; k++) {
                    a.add(new ArrayList<>());
                    o.add(new ArrayList<>());
                }
                off.add(a);
                on.add(o);
            }
            Map<Long, List<List<Integer>>> byCity = new LinkedHashMap<>();
            Map<Integer, List<Integer>> atms = new TreeMap<>();
            Map<Long, List<Integer>> atmsCity = new LinkedHashMap<>();
            for (int i = 3; i < ordinaryEnd; i++) {
                Merchant m = merchants.get(i);
                int ci = countryIdx.get(m.country());
                int mi = mccByCode.get(m.mcc()).idx;
                if (atmBank[i] != 0) {
                    atms.computeIfAbsent(atmBank[i], k -> new ArrayList<>()).add(i);
                    atmsCity.computeIfAbsent(((long) atmBank[i] << 40) | m.cityId(), k -> new ArrayList<>()).add(i);
                    continue;
                }
                if (m.online()) {
                    on.get(ci).get(mi).add(i);
                } else {
                    off.get(ci).get(mi).add(i);
                    byCity.computeIfAbsent(m.cityId(), k -> {
                        List<List<Integer>> l = new ArrayList<>();
                        for (int x = 0; x < nm; x++) l.add(null);
                        return l;
                    });
                    List<List<Integer>> l = byCity.get(m.cityId());
                    if (l.get(mi) == null) l.set(mi, new ArrayList<>());
                    l.get(mi).add(i);
                }
            }
            for (int ci = 0; ci < BANKS.size(); ci++) {
                for (int k = 0; k < nm; k++) {
                    offline[ci][k] = toArray(off.get(ci).get(k));
                    online[ci][k] = toArray(on.get(ci).get(k));
                }
            }
            cityMcc = new int[byCity.size()][][];
            int c = 0;
            for (var e : byCity.entrySet()) {
                cityIdx.put(e.getKey(), c);
                cityMcc[c] = new int[nm][];
                for (int k = 0; k < nm; k++) cityMcc[c][k] = e.getValue().get(k) == null ? null : toArray(e.getValue().get(k));
                c++;
            }
            for (var e : atms.entrySet()) atmsByBank.put(e.getKey(), toArray(e.getValue()));
            for (var e : atmsCity.entrySet()) atmsByBankCity.put(e.getKey(), toArray(e.getValue()));
        }

        /** Клуб лиги «Девять миров» из входа {@code sport_clubs}. */
        record SportClub(int id, String nameRu, long cityId) {
        }

        private static List<SportClub> sportClubs(GenContext ctx) {
            List<SportClub> out = new ArrayList<>();
            try {
                TsvIn.read(ctx.config().input("sport_clubs"),
                        r -> out.add(new SportClub(r.getInt("id"), r.get("name_ru"), r.getLong("city_id"))));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            out.sort(java.util.Comparator.comparingInt(SportClub::id));
            return out;
        }

        private static int[] toArray(List<Integer> l) {
            int[] a = new int[l.size()];
            for (int i = 0; i < a.length; i++) a[i] = l.get(i);
            return a;
        }

        private Merchant addMerchant(Merchant m, int bankIgnored) {
            merchants.add(m);
            return m;
        }

        private static String unique(Set<String> seen, String scope, String name, String lang) {
            String n = name;
            for (int k = 2; !seen.add(scope + "/" + n); k++) {
                n = name + (lang.equals("ru") ? " № " : lang.equals("en") ? " #" : " ") + k;
            }
            return n;
        }

        /** Выдуманное название точки в стиле страны. */
        static String merchantName(Lexicon lx, Mcc m, Rng r) {
            String[] kinds = m.kinds.get(lx.lang());
            String kind = kinds[r.nextInt(kinds.length)];
            boolean after = kind.startsWith("+");
            if (after) kind = kind.substring(1);
            String core = core(lx, r);
            return switch (lx.lang()) {
                case "ru" -> after ? core + " " + kind : kind + " «" + core + "»";
                case "en", "tr", "ja" -> after ? core + " " + kind : kind + " " + core;
                case "de" -> after ? core + " " + kind : kind + " " + core;
                default -> after ? core + " " + kind : kind + " " + core; // fr, it, es, pt: «вид + имя»
            };
        }

        /** Основа названия: готовое имя или составное. */
        static String core(Lexicon lx, Rng r) {
            boolean hasCore = lx.core().length > 0;
            boolean hasAb = lx.a().length > 0 && lx.b().length > 0;
            if (hasCore && (!hasAb || r.chance(0.8) || lx.lang().equals("ru"))) return lx.core()[r.nextInt(lx.core().length)];
            if (!hasAb) return lx.a()[r.nextInt(lx.a().length)];
            String a = lx.a()[r.nextInt(lx.a().length)];
            String b = lx.b()[r.nextInt(lx.b().length)];
            if (lx.lang().equals("de") || isPinyin(lx)) return a + b;
            if (b.isEmpty()) return lx.lang().equals("en") && r.chance(0.15) ? "The " + a : a;
            return a + " " + b;
        }

        private static boolean isPinyin(Lexicon lx) {
            return lx.a().length > 0 && lx.a()[0].equals("Hua");
        }

        static String atmName(Bank b, String lang, String city, int k, int n) {
            String num = n > 1 ? " " + k : "";
            return switch (lang) {
                case "ru" -> "Банкомат «" + b.name() + "», " + city + (n > 1 ? " № " + k : "");
                case "de" -> b.name() + " Geldautomat " + city + num;
                case "fr" -> "DAB " + b.name() + " " + city + num;
                case "it" -> "ATM " + b.name() + " " + city + num;
                case "es" -> "Cajero " + b.name() + " " + city + num;
                case "pt" -> "Caixa " + b.name() + " " + city + num;
                default -> b.name() + " ATM " + city + num;
            };
        }

        // ------------------------------------------------------------ организации

        /** Отрасли организаций и их частота; слово отрасли в названии — {@code org} лексикона под тем же номером. */
        static final double[] INDUSTRY_WEIGHT = {9, 7, 6, 12, 15, 8, 7, 3, 6, 3, 5, 4, 4, 4, 12};

        private void buildOrganizations(GenContext ctx, Map<String, Lexicon> names) {
            int[] q = quotas(ORGANIZATIONS, HOME_ORG_SHARE);
            List<List<Integer>> byCountry = new ArrayList<>();
            Map<Long, List<Integer>> byCity = new LinkedHashMap<>();
            for (int ci = 0; ci < BANKS.size(); ci++) {
                Bank b = BANKS.get(ci);
                Lexicon lx = names.get(b.country());
                if (lx.org().length != INDUSTRY_WEIGHT.length || lx.ind().length != INDUSTRY_WEIGHT.length) {
                    throw new IllegalStateException("names.tsv " + b.country() + ": org и ind — по " + INDUSTRY_WEIGHT.length);
                }
                Rng r = ctx.stream("bnk.world.orgs").at(ci);
                Set<String> seen = new HashSet<>();
                List<Integer> mine = new ArrayList<>();
                for (int k = 0; k < q[ci]; k++) {
                    long city = sampleCity(ci, r);
                    int ind = r.weighted(INDUSTRY_WEIGHT);
                    String name = orgName(lx, ind, r);
                    for (int t = 0; t < 30 && seen.contains(name); t++) name = orgName(lx, ind, r);
                    if (seen.contains("org/" + name) && lx.lang().equals("ru") && name.endsWith("»")) {
                        String base = name.substring(0, name.length() - 1);
                        for (int n = 2; seen.contains("org/" + name); n++) name = base + "-" + n + "»";
                    }
                    name = unique(seen, "org", name, lx.lang());
                    Organization o = new Organization(orgs.size() + 1, name, b.country(), city, lx.ind()[ind]);
                    mine.add(orgs.size());
                    byCity.computeIfAbsent(city, x -> new ArrayList<>()).add(orgs.size());
                    orgs.add(o);
                }
                byCountry.add(mine);
            }
            orgsByCountry = new int[BANKS.size()][];
            for (int ci = 0; ci < BANKS.size(); ci++) orgsByCountry[ci] = toArray(byCountry.get(ci));
            for (var e : byCity.entrySet()) orgsByCity.put(e.getKey(), toArray(e.getValue()));
        }

        /** Название организации отрасли {@code ind} в стиле страны. */
        static String orgName(Lexicon lx, int ind, Rng r) {
            String legal = lx.legal()[r.nextInt(lx.legal().length)];
            String a = lx.a().length > 0 ? lx.a()[r.nextInt(lx.a().length)] : "";
            String org = lx.org()[ind];
            String tail = lx.tail().length == 0 ? "" : lx.tail()[r.nextInt(lx.tail().length)];
            String t = tail.isEmpty() ? "" : " " + tail;
            switch (lx.lang()) {
                case "ru": {
                    if (r.chance(0.15)) return legal + " «" + lx.core()[r.nextInt(lx.core().length)] + "-" + org + "»";
                    String n = r.chance(0.5) ? a + "-" + org + t : a + org.toLowerCase() + tail.toLowerCase();
                    return legal + " «" + n + "»";
                }
                case "de": {
                    String b = lx.b()[r.nextInt(lx.b().length)];
                    return a + b + " " + org + t + " " + legal;
                }
                case "fr", "it", "es", "pt": {
                    String first = r.chance(0.6) || lx.core().length == 0 ? a : lx.core()[r.nextInt(lx.core().length)];
                    return org + " " + first + t + " " + legal;
                }
                default: {
                    String first;
                    if (isPinyin(lx)) first = a + lx.b()[r.nextInt(lx.b().length)];
                    else if (lx.core().length > 0 && r.chance(0.4)) first = lx.core()[r.nextInt(lx.core().length)];
                    else first = a;
                    return first + " " + org + t + " " + legal;
                }
            }
        }

        // ------------------------------------------------------------ курсы и ставка

        private void buildFx(GenContext ctx) {
            fxFrom = ctx.period().from().minusDays(31);
            days = (int) (ctx.period().to().plusDays(31).toEpochDay() - fxFrom.toEpochDay()) + 1;
            rate = new double[FX.length][days];
            for (int c = 0; c < FX.length; c++) fxIdx.put(FX[c], c);
            // доллар к рублю — блуждание с небольшим сносом (рубль слабеет); остальные — доллар × кросс-курс
            double[] usd = walk(ctx.stream("bnk.world.fx").at(0), USD_RUB_START, USD_RUB_VOL, USD_RUB_DRIFT);
            for (int c = 0; c < FX.length; c++) {
                double[] p = CROSS.get(FX[c]);
                double[] cross = p[1] == 0 && p[2] == 0 ? constant(p[0])
                        : walk(ctx.stream("bnk.world.fx").at(c + 1), p[0], p[1], p[2]);
                for (int d = 0; d < days; d++) {
                    double v = usd[d] / cross[d];
                    rate[c][d] = BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).doubleValue();
                }
            }
        }

        private double[] constant(double v) {
            double[] a = new double[days];
            Arrays.fill(a, v);
            return a;
        }

        /** Геометрическое блуждание по дням: годовые волатильность и снос; слабый возврат к тренду. */
        private double[] walk(Rng r, double start, double vol, double drift) {
            double[] a = new double[days];
            double lg = Math.log(start);
            double trend = lg;
            double dv = vol / Math.sqrt(365);
            for (int d = 0; d < days; d++) {
                a[d] = Math.exp(lg);
                trend += drift / 365;
                lg += drift / 365 + dv * r.gaussian() - 0.01 * (lg - trend);
            }
            return a;
        }

        private void buildKeyRates(GenContext ctx) {
            for (Object[] k : KEY_DECISIONS) {
                LocalDate decided = LocalDate.parse((String) k[0]);
                LocalDate from = decided.plusDays(1);
                while (!ctx.calendar().isWorking(from)) from = from.plusDays(1);
                keyRates.add(new KeyRate(decided, from, (Double) k[1], (Boolean) k[2]));
            }
        }

        // ------------------------------------------------------------ World

        @Override
        public List<Bank> banks() {
            return BANKS;
        }

        @Override
        public Bank bank(int id) {
            return BANKS.get(id - 1);
        }

        @Override
        public Bank bankOf(String country) {
            Integer i = countryIdx.get(country);
            return i == null ? null : BANKS.get(i);
        }

        @Override
        public Map<String, Double> mccWeights(String country) {
            Map<String, Double> w = weightsByCountry.get(country);
            if (w == null) throw new IllegalArgumentException("нет страны " + country);
            return w;
        }

        @Override
        public List<String> mccCodes() {
            return mccs.stream().map(Mcc::code).toList();
        }

        private Mcc mcc(String code) {
            Mcc m = mccByCode.get(code);
            if (m == null) throw new IllegalArgumentException("нет MCC " + code);
            return m;
        }

        @Override
        public String mccCategory(String mcc) {
            return mcc(mcc).category;
        }

        @Override
        public double onlineShare(String mcc) {
            return mcc(mcc).online;
        }

        @Override
        public long medianCheck(String country, String mccCode) {
            String key = country + ":" + mccCode;
            Long v = medianCache.get(key);
            if (v != null) return v;
            Bank b = bankOf(country);
            if (b == null) throw new IllegalArgumentException("нет страны " + country);
            double rub = mcc(mccCode).medianRub * PRICE_LEVEL.get(country);
            double local = rub / rubPer(b.currency(), fxFrom.plusDays(31));
            long minor;
            if (World.wholeUnits(b.currency())) minor = Math.max(1, Math.round(round2(local))) * 100;
            else minor = Math.max(1, Math.round(round2(local * 100)));
            medianCache.put(key, minor);
            return minor;
        }

        /** Две значащие цифры (≥ 100 — до десятков и т. д.). */
        private static double round2(double x) {
            if (x <= 0) return x;
            double p = Math.pow(10, Math.floor(Math.log10(x)) - 1);
            return Math.round(x / p) * p;
        }

        private static int pick(int[] l, Rng r) {
            // Парето: первые в списке — популярнее
            double u = r.nextDouble();
            int k = (int) (l.length * u * u);
            return l[Math.min(k, l.length - 1)];
        }

        @Override
        public Merchant merchant(String country, String mccCode, long cityId, Rng r) {
            Integer ci = countryIdx.get(country);
            if (ci == null) throw new IllegalArgumentException("нет страны " + country);
            Mcc m = mccByCode.get(mccCode);
            if (m == null) m = mccByCode.get("5999");
            int mi = m.idx;
            int[] on = online[ci][mi];
            if (m.online > 0 && on.length > 0 && (m.online >= 1.0 || r.nextDouble() < m.online)) {
                return merchants.get(pick(on, r));
            }
            int c = cityIdx.get(cityId);
            if (c >= 0) {
                int[] l = cityMcc[c][mi];
                if (l != null && r.nextDouble() < OWN_CITY) return merchants.get(pick(l, r));
            }
            int[] l = offline[ci][mi];
            if (l.length > 0) return merchants.get(pick(l, r));
            if (on.length > 0) return merchants.get(pick(on, r));
            return merchants.get(pick(offline[ci][mccByCode.get("5999").idx], r));
        }

        @Override
        public Merchant onlineMerchant(String country, String mccCode, Rng r) {
            Integer ci = countryIdx.get(country);
            if (ci == null) throw new IllegalArgumentException("нет страны " + country);
            Mcc m = mccByCode.get(mccCode);
            if (m == null) m = mccByCode.get("5999");
            int[] on = online[ci][m.idx];
            if (on.length > 0) return merchants.get(pick(on, r));
            int[] l = offline[ci][m.idx];
            return merchants.get(pick(l.length > 0 ? l : online[ci][mccByCode.get("5999").idx], r));
        }

        @Override
        public Merchant merchant(long id) {
            return merchants.get((int) id - 1);
        }

        @Override
        public Merchant kremen() {
            return kremen;
        }

        @Override
        public Merchant cinema() {
            return cinema;
        }

        @Override
        public Merchant airline() {
            return airline;
        }

        @Override
        public Merchant game() {
            return game;
        }

        @Override
        public Merchant club(int clubId, boolean boxOffice) {
            Merchant m = (boxOffice ? clubBox : clubOnline).get(clubId);
            if (m == null) throw new IllegalArgumentException("нет клуба " + clubId);
            return m;
        }

        @Override
        public boolean gameOrClub(long merchantId) {
            return merchantId > ordinaryEnd && merchantId <= merchants.size();
        }

        @Override
        public Merchant atm(int bankId, long cityId, Rng r) {
            int[] l = atmsByBankCity.get(((long) bankId << 40) | cityId);
            if (l == null) l = atmsByBank.get(bankId);
            if (l == null) throw new IllegalArgumentException("нет банкоматов банка " + bankId);
            return merchants.get(l[r.nextInt(l.length)]);
        }

        @Override
        public Organization employer(String country, long cityId, Rng r) {
            Integer ci = countryIdx.get(country);
            if (ci == null) throw new IllegalArgumentException("нет страны " + country);
            int[] city = orgsByCity.get(cityId);
            if (city != null && orgs.get(city[0]).country().equals(country) && r.nextDouble() < OWN_CITY_EMPLOYER) {
                return orgs.get(pick(city, r));
            }
            return orgs.get(pick(orgsByCountry[ci], r));
        }

        @Override
        public Organization organization(long id) {
            return orgs.get((int) id - 1);
        }

        @Override
        public long city(String country, Rng r) {
            Integer ci = countryIdx.get(country);
            if (ci == null) throw new IllegalArgumentException("нет страны " + country);
            return sampleCity(ci, r);
        }

        @Override
        public String zone(long cityId) {
            City c = cityOf(cityId);
            return c == null ? null : c.zone();
        }

        @Override
        public String cityCountry(long cityId) {
            City c = cityOf(cityId);
            return c == null ? null : c.country();
        }

        @Override
        public double rubPer(String currency, LocalDate day) {
            if (currency.equals("RUB")) return 1.0;
            Integer c = fxIdx.get(currency);
            if (c == null) throw new IllegalArgumentException("нет курса " + currency);
            long d = day.toEpochDay() - fxFrom.toEpochDay();
            if (d < 0) d = 0;
            if (d >= days) d = days - 1;
            return rate[c][(int) d];
        }

        @Override
        public double keyRate(LocalDate day) {
            double v = keyRates.getFirst().rate();
            for (KeyRate k : keyRates) if (!k.validFrom().isAfter(day)) v = k.rate();
            return v;
        }
    }

    /** Отображение long → int с открытой адресацией (без упаковки; −1 — нет ключа). */
    static final class LongIntMap {
        private long[] keys;
        private int[] vals;
        private boolean[] used;
        private int size;

        LongIntMap(int capacity) {
            int n = Integer.highestOneBit(Math.max(16, capacity) * 2 - 1);
            keys = new long[n];
            vals = new int[n];
            used = new boolean[n];
        }

        private static int mix(long k) {
            k ^= k >>> 33;
            k *= 0xff51afd7ed558ccdL;
            k ^= k >>> 33;
            return (int) k;
        }

        void put(long k, int v) {
            if (size * 2 >= keys.length) grow();
            int mask = keys.length - 1;
            int i = mix(k) & mask;
            while (used[i] && keys[i] != k) i = (i + 1) & mask;
            if (!used[i]) {
                used[i] = true;
                keys[i] = k;
                size++;
            }
            vals[i] = v;
        }

        int get(long k) {
            int mask = keys.length - 1;
            int i = mix(k) & mask;
            while (used[i]) {
                if (keys[i] == k) return vals[i];
                i = (i + 1) & mask;
            }
            return -1;
        }

        private void grow() {
            long[] ok = keys;
            int[] ov = vals;
            boolean[] ou = used;
            keys = new long[ok.length * 2];
            vals = new int[ok.length * 2];
            used = new boolean[ok.length * 2];
            size = 0;
            for (int i = 0; i < ok.length; i++) if (ou[i]) put(ok[i], ov[i]);
        }
    }
}
