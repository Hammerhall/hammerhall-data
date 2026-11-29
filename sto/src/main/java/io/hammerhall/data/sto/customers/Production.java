package io.hammerhall.data.sto.customers;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.RuCalendar;
import io.hammerhall.data.core.world.Productions;
import io.hammerhall.data.sto.geo.Geo;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Закупки клиента {@link Productions#COMPANY} — производящей компании кинотеатра «Свартальвхейм»: по общему плану съёмок
 * ({@link Productions#plan()}) перед каждым выездом — 2–5 заказов за 3–12 дней до начала блока с доставкой курьером на
 * площадку в городе съёмок (адрес «работа», заводится перед первым заказом туда), перед первым павильонным блоком
 * проекта — 1–2 заказа в офис в Москве. Что в заказе — карты памяти, внешние накопители, аккумуляторы, ноутбуки и прочая
 * малая техника ({@link #ITEMS}); кинокамеры и свет берут в аренду, в магазине их нет. Заказы — рабочие дни, 10–18 ч
 * по Москве; в выпуск — только те, что в окне. Дальше заказ живёт обычной симуляцией: может опоздать или отмениться.
 */
public final class Production {
    /** Регистрация компании в магазине (Москва). */
    static final LocalDate REGISTERED = LocalDate.of(2024, 3, 12);
    static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    /** Что берут на съёмки: вид товара, штук от … до, вероятность строки. */
    public record Item(String kind, int min, int max, double p) {
    }

    public static final List<Item> ITEMS = List.of(
            new Item("memory_card", 6, 20, 0.9), new Item("ext_ssd", 2, 8, 0.75), new Item("ext_hdd", 2, 6, 0.45),
            new Item("camera_battery", 6, 16, 0.65), new Item("powerbank", 4, 12, 0.6), new Item("laptop", 1, 3, 0.3),
            new Item("action_cam", 1, 3, 0.3), new Item("tripod", 1, 4, 0.3), new Item("microphone", 2, 6, 0.3),
            new Item("flashlight", 4, 10, 0.3), new Item("camera_bag", 1, 3, 0.2));

    /** Площадка доставки: блок плана (или офис — {@code block == null}), город магазина, адрес заводится в {@code at}. */
    public record Site(Productions.Block block, int city, long at) {
    }

    /** Заказ по плану: момент (UTC), площадка, ключ случайности. */
    public record Planned(long t, Site site, long key) {
    }

    final long registeredAt;
    final int moscow;
    /** Площадки по моменту адреса: первая — офис в Москве, дальше — выезды с заказами в окне. */
    public final List<Site> sites;
    /** Заказы по моменту. */
    public final List<Planned> orders;

    private Production(long registeredAt, int moscow, List<Site> sites, List<Planned> orders) {
        this.registeredAt = registeredAt;
        this.moscow = moscow;
        this.sites = sites;
        this.orders = orders;
    }

    /** План закупок на окно магазина {@code [winStart, winEnd)}. */
    static Production plan(Geo geo, RuCalendar cal, RandomStreams.Stream st, long winStart, long winEnd) {
        int moscow = geo.cityByName("Moscow").id();
        long reg = REGISTERED.atTime(11, 20).atZone(MSK).toEpochSecond();
        List<Site> sites = new ArrayList<>();
        sites.add(new Site(null, moscow, reg + 86_400L + 3_600L * 2));
        List<Planned> orders = new ArrayList<>();
        for (Productions.Project p : Productions.plan()) {
            boolean firstPavilion = true;
            for (Productions.Block b : p.blocks()) {
                if (b.pavilion() && !firstPavilion) continue;
                Rng r = st.at(p.id(), b.no());
                int n = b.pavilion() ? r.between(1, 2) : r.between(2, 5);
                List<Integer> before = new ArrayList<>();
                while (before.size() < n) {
                    int k = r.between(3, b.pavilion() ? 10 : 12);
                    if (!before.contains(k)) before.add(k);
                }
                Collections.sort(before, Collections.reverseOrder());
                List<Long> at = new ArrayList<>();
                for (int k : before) {
                    LocalDate d = b.from().minusDays(k);
                    while (!cal.isWorking(d)) d = d.minusDays(1);
                    long t = d.atTime(10, 0).atZone(MSK).toEpochSecond() + r.nextInt(8 * 3600);
                    if (t >= winStart && t < winEnd && (at.isEmpty() || t > at.getLast())) at.add(t);
                }
                if (b.pavilion()) firstPavilion = false;
                if (at.isEmpty()) continue;
                Site site = sites.getFirst();
                if (!b.pavilion()) {
                    site = new Site(b, cityByAirport(geo, b.city().airport()), at.getFirst() - 600 - r.nextInt(5400));
                    sites.add(site);
                }
                for (int i = 0; i < at.size(); i++) orders.add(new Planned(at.get(i), site, p.id() * 1000L + b.no() * 10L + i));
            }
        }
        orders.sort((a, b) -> Long.compare(a.t(), b.t()));
        sites.sort((a, b) -> Long.compare(a.at(), b.at()));
        return new Production(reg, moscow, List.copyOf(sites), List.copyOf(orders));
    }

    /** Заказы суток (UTC). */
    public List<Planned> on(LocalDate day) {
        long a = day.atStartOfDay(ZoneOffset.UTC).toEpochSecond(), b = a + 86_400;
        List<Planned> out = new ArrayList<>();
        for (Planned o : orders) if (o.t() >= a && o.t() < b) out.add(o);
        return out;
    }

    /** Город магазина у аэропорта (самый крупный из городов с этим аэропортом). */
    static int cityByAirport(Geo geo, String airport) {
        Geo.City best = null;
        for (Geo.City c : geo.cities()) {
            if (airport.equals(c.airportCode()) && (best == null || c.population() > best.population())) best = c;
        }
        if (best == null) throw new IllegalStateException("нет города магазина у аэропорта " + airport);
        return best.id();
    }
}
