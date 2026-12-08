package io.hammerhall.data.net.change;

import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.World;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Заложенное малой долей (спецификация, §3): полные отказы — только в окнах без событий источника; отказ ёмкости
 * «Кременъ» 11.11.2026; истёкший сертификат; правка DNS; тихий отказ; закрыт рано и открыт снова; дыра в журнале;
 * точка без связи; часы узла; узел пропал из сбора и узел упал; перебор паролей, скрейпер, перебор SSH, DDoS; утечка
 * памяти; база, у которой кончится диск. Узлы заложенного — из парка {@code small}: следы есть во всех профилях.
 */
final class Planted {
    private Planted() {
    }

    static void add(Planner p, Plan plan, World w, RandomStreams rs, int n0) {
        RandomStreams.Stream st = rs.stream("change.planted");
        Clock clock = w.clock;
        NetInputs.Loaded in = w.in;
        int n = n0;
        boolean[] small = Fleet.select(w.hosts, Profile.SMALL, clock, rs);

        // полные отказы: кино — два окна без начал просмотров ≥ 25 мин, банк — самое длинное окно без входов, магазин —
        // самое длинное окно без заказов, оплат и сессий
        List<long[]> mg = gaps(in.viewStart, in.views, 25 * 60, clock);
        mg.sort((a, b) -> Long.compare(b[1] - b[0], a[1] - a[0]));
        List<long[]> movie = new ArrayList<>();
        for (long[] g : mg) {
            if (movie.size() == 3) break;
            boolean far = true;
            for (long[] m : movie) far &= Math.abs(m[0] - g[0]) > 120 * 86_400L;
            if (far) movie.add(g);
        }
        for (long[] g : movie) {
            Rng r = st.at(1, g[0]);
            n = outage(p, plan, ++n, Catalog.SVARTALFHEIM, g, r, new String[]{"svart-api-gateway", "svart-playback",
                    "svart-web", "svart-catalog"}, "network", "API «Свартальвхейма» недоступно: потерян канал ЦОДа");
        }
        List<long[]> bg = gaps(in.loginAt, in.logins, 8 * 60, clock);
        bg.sort((a, b) -> Long.compare(b[1] - b[0], a[1] - a[0]));
        if (!bg.isEmpty()) {
            n = outage(p, plan, ++n, Catalog.DRAUPNIR, bg.getFirst(), st.at(2), new String[]{"draupnir-api-gateway",
                    "draupnir-auth", "draupnir-web"}, "config", "Онлайн-банк «Драупнира» недоступен после правки балансировщика");
        }
        long[] sg = storeGap(in, clock);
        if (sg != null && sg[1] - sg[0] >= 4 * 60) {
            n = outage(p, plan, ++n, Catalog.KREMEN, sg, st.at(3), new String[]{"kremen-api-gateway", "kremen-web",
                    "kremen-orders", "kremen-payments"}, "database", "«Кременъ» недоступен: переключение основной базы");
        }

        // 11.11.2026 — пик и отказ ёмкости «Кременъ»
        LocalDate d1111 = LocalDate.of(2026, 11, 11);
        long day0 = Clock.epoch(d1111.atStartOfDay());
        int bestH = clock.hour(day0);
        for (int h = clock.hour(day0); h < clock.hour(day0) + 24; h++) {
            if (plan.load.of(Catalog.KREMEN, h) > plan.load.of(Catalog.KREMEN, bestH)) bestH = h;
        }
        if (day0 > clock.from && day0 < clock.now) {
            Rng r = st.at(4);
            long start = clock.hourStart(bestH) - 1800 + r.nextInt(900);
            long mit = start + 5400 + r.nextInt(1800);
            List<Plan.Impact> imp = List.of(
                    new Plan.Impact(Catalog.service("kremen-api-gateway").id(), "degraded", 0.05, 3.2, 0.14),
                    new Plan.Impact(Catalog.service("kremen-orders").id(), "degraded", 0.09, 3.6, 0.10),
                    new Plan.Impact(Catalog.service("kremen-cart").id(), "degraded", 0.06, 2.8, 0.08),
                    new Plan.Impact(Catalog.service("kremen-payments").id(), "degraded", 0.05, 2.5, 0.05),
                    new Plan.Impact(Catalog.service("kremen-catalog").id(), "slow", 0.02, 2.4, 0.06));
            plan.faults.add(new Plan.Fault(++n, 2, Catalog.KREMEN, Catalog.service("kremen-api-gateway").id(), start, mit,
                    mit + 3600, "capacity", null, null, imp, "auto", "«Кременъ» не справляется с распродажей 11.11: 429 и 503",
                    Plan.CAPACITY_1111));
        }

        // истёкший сертификат: SEV2 ровно в момент истечения, до выпуска замены
        long exp = Rules.plantedExpiry(w.certs);
        long renewed = 0;
        for (Rules.Cert c : w.certs) {
            if (c.name().equals(Rules.PLANTED_EXPIRED) && c.issued() > exp && (renewed == 0 || c.issued() < renewed)) renewed = c.issued();
        }
        int img = Catalog.service("kremen-images").id();
        plan.faults.add(new Plan.Fault(++n, 2, Catalog.KREMEN, img, exp, renewed + 180, renewed + 3600, "certificate", null,
                null, List.of(new Plan.Impact(img, "down", 0, 1, 0)), "auto",
                "Картинки «Кременъ» не грузятся: истёк сертификат " + Rules.PLANTED_EXPIRED, Plan.CERT));
        plan.certOutage = new long[]{img, exp, renewed + 180};

        // правка DNS → всплеск NXDOMAIN и 5xx
        for (Plan.Change c : plan.changes) {
            if (c.kind().equals("dns") && "done".equals(c.status()) && c.summary().startsWith("Update CNAME for api.svartalfheim")
                    && c.started() > Clock.utc(LocalDate.of(2026, 5, 1))) {
                Rng r = st.at(5);
                long start = c.finished() + 60 + r.nextInt(120);
                int gw = Catalog.service("svart-api-gateway").id();
                plan.faults.add(new Plan.Fault(++n, 3, Catalog.SVARTALFHEIM, gw, start, start + 1500 + r.nextInt(600),
                        start + 4200, "dns", null, c.id(), List.of(new Plan.Impact(gw, "degraded", 0.28, 1.4, 0),
                        new Plan.Impact(Catalog.service("svart-web").id(), "degraded", 0.15, 1.2, 0)), "auto",
                        "NXDOMAIN у части резолверов после правки CNAME api.svartalfheim.example", Plan.DNS));
                plan.dnsChange = c.id();
                break;
            }
        }

        // тихий отказ: неверные скидки, 200 OK — ряды молчат, нашли клиенты
        {
            Rng r = st.at(6);
            long start = Clock.epoch(LocalDateTime.of(2027, 4, 17, 9, 40)) + r.nextInt(1800);
            int promo = Catalog.service("kremen-promo").id();
            plan.faults.add(new Plan.Fault(++n, 3, Catalog.KREMEN, promo, start, start + 6 * 3600 + r.nextInt(3600),
                    start + 8 * 3600, "config", null, null, List.of(new Plan.Impact(promo, "degraded", 0, 1, 0)), "customer",
                    "Скидки «Кременъ» считаются неверно — жалобы покупателей", Plan.SILENT));
        }

        // дыра в журнале: конвейер журналов лежал ≈ 40 мин
        {
            Rng r = st.at(7);
            long start = Clock.epoch(LocalDateTime.of(2027, 2, 10, 14, 5)) + r.nextInt(600);
            plan.logHoleFrom = start;
            plan.logHoleTo = start + 2400;
            int lp = Catalog.service("logs-pipeline").id();
            plan.faults.add(new Plan.Fault(++n, 3, Catalog.HVERGELMIR, lp, start, start + 2400, start + 5400, "dependency",
                    null, null, List.of(new Plan.Impact(lp, "down", 0.7, 2, 0)), "auto",
                    "Конвейер журналов не принимает строки: очередь переполнена", Plan.LOG_HOLE));
        }

        // точка без связи 3–6 ч: строки приходят пачкой, при повторной отправке — дубли
        {
            Rng r = st.at(8);
            Places.Site pop = w.pops.get(6 + r.nextInt(6));
            long start = Clock.epoch(LocalDateTime.of(2027, 6, 3, 22, 10)) + r.nextInt(1800);
            long end = start + 3 * 3600 + r.nextInt(3 * 3600);
            plan.siteEvents.add(new Plan.SiteEvent(pop.id(), "dark", start, end, 0));
            int cdn = Catalog.service("cdn-edge").id();
            plan.faults.add(new Plan.Fault(++n, 3, Catalog.HVERGELMIR, cdn, start, end, end + 1800, "network", null, null,
                    List.of(new Plan.Impact(cdn, "degraded", 0.01, 1.3, 0)), "auto",
                    "Точка " + pop.code() + " без связи с ЦОДом: отдаёт из кэша, журналы копятся", Plan.POP_DARK));
            plan.darkSite = pop.id();
        }

        // часы узла убежали на минуты; узел пропал из сбора, а другой упал по-настоящему
        int k8sLed = pickHost(w, small, "LED1", "k8s"), k8sSvo1 = pickHost(w, small, "SVO1", "k8s"),
                k8sSvo2 = pickHost(w, small, "SVO2", "k8s");
        {
            Rng r = st.at(9);
            long start = Clock.epoch(LocalDateTime.of(2027, 8, 20, 3, 0)) + r.nextInt(3600);
            plan.hostEvents.add(new Plan.HostEvent(k8sLed, "ntp", start, start + 2 * 86_400 + r.nextInt(43_200), 180 + r.nextInt(240)));
            long gap = Clock.epoch(LocalDateTime.of(2027, 8, 25, 13, 20)) + r.nextInt(1800);
            plan.hostEvents.add(new Plan.HostEvent(k8sSvo1, "gap", gap, gap + 2 * 3600 + r.nextInt(3600), 0));
            long crash = gap + 86_400 + r.nextInt(7200);
            plan.hostEvents.add(new Plan.HostEvent(k8sSvo2, "crash", crash, crash + 2 * 3600 + r.nextInt(3600), 0));
            int mon = Catalog.service("metrics-store").id();
            plan.faults.add(new Plan.Fault(++n, 4, Catalog.HVERGELMIR, mon, gap + 300, gap + 2 * 3600, gap + 3 * 3600, "unknown",
                    null, null, List.of(new Plan.Impact(mon, "degraded", 0, 1, 0)), "auto",
                    "Узел " + w.host(k8sSvo1).name() + " пропал из сбора метрик", 0));
            int k8s = Catalog.service("k8s-control").id();
            plan.faults.add(new Plan.Fault(++n, 3, Catalog.HVERGELMIR, k8s, crash, crash + 1800, crash + 3 * 3600, "hardware",
                    null, null, List.of(new Plan.Impact(k8s, "degraded", 0.02, 1.2, 0)), "auto",
                    "Узел " + w.host(k8sSvo2).name() + " не отвечает: отказ блока питания", Plan.HOST_CRASH));
        }
        plan.diskHost = pickHost(w, small, "SVO1", "db");

        // перебор паролей «Драупнира»: волны с немногих адресов по многим учёткам
        int auth = Catalog.service("draupnir-auth").id();
        for (int i = 0; i < 4; i++) {
            Rng r = st.at(10, i);
            long start = clock.from + 86_400L * (60 + 150 * i + r.nextInt(100)) + 3600L * (19 + r.nextInt(6));
            long end = start + 3600 + r.nextInt(5400);
            if (end >= clock.now) continue;
            int fault = 0;
            if (i % 2 == 1) {
                fault = ++n;
                plan.faults.add(new Plan.Fault(fault, 3, Catalog.DRAUPNIR, auth, start + 600, end, end + 1800, "attack", null,
                        null, List.of(new Plan.Impact(auth, "slow", 0.002, 1.6, 0)), "auto",
                        "Перебор паролей онлайн-банка с немногих адресов", Plan.BRUTE));
            }
            plan.attacks.add(new Plan.Attack(i + 1, "brute_force", start, end, 6 + r.nextInt(14), 15_000 + r.nextInt(25_000),
                    0.9 + 0.07 * r.nextDouble(), fault));
        }
        // скрейпер каталога «Кременъ» — высокий темп с одного оператора
        for (int i = 0; i < 3; i++) {
            Rng r = st.at(11, i);
            long start = clock.from + 86_400L * (100 + 190 * i + r.nextInt(80)) + 3600L * r.nextInt(24);
            long end = start + 3 * 3600 + r.nextInt(2 * 3600);
            if (end >= clock.now) continue;
            plan.attacks.add(new Plan.Attack(10 + i, "scraper", start, end, 2 + r.nextInt(3),
                    (long) ((end - start) * (6 + 6 * r.nextDouble())), 0.0, 0));
        }
        // перебор SSH на бастион — только в syslog
        for (int i = 0; i < 6; i++) {
            Rng r = st.at(12, i);
            long start = clock.from + 86_400L * (20 + 110 * i + r.nextInt(90)) + r.nextInt(86_400);
            if (start + 7200 >= clock.now) continue;
            plan.attacks.add(new Plan.Attack(20 + i, "ssh", start, start + 1800 + r.nextInt(5400), 1 + r.nextInt(3),
                    800 + r.nextInt(3000), 1.0, 0));
        }
        // DDoS на API кино: отбито защитой
        for (int i = 0; i < 2; i++) {
            Rng r = st.at(13, i);
            long start = clock.from + 86_400L * (250 + 300 * i + r.nextInt(60)) + 3600L * (18 + r.nextInt(5));
            long end = start + 1800 + r.nextInt(2400);
            if (end >= clock.now) continue;
            int gw = Catalog.service("svart-api-gateway").id();
            int fault = ++n;
            plan.faults.add(new Plan.Fault(fault, 3, Catalog.SVARTALFHEIM, gw, start, end, end + 1800, "ddos", null, null,
                    List.of(new Plan.Impact(gw, "slow", 0.01, 2.2, 0), new Plan.Impact(Catalog.service("edge-waf").id(), "slow",
                            0.0, 1.8, 0)), "auto", "Волна запросов на API кино с тысяч адресов: отбито защитой", Plan.DDOS));
            plan.attacks.add(new Plan.Attack(30 + i, "ddos", start, end, 400 + r.nextInt(600), 120_000 + r.nextInt(120_000),
                    0.995, fault));
        }

        // утечка памяти: отказ — со второй-третьей серии перезапусков до выкатки-исправления
        if (plan.leakDeploy != 0) {
            Plan.Deploy d = plan.deploy(plan.leakDeploy), fix = plan.deploy(plan.leakFix);
            long start = d.finished() + 86_400L + 7200;
            plan.faults.add(new Plan.Fault(++n, 3, Catalog.KREMEN, d.service(), start, fix.finished(), fix.finished() + 3600,
                    "memory_leak", d.id(), null, List.of(new Plan.Impact(d.service(), "degraded", 0.004, 1.15, 0)), "auto",
                    "Утечка памяти в " + Catalog.SERVICES.get(d.service() - 1).code() + " " + d.version() + ": OOMKilled", Plan.LEAK));
        }

        // закрыт раньше восстановления и открыт снова — у самого длинного SEV3 от выкатки во второй половине окна
        Plan.Fault best = null;
        for (Plan.Fault f : plan.faults) {
            if (f.severity() == 3 && f.deploy() != null && f.flags() == 0 && f.start() > clock.from + 300 * 86_400L
                    && (best == null || f.mitigated() - f.start() > best.mitigated() - best.start())) best = f;
        }
        if (best != null) {
            plan.faults.set(plan.faults.indexOf(best), new Plan.Fault(best.no(), best.severity(), best.tenant(), best.service(),
                    best.start(), best.mitigated(), best.resolved(), best.cause(), best.deploy(), best.change(), best.impacts(),
                    best.detect(), best.title(), best.flags() | Plan.REOPENED));
        }
    }

    static int outage(Planner p, Plan plan, int no, int tenant, long[] g, Rng r, String[] services, String cause, String title) {
        long start = g[0] + 90 + r.nextInt(60), end = g[1] - 90 - r.nextInt(60);
        List<Plan.Impact> imp = new ArrayList<>();
        for (String s : services) imp.add(new Plan.Impact(Catalog.service(s).id(), "down", 1.0, 1.0, 0));
        plan.faults.add(new Plan.Fault(no, 1, tenant, imp.getFirst().service(), start, end, end + 2400 + r.nextInt(3600),
                cause, null, null, imp, "auto", title, Plan.FULL_OUTAGE));
        plan.outages.add(new long[]{tenant, start, end});
        return no;
    }

    /** Окна без событий не короче {@code min} секунд внутри фактов (времена — по возрастанию). */
    static List<long[]> gaps(int[] times, int n, int min, Clock clock) {
        List<long[]> out = new ArrayList<>();
        for (int i = 1; i < n; i++) {
            long a = times[i - 1], b = times[i];
            if (b - a >= min && a > clock.from + 86_400L && b < clock.now - 86_400L) out.add(new long[]{a + 1, b});
        }
        return out;
    }

    /** Самое длинное окно магазина без заказов, оплат и открытых сессий. */
    static long[] storeGap(NetInputs.Loaded in, Clock clock) {
        int i = 0, j = 0, k = 0;
        long busyTo = Long.MIN_VALUE;
        long[] best = null;
        while (i < in.sessions || j < in.orders || k < in.payments) {
            long si = i < in.sessions ? in.sesStart[i] : Long.MAX_VALUE;
            long oj = j < in.orders ? in.ordAt[j] : Long.MAX_VALUE;
            long pk = k < in.payments ? in.payAt[k] : Long.MAX_VALUE;
            long t, e;
            if (si <= oj && si <= pk) {
                t = si;
                e = in.sesEnd[i];
                i++;
            } else if (oj <= pk) {
                t = oj;
                e = oj;
                j++;
            } else {
                t = pk;
                e = pk;
                k++;
            }
            if (busyTo != Long.MIN_VALUE && t - busyTo > 0 && busyTo > clock.from + 7 * 86_400L && t < clock.now - 86_400L
                    && (best == null || t - busyTo > best[1] - best[0])) best = new long[]{busyTo + 1, t};
            busyTo = Math.max(busyTo, e);
        }
        return best;
    }

    static int pickHost(World w, boolean[] small, String site, String role) {
        int s = w.site(site).id();
        for (Fleet.Host h : w.hosts) if (small[h.id()] && h.site() == s && h.role().equals(role)) return h.id();
        throw new IllegalStateException("нет узла " + role + " на " + site + " в парке small");
    }
}
