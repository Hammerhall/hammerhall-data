package io.hammerhall.data.gam.world;

import io.hammerhall.data.core.gen.Key;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Модель мира игры для следующих модулей: регионы, сервера, задержки, герои и сила героев по времени, карты, сезоны,
 * патчи и окна работ, события, инциденты, каталог (предметы, предложения, цены, витрина). Время — секунды Unix (UTC).
 */
public final class World {
    public static final Key<World> KEY = Key.of("gam.world");

    /** Выход игры: 12.11.2024, 10:00 UTC (сезон 1). */
    public static final long LAUNCH = LocalDate.of(2024, 11, 12).atStartOfDay(ZoneOffset.UTC).toEpochSecond() + 10 * 3600;
    /** Сетка патчей: среды раз в две недели от 01.10.2025 (начало окна, сезон 5). */
    public static final LocalDate GRID0 = LocalDate.of(2025, 10, 1);
    public static final int DAY = 86_400;

    public static long epoch(LocalDate d) {
        return d.atStartOfDay(ZoneOffset.UTC).toEpochSecond();
    }

    public static LocalDate grid(int k) {
        return GRID0.plusDays(14L * k);
    }

    // ---------------------------------------------------------------- регионы и сервера

    public static final int REGIONS = 10;
    public final String[] regionCode = new String[REGIONS];
    public final long[] regionCity = new long[REGIONS];
    public final double[] regionLat = new double[REGIONS], regionLon = new double[REGIONS];
    public final long[] regionOpen = new long[REGIONS];
    public final boolean[] regionSmall = new boolean[REGIONS];

    public record Server(int id, int region, String host, int slots, long open, long close) {
    }

    public final List<Server> servers = new ArrayList<>();
    /** Сервера региона (индексы в {@link #servers}). */
    public int[][] serversByRegion;
    /** Заложено: сервер с отстающими часами и неделя отставания. */
    public int driftServer;
    public long driftFrom, driftTo;

    public boolean regionOpen(int r, long t) {
        return t >= regionOpen[r];
    }

    // ---------------------------------------------------------------- задержки

    /** Города справочника задержек (по возрастанию id) и RTT: {@code rtt[i * REGIONS + r]}. */
    public long[] latCity;
    public short[] rtt;

    public int cityIndex(long cityId) {
        int i = Arrays.binarySearch(latCity, cityId);
        if (i < 0) throw new IllegalArgumentException("город " + cityId + " вне справочника задержек");
        return i;
    }

    public int rtt(int cityIdx, int region) {
        return rtt[cityIdx * REGIONS + region];
    }

    // ---------------------------------------------------------------- герои и карты

    public int heroes;
    public String[] heroRole;
    public long[] heroReleased;
    /** Сила героя (очки Эло к силе команды) по времени: моменты изменения и значения после. */
    public long[][] heroForceAt;
    public double[][] heroForce;

    public double heroForce(int h, long t) {
        long[] at = heroForceAt[h];
        double[] v = heroForce[h];
        int i = Arrays.binarySearch(at, t);
        if (i < 0) i = -i - 2;
        return i < 0 ? 0 : v[i];
    }

    public int maps;
    public String[] mapKind;
    public long[] mapReleased, mapRetired;

    // ---------------------------------------------------------------- сезоны, патчи, события, инциденты

    public int seasons;
    public long[] seasonStart, seasonEnd;
    public double[] seasonK;

    /** Сезон (номер с 1) на момент. */
    public int seasonAt(long t) {
        for (int s = seasons; s >= 1; s--) if (t >= seasonStart[s - 1]) return s;
        return 1;
    }

    public int patches;
    public String[] patchVersion, patchKind;
    public int[] patchSeason;
    public long[] patchReleased, patchMaintFrom, patchMaintTo;
    /** Окна работ (по возрастанию): с — по. */
    public long[] maintFrom, maintTo;

    /** Патч (id с 1), действующий на момент: последний вышедший; до первого — первый. */
    public int patchAt(long t) {
        int p = 1;
        for (int i = 0; i < patches; i++) if (patchReleased[i] <= t) p = i + 1;
        return p;
    }

    /** Окно работ, в котором момент; −1 — нет. */
    public int maintenanceAt(long t) {
        int i = Arrays.binarySearch(maintFrom, t);
        if (i < 0) i = -i - 2;
        return i >= 0 && t < maintTo[i] ? i : -1;
    }

    /** Начало ближайшего окна работ не раньше момента; {@link Long#MAX_VALUE} — нет. */
    public long nextMaintenance(long t) {
        int i = Arrays.binarySearch(maintFrom, t);
        if (i < 0) i = -i - 1;
        return i < maintFrom.length ? maintFrom[i] : Long.MAX_VALUE;
    }

    public record Event(int id, String kind, String nameRu, String nameEn, boolean mode, double mult, long start, long end) {
    }

    public final List<Event> events = new ArrayList<>();

    public record Incident(int id, int region, String kind, long start, long end, Integer compensation) {
        public boolean drops() {
            return !kind.equals("degraded");
        }
    }

    public final List<Incident> incidents = new ArrayList<>();
    /** Инциденты региона по началу. */
    public List<List<Incident>> incidentsByRegion;

    /** Инцидент региона, идущий в момент; {@code null} — нет. */
    public Incident incidentAt(int region, long t) {
        for (Incident x : incidentsByRegion.get(region)) if (t >= x.start() && t < x.end()) return x;
        return null;
    }

    /** Первый инцидент региона, начавшийся в (from, to]; {@code null} — нет. */
    public Incident incidentStarting(int region, long from, long to) {
        for (Incident x : incidentsByRegion.get(region)) if (x.start() > from && x.start() <= to) return x;
        return null;
    }

    /** Активное событие вида на момент; {@code null} — нет. */
    public Event eventAt(String kind, long t) {
        for (Event e : events) if (e.kind().equals(kind) && t >= e.start() && t < e.end()) return e;
        return null;
    }

    // ---------------------------------------------------------------- каталог

    public record Item(int id, String kind, String nameRu, String nameEn, Integer heroId, String rarity, Integer priceRunes,
                       Integer priceSilver, Integer seasonId, LocalDate released, String use) {
    }

    /** Предметы; {@code use}: shop, starter, saga_free, saga_paid, perk, bundle, event. */
    public final List<Item> items = new ArrayList<>();
    public int[] starterItems;
    /** Награды «Саги» сезона: бесплатная дорожка (12 — уровни 5, 10, …, 60), платная (30 — чётные уровни). */
    public int[][] sagaFree, sagaPaid;
    /** Набор месяца подписчику — предмет месяца: ключ — год × 12 + месяц − 1. */
    public final java.util.Map<Integer, Integer> perkItemByMonth = new java.util.HashMap<>();
    /** Награды праздников: событие → предмет. */
    public final java.util.Map<Integer, Integer> eventItem = new java.util.HashMap<>();

    public record Offer(int id, String kind, String nameRu, String nameEn, int runes, int bonus, boolean firstTime,
                        Integer itemId, Integer priceRunes, Integer seasonId, long start, Long end, int tier) {
        public boolean onSale(long t) {
            return t >= start && (end == null || t < end);
        }
    }

    public final List<Offer> offers = new ArrayList<>();

    /** Цена предложения: предложение, валюта, с даты, цена в сотых. */
    public record Price(int offerId, String currency, LocalDate from, long minor) {
    }

    public final List<Price> prices = new ArrayList<>();

    /** Цена ступени (1–6) в валюте на дату, в сотых. */
    public long tierPrice(String currency, int tier, LocalDate d) {
        return Catalog.tierPrice(currency, tier, d);
    }

    /** Витрина: день (эпоха суток) → 11 слотов: предмет, цена в рунах (0 — нет), в серебре (0 — нет). */
    public LocalDate rotationFrom;
    public int[][] rotItem, rotRunes, rotSilver, rotDisc;

    public int rotationDay(long t) {
        return (int) (Math.floorDiv(t, DAY) - rotationFrom.toEpochDay());
    }
}
