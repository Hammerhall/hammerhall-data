package io.hammerhall.data.gam.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Каталог магазина: предметы (облики, эмоции, знамёна, рамки; награды «Саги», наборы месяца подписчику, награды
 * праздников, предметы наборов), предложения (пакеты рун, «Сага», наборы), цены по валютам своими ступенями и витрина
 * дня. Одинаков во всех профилях.
 */
final class Catalog {
    private Catalog() {
    }

    /** Ступени цен (1–6) по валютам, в сотых; у KZT, UZS, AMD — целые. Пакеты: 100 … 6 000 рун. */
    static final Map<String, long[]> LADDER = Map.ofEntries(
            Map.entry("RUB", new long[]{99_00, 299_00, 599_00, 1490_00, 2990_00, 5990_00}),
            Map.entry("KZT", new long[]{590_00, 1790_00, 3490_00, 8990_00, 17990_00, 35990_00}),
            Map.entry("BYN", new long[]{3_49, 9_99, 19_99, 49_99, 99_99, 199_99}),
            Map.entry("UZS", new long[]{12900_00, 37900_00, 74900_00, 189000_00, 379000_00, 749000_00}),
            Map.entry("AMD", new long[]{490_00, 1490_00, 2900_00, 7400_00, 14900_00, 29900_00}),
            Map.entry("EUR", new long[]{99, 2_99, 5_99, 14_99, 29_99, 59_99}),
            Map.entry("GBP", new long[]{89, 2_69, 5_49, 13_49, 26_99, 53_99}),
            Map.entry("SEK", new long[]{11_00, 34_00, 69_00, 169_00, 339_00, 679_00}),
            Map.entry("USD", new long[]{99, 2_99, 5_99, 14_99, 29_99, 59_99}),
            Map.entry("BRL", new long[]{4_99, 14_99, 29_99, 74_99, 149_99, 299_99}),
            Map.entry("TRY", new long[]{39_99, 119_99, 239_99, 599_99, 1199_99, 2399_99}),
            Map.entry("AED", new long[]{3_69, 10_99, 21_99, 54_99, 109_99, 219_99}));
    /** Новые ступени: рубли — с 01.10.2026, лиры — с 01.01.2026 и 01.01.2027. */
    static final LocalDate RUB_UP = LocalDate.of(2026, 10, 1);
    static final long[] RUB2 = {109_00, 329_00, 649_00, 1690_00, 3290_00, 6490_00};
    static final LocalDate TRY_UP1 = LocalDate.of(2026, 1, 1), TRY_UP2 = LocalDate.of(2027, 1, 1);
    static final long[] TRY2 = {49_99, 149_99, 299_99, 749_99, 1499_99, 2999_99};
    static final long[] TRY3 = {59_99, 189_99, 379_99, 949_99, 1899_99, 3799_99};

    static long tierPrice(String cur, int tier, LocalDate d) {
        if (cur.equals("RUB") && !d.isBefore(RUB_UP)) return RUB2[tier - 1];
        if (cur.equals("TRY") && !d.isBefore(TRY_UP2)) return TRY3[tier - 1];
        if (cur.equals("TRY") && !d.isBefore(TRY_UP1)) return TRY2[tier - 1];
        return LADDER.get(cur)[tier - 1];
    }

    /** Даты смены ступеней валюты после {@code from} (по возрастанию). */
    static List<LocalDate> changes(String cur) {
        if (cur.equals("RUB")) return List.of(RUB_UP);
        if (cur.equals("TRY")) return List.of(TRY_UP1, TRY_UP2);
        return List.of();
    }

    static final int[] PACK_RUNES = {100, 300, 600, 1500, 3000, 6000};
    static final int[] PACK_BONUS = {0, 10, 50, 200, 600, 1500};

    // ---------------------------------------------------------------- построение

    static void build(World w, RandomStreams rs, long now) {
        items(w, rs, now);
        offers(w);
        prices(w);
        rotation(w, rs, now);
    }

    private static String[] theme(int i) {
        return Names.THEMES[Math.floorMod(i, Names.THEMES.length)];
    }

    private static LocalDate day(long t) {
        return LocalDate.ofEpochDay(Math.floorDiv(t, World.DAY));
    }

    private static void items(World w, RandomStreams rs, long now) {
        RandomStreams.Stream st = rs.stream("world.items");
        List<World.Item> it = w.items;
        LocalDate launch = day(World.LAUNCH);
        // стартовые: пять рядовых — у каждой новой учётной записи
        String[][] starter = {{"emote", "Поклон: Утренний туман", "Bow: Morning Mist"}, {"banner", "Знамя: Первый поход", "Banner: First Raid"},
                {"frame", "Рамка: Новобранец", "Frame: Recruit"}, {"emote", "Приветствие: Северная звезда", "Greeting: North Star"},
                {"banner", "Стяг: Дым очага", "Standard: Hearth Smoke"}};
        w.starterItems = new int[3];
        for (int i = 0; i < starter.length; i++) {
            it.add(new World.Item(it.size() + 1, starter[i][0], starter[i][1], starter[i][2], null, "common", null, null, null,
                    launch, "starter"));
            if (i < 3) w.starterItems[i] = it.size();
        }
        // облики героев: у каждого 30–40, выходят с героем и дальше с патчами
        String[] rar = {"common", "rare", "epic", "legendary"};
        for (int h = 0; h < w.heroes; h++) {
            Names.Hero hero = Names.HEROES.get(h);
            int n = 30 + (h * 7) % 11;
            Rng r = st.at(1, h);
            int[] order = new int[Names.THEMES.length];
            for (int i = 0; i < order.length; i++) order[i] = i;
            r.shuffle(order);
            for (int i = 0; i < n; i++) {
                String[] th = Names.THEMES[order[i]];
                String rarity = rar[r.weighted(new double[]{40, 32, 20, 8})];
                int price = switch (rarity) {
                    case "common" -> 400;
                    case "rare" -> 800;
                    case "epic" -> 1200;
                    default -> 2000;
                };
                LocalDate rel = releaseDay(w, r, w.heroReleased[h], now);
                it.add(new World.Item(it.size() + 1, "skin", hero.ru() + ": " + th[0], hero.en() + ": " + th[1], h + 1, rarity,
                        price, null, null, rel, "shop"));
            }
        }
        // эмоции, знамёна, рамки — для всех героев
        Rng r = st.at(2);
        for (int a = 0; a < Names.EMOTES.length; a++) {
            for (int k = 0; k < 30; k++) {
                String[] th = theme(a * 7 + k * 3);
                String rarity = rar[r.weighted(new double[]{45, 33, 16, 6})];
                Integer runes = rarity.equals("epic") ? Integer.valueOf(500) : rarity.equals("legendary") ? Integer.valueOf(900) : null;
                Integer silver = runes != null ? null : Integer.valueOf(rarity.equals("common") ? 2500 : 6000);
                it.add(new World.Item(it.size() + 1, "emote", Names.EMOTES[a][0] + ": " + th[0], Names.EMOTES[a][1] + ": " + th[1],
                        null, rarity, runes, silver, null, releaseDay(w, r, World.LAUNCH, now), "shop"));
            }
        }
        for (String[][] kinds : new String[][][]{Names.BANNER_KINDS, Names.FRAME_KINDS}) {
            String kind = kinds == Names.BANNER_KINDS ? "banner" : "frame";
            for (String[] k : kinds) {
                for (int t = 0; t < Names.THEMES.length; t++) {
                    String[] th = Names.THEMES[t];
                    String rarity = rar[r.weighted(new double[]{50, 30, 15, 5})];
                    Integer runes = rarity.equals("epic") ? Integer.valueOf(300) : rarity.equals("legendary") ? Integer.valueOf(600) : null;
                    Integer silver = runes != null ? null : Integer.valueOf(rarity.equals("common") ? 1500 : 4000);
                    it.add(new World.Item(it.size() + 1, kind, k[0] + ": " + th[0], k[1] + ": " + th[1], null, rarity, runes,
                            silver, null, releaseDay(w, r, World.LAUNCH, now), "shop"));
                }
            }
        }
        // «Сага»: у каждого сезона 12 наград бесплатной дорожки и 30 — платной; не продаются
        w.sagaFree = new int[w.seasons][12];
        w.sagaPaid = new int[w.seasons][30];
        String[] kinds = {"skin", "emote", "banner", "frame"};
        String[][] kindWord = {{"Облик", "Skin"}, {"Эмоция", "Emote"}, {"Знамя", "Banner"}, {"Рамка", "Frame"}};
        for (int s = 1; s <= w.seasons; s++) {
            Rng q = st.at(3, s);
            LocalDate rel = day(w.seasonStart[s - 1]);
            for (int i = 0; i < 42; i++) {
                boolean paid = i >= 12;
                int kk = q.nextInt(4);
                Integer hero = kk == 0 ? 1 + q.nextInt(Math.max(1, heroesBy(w, w.seasonStart[s - 1]))) : null;
                String[] th = theme(s * 11 + i);
                String rarity = paid ? rar[1 + q.nextInt(3)] : rar[q.nextInt(2)];
                String ru = (hero != null ? Names.HEROES.get(hero - 1).ru() : kindWord[kk][0]) + ": " + th[0] + " (сезон " + s + ")";
                String en = (hero != null ? Names.HEROES.get(hero - 1).en() : kindWord[kk][1]) + ": " + th[1] + " (Season " + s + ")";
                it.add(new World.Item(it.size() + 1, kinds[kk], ru, en, hero, rarity, null, null, s, rel,
                        paid ? "saga_paid" : "saga_free"));
                if (paid) w.sagaPaid[s - 1][i - 12] = it.size();
                else w.sagaFree[s - 1][i] = it.size();
            }
        }
        // набор месяца подписчику: рамка месяца (октябрь 2025 — октябрь 2027)
        String[] months = {"январь", "февраль", "март", "апрель", "май", "июнь", "июль", "август", "сентябрь", "октябрь",
                "ноябрь", "декабрь"};
        String[] monthsEn = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October",
                "November", "December"};
        for (LocalDate m = LocalDate.of(2025, 10, 1); !m.isAfter(LocalDate.of(2027, 10, 1)); m = m.plusMonths(1)) {
            it.add(new World.Item(it.size() + 1, "frame", "Венец подписчика: " + months[m.getMonthValue() - 1] + " " + m.getYear(),
                    "Subscriber Crest: " + monthsEn[m.getMonthValue() - 1] + " " + m.getYear(), null, "epic", null, null, null, m,
                    "perk"));
            w.perkItemByMonth.put(m.getYear() * 12 + m.getMonthValue() - 1, it.size());
        }
        // награды праздников — по предмету на праздник
        for (World.Event e : w.events) {
            if (!e.kind().equals("holiday")) continue;
            it.add(new World.Item(it.size() + 1, "banner", "Знамя праздника: " + e.nameRu(), "Holiday Banner: " + e.nameEn(),
                    null, "rare", null, null, null, day(e.start()), "event"));
            w.eventItem.put(e.id(), it.size());
        }
    }

    /** Героев, вышедших к моменту (герои нумеруются по выходу). */
    static int heroesBy(World w, long t) {
        int n = 0;
        for (int h = 0; h < w.heroes; h++) if (w.heroReleased[h] <= t) n++;
        return n;
    }

    /** День выхода предмета: с героем или позже — в день планового патча до «сейчас». */
    private static LocalDate releaseDay(World w, Rng r, long notBefore, long now) {
        if (r.chance(0.45)) return day(Math.max(notBefore, World.LAUNCH));
        int kMin = (int) Math.max(-20, Math.ceil((notBefore - World.epoch(World.GRID0)) / (14.0 * World.DAY)));
        int kMax = (int) ((now - World.epoch(World.GRID0)) / (14L * World.DAY));
        if (kMin > kMax) return day(notBefore);
        LocalDate d = World.grid(kMin + r.nextInt(kMax - kMin + 1));
        return d.isBefore(day(World.LAUNCH)) ? day(World.LAUNCH) : d;
    }

    private static void offers(World w) {
        List<World.Offer> of = w.offers;
        String[] tierRu = {"Горсть рун", "Мешочек рун", "Ларец рун", "Сундук рун", "Клад рун", "Сокровищница рун"};
        String[] tierEn = {"Handful of Runes", "Pouch of Runes", "Casket of Runes", "Chest of Runes", "Hoard of Runes",
                "Treasury of Runes"};
        for (int t = 1; t <= 6; t++) {
            of.add(new World.Offer(of.size() + 1, "runes", tierRu[t - 1], tierEn[t - 1], PACK_RUNES[t - 1], PACK_BONUS[t - 1],
                    false, null, null, null, World.LAUNCH, null, t));
        }
        for (int t = 1; t <= 6; t++) {
            of.add(new World.Offer(of.size() + 1, "runes", tierRu[t - 1] + " — первая покупка вдвое",
                    tierEn[t - 1] + " — First Purchase Double", PACK_RUNES[t - 1], PACK_RUNES[t - 1] + 2 * PACK_BONUS[t - 1], true,
                    null, null, null, World.LAUNCH, null, t));
        }
        for (int s = 1; s <= w.seasons; s++) {
            of.add(new World.Offer(of.size() + 1, "saga", "«Сага» сезона " + s, "Saga, Season " + s, 0, 0, false, null, 950, s,
                    w.seasonStart[s - 1], w.seasonEnd[s - 1], 0));
        }
        // наборы: месяца (предмет и 200 рун), героя (облик нового героя и 500 рун), праздника (предмет и 300 рун)
        for (World.Item i : new ArrayList<>(w.items)) {
            if (!i.use().equals("perk")) continue;
            LocalDate m = i.released();
            int itemId = addBundleItem(w, "Набор месяца: " + monthTheme(m)[0], "Monthly Bundle: " + monthTheme(m)[1], "skin",
                    1 + Math.floorMod(m.getYear() * 12 + m.getMonthValue(), 40), m);
            of.add(new World.Offer(of.size() + 1, "bundle", "Набор месяца " + m.getMonthValue() + "." + m.getYear(),
                    "Monthly Bundle " + m.getMonthValue() + "." + m.getYear(), 200, 0, false, itemId, null, null,
                    World.epoch(m), World.epoch(m.plusMonths(1)), 3));
        }
        for (int h = 40; h < w.heroes; h++) {
            Names.Hero hero = Names.HEROES.get(h);
            LocalDate d = day(w.heroReleased[h]);
            int itemId = addBundleItem(w, hero.ru() + ": Первый поход", hero.en() + ": First Raid", "skin", h + 1, d);
            of.add(new World.Offer(of.size() + 1, "bundle", "Набор героя: " + hero.ru(), "Hero Bundle: " + hero.en(), 500, 0,
                    false, itemId, null, null, w.heroReleased[h], w.heroReleased[h] + 28L * World.DAY, 4));
        }
        for (World.Event e : w.events) {
            if (!e.kind().equals("holiday")) continue;
            int itemId = addBundleItem(w, "Облик праздника: " + e.nameRu(), "Holiday Skin: " + e.nameEn(), "skin",
                    1 + Math.floorMod(e.id() * 13, 40), day(e.start()));
            of.add(new World.Offer(of.size() + 1, "bundle", "Набор праздника: " + e.nameRu(), "Holiday Bundle: " + e.nameEn(),
                    300, 0, false, itemId, null, null, e.start(), e.end(), 3));
        }
        // распродажи: пакеты рун с бонусом +50 %
        for (World.Event e : w.events) {
            if (!e.kind().equals("sale")) continue;
            for (int t = 1; t <= 6; t++) {
                of.add(new World.Offer(of.size() + 1, "runes", tierRu[t - 1] + " — " + e.nameRu(), tierEn[t - 1] + " — " + e.nameEn(),
                        PACK_RUNES[t - 1], PACK_BONUS[t - 1] + PACK_RUNES[t - 1] / 2, false, null, null, null, e.start(), e.end(), t));
            }
        }
    }

    private static String[] monthTheme(LocalDate m) {
        return theme(m.getYear() * 12 + m.getMonthValue() * 5);
    }

    private static int addBundleItem(World w, String ru, String en, String kind, int heroId, LocalDate rel) {
        w.items.add(new World.Item(w.items.size() + 1, kind, ru, en, kind.equals("skin") ? heroId : null, "legendary", null,
                null, null, rel, "bundle"));
        return w.items.size();
    }

    private static void prices(World w) {
        for (World.Offer o : w.offers) {
            if (o.priceRunes() != null) continue;
            LocalDate from = day(o.start());
            for (String cur : WorldTables.CURRENCIES) {
                w.prices.add(new World.Price(o.id(), cur, from, tierPrice(cur, o.tier(), from)));
                for (LocalDate ch : changes(cur)) {
                    if (ch.isAfter(from) && (o.end() == null || World.epoch(ch) < o.end())) {
                        w.prices.add(new World.Price(o.id(), cur, ch, tierPrice(cur, o.tier(), ch)));
                    }
                }
            }
        }
    }

    /** Витрина: 11 слотов на день — 2 дорогих облика, 4 облика, 2 эмоции, 3 знамени или рамки; на 7 дней после «сейчас». */
    private static void rotation(World w, RandomStreams rs, long now) {
        LocalDate from = World.GRID0;
        LocalDate to = day(now).plusDays(7);
        int days = (int) (to.toEpochDay() - from.toEpochDay()) + 1;
        w.rotationFrom = from;
        w.rotItem = new int[days][11];
        w.rotRunes = new int[days][11];
        w.rotSilver = new int[days][11];
        w.rotDisc = new int[days][11];
        RandomStreams.Stream st = rs.stream("world.rotation");
        for (int d = 0; d < days; d++) {
            LocalDate day = from.plusDays(d);
            long t = World.epoch(day) + 12 * 3600;
            List<List<World.Item>> pools = List.of(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
            for (World.Item i : w.items) {
                if (!i.use().equals("shop") || i.released().isAfter(day)) continue;
                boolean dear = i.rarity().equals("epic") || i.rarity().equals("legendary");
                switch (i.kind()) {
                    case "skin" -> pools.get(dear ? 0 : 1).add(i);
                    case "emote" -> pools.get(2).add(i);
                    default -> pools.get(3).add(i);
                }
            }
            World.Event sale = w.eventAt("sale", t);
            Rng r = st.at(day.toEpochDay());
            int[] slotPool = {0, 0, 1, 1, 1, 1, 2, 2, 3, 3, 3};
            java.util.Set<Integer> used = new java.util.HashSet<>();
            for (int s = 0; s < 11; s++) {
                List<World.Item> pool = pools.get(slotPool[s]);
                World.Item i;
                do {
                    i = pool.get(r.nextInt(pool.size()));
                } while (!used.add(i.id()));
                int disc = 0;
                if (sale != null && i.priceRunes() != null) disc = (int) Math.round((1 - sale.mult()) * 100);
                else if (r.chance(0.12)) disc = 10 * (1 + r.nextInt(3));
                w.rotItem[d][s] = i.id();
                if (i.priceRunes() != null) w.rotRunes[d][s] = (int) Math.round(i.priceRunes() * (100 - disc) / 1000.0) * 10;
                else w.rotSilver[d][s] = (int) Math.round(i.priceSilver() * (100 - disc) / 1000.0) * 10;
                w.rotDisc[d][s] = disc;
            }
        }
    }
}
