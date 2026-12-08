package io.hammerhall.data.net.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Правила как код: цели SLO, правила тревог (скорость сгорания бюджета двумя окнами, ошибки, задержка, насыщение,
 * узлы, опрос, сертификаты), сертификаты TLS. Пороги — в десятитысячных (точное сравнение в генераторе и в SQL).
 *
 * <p>Заложено (п. 3): одно правило без {@code for} — тревога мигает десятки раз в сутки; правило-вызов без инструкции.
 * Заложено (п. 7): сертификат, продлённый после истечения, и сертификат, истекающий после «сейчас» без плановой замены.
 */
public final class Rules {
    private Rules() {
    }

    public record Slo(int id, int service, String kind, Integer thresholdMs, int objective, int windowDays, String description) {
        /** Бюджет ошибок в десятитысячных: 10 у 99,9 %. */
        public int budget() {
            return 10_000 - objective;
        }
    }

    /**
     * Правило: порог — в десятитысячных ({@code threshold}); окна скорости сгорания — в минутах.
     */
    public record Rule(int id, String name, int team, String scope, Integer service, Integer slo, String hostRole,
                       Integer route, String metric, String op, long threshold, Integer longWin, Integer shortWin, int forS,
                       String severity, String runbook, String expr, long createdAt) {
        public int forMin() {
            return forS / 60;
        }
    }

    public record Cert(int id, String name, int service, String issuer, boolean autoRenew, long issued, long expires,
                       Integer replacedBy) {
    }

    static final String[] SLO_SERVICES = {"kremen-web", "kremen-api-gateway", "kremen-catalog", "kremen-search", "kremen-cart",
            "kremen-orders", "kremen-payments", "kremen-accounts", "svart-web", "svart-api-gateway", "svart-catalog",
            "svart-playback", "svart-license", "draupnir-web", "draupnir-api-gateway", "draupnir-auth", "draupnir-accounts",
            "draupnir-history", "edge-gateway", "cdn-edge"};

    public static List<Slo> slos() {
        List<Slo> out = new ArrayList<>();
        for (String code : SLO_SERVICES) {
            Catalog.Service s = Catalog.service(code);
            int obj = code.contains("payments") || code.contains("auth") || code.contains("orders") || code.startsWith("edge")
                    || code.endsWith("gateway") ? 9995 : code.contains("search") ? 9950 : 9990;
            out.add(new Slo(out.size() + 1, s.id(), "availability", null, obj, 30,
                    "Доля ответов без 5xx за 30 суток — не ниже " + pct(obj)));
            out.add(new Slo(out.size() + 1, s.id(), "latency", s.sloMs(), 9900, 30,
                    "Доля ответов быстрее " + s.sloMs() + " мс за 30 суток — не ниже " + pct(9900)));
        }
        return out;
    }

    static String pct(int v) {
        String s = String.format(Locale.ROOT, "%.2f", v / 100.0).replace('.', ',');
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(",")) s = s.substring(0, s.length() - 1);
        return s + " %";
    }

    /** Тяжёлый вызов без инструкции (заложено) и мигающее правило без for (заложено) — по именам. */
    public static final String PLANTED_NO_RUNBOOK = "throttled:draupnir-auth";
    public static final String PLANTED_NO_FOR = "latency-p99:kremen-recommendations";

    public static List<Rule> rules(List<Slo> slos, Clock clock, RandomStreams rs) {
        RandomStreams.Stream st = rs.stream("world.rules");
        List<Rule> out = new ArrayList<>();
        long created = Clock.utc(LocalDate.of(2025, 3, 3));
        // сервисы: ошибки, задержка, ограничение частоты, экземпляры
        String[] errSvc = {"kremen-static", "kremen-images", "kremen-prices", "kremen-stock", "kremen-promo",
                "kremen-recommendations", "kremen-reviews", "kremen-delivery", "kremen-backoffice", "kremen-callcenter",
                "svart-search", "svart-recommendations", "svart-accounts", "svart-billing", "svart-ratings", "draupnir-cards",
                "draupnir-transfers"};
        for (String code : errSvc) {
            Catalog.Service s = Catalog.service(code);
            add(out, st, "errors:" + code, s.team(), "service", s.id(), null, null, null, "error_ratio", ">", 300, null, null,
                    600, "ticket", created,
                    "sum(errors_5xx{service=\"" + code + "\"}) / sum(requests{service=\"" + code + "\"}) > 0.03");
        }
        String[] p99 = {"kremen-search", "kremen-orders", "kremen-payments", "svart-playback", "draupnir-history", "draupnir-auth"};
        for (String code : p99) {
            Catalog.Service s = Catalog.service(code);
            long thr = 3L * s.sloMs() * 10_000;
            add(out, st, "latency-p99:" + code, s.team(), "service", s.id(), null, null, null, "p99_ms", ">", thr, null, null,
                    900, "ticket", created, "p99_ms{service=\"" + code + "\"} > " + 3 * s.sloMs());
        }
        Catalog.Service rec = Catalog.service("kremen-recommendations");
        add(out, st, PLANTED_NO_FOR, rec.team(), "service", rec.id(), null, null, null, "p99_ms", ">", 630L * 10_000, null,
                null, 0, "ticket", created, "p99_ms{service=\"kremen-recommendations\"} > 630");
        // ключевые сервисы: доля 5xx выше 2 % пять минут — вызов
        for (String code : SLO_SERVICES) {
            Catalog.Service s = Catalog.service(code);
            add(out, st, "errors-page:" + code, s.team(), "service", s.id(), null, null, null, "error_ratio", ">", 150, null, null,
                    300, "page", created,
                    "sum(errors_5xx{service=\"" + code + "\"}) / sum(requests{service=\"" + code + "\"}) > 0.015");
        }
        for (String code : new String[]{"kremen-api-gateway", "svart-api-gateway", "draupnir-auth"}) {
            Catalog.Service s = Catalog.service(code);
            add(out, st, "throttled:" + code, s.team(), "service", s.id(), null, null, null, "throttled_ratio", ">", 100, null,
                    null, 300, "page", created,
                    "sum(throttled{service=\"" + code + "\"}) / sum(requests{service=\"" + code + "\"}) > 0.01");
        }
        for (String code : new String[]{"kremen-orders", "kremen-catalog", "svart-playback", "cdn-edge"}) {
            Catalog.Service s = Catalog.service(code);
            add(out, st, "saturation:" + code, s.team(), "service", s.id(), null, null, null, "instances_ratio", ">", 9500,
                    null, null, 1800, "ticket", created, "instances{service=\"" + code + "\"} / " + s.maxInst() + " > 0.95");
        }
        // SLO: скорость сгорания бюджета двумя окнами — 14,4× за 1 ч и 5 мин, 6× за 6 ч и 30 мин (вызов), 1× за 3 суток и 6 ч (заявка)
        int[][] win = {{60, 5, 144_000}, {360, 30, 60_000}, {4320, 360, 10_000}};
        String[] tag = {"fast", "medium", "slow"};
        for (Slo slo : slos) {
            Catalog.Service s = Catalog.SERVICES.get(slo.service() - 1);
            for (int w = 0; w < 3; w++) {
                String bad = slo.kind().equals("availability") ? "errors_5xx" : "slow";
                String expr = String.format(Locale.ROOT, "burn_rate(%s / requests{service=\"%s\"}, %dm) > %s and burn_rate(%s / "
                                + "requests{service=\"%s\"}, %dm) > %s  # objective %s", bad, s.code(), win[w][0],
                        num(win[w][2]), bad, s.code(), win[w][1], num(win[w][2]), num(slo.objective()));
                add(out, st, "slo-burn-" + tag[w] + ":" + s.code() + ":" + slo.kind(), s.team(), "slo", s.id(), slo.id(), null,
                        null, "burn_rate", ">", win[w][2], win[w][0], win[w][1], w == 0 ? 120 : w == 1 ? 900 : 3600,
                        w < 2 ? "page" : "ticket", created, expr);
            }
        }
        // узлы
        String[] roles = {"k8s", "db", "cache", "storage", "queue", "monitoring", "ingress", "edge"};
        for (String role : roles) {
            int team = teamOfRole(role);
            add(out, st, "cpu-high:" + role, team, "host", null, null, role, null, "cpu", ">", 900_000, null, null, 900,
                    "ticket", created, "cpu{role=\"" + role + "\"} > 90");
            boolean page = role.equals("db") || role.equals("cache");
            add(out, st, "mem-high:" + role, team, "host", null, null, role, null, "mem", ">", 920_000, null, null, 600,
                    page ? "page" : "ticket", created, "mem{role=\"" + role + "\"} > 92");
        }
        for (String role : new String[]{"db", "storage", "monitoring", "queue", "edge"}) {
            add(out, st, "disk-high:" + role, teamOfRole(role), "host", null, null, role, null, "disk", ">", 850_000, null,
                    null, 1800, "ticket", created, "disk{role=\"" + role + "\"} > 85");
        }
        for (String role : new String[]{"db", "storage"}) {
            add(out, st, "disk-full:" + role, teamOfRole(role), "host", null, null, role, null, "disk", ">", 950_000, null,
                    null, 300, "page", created, "disk{role=\"" + role + "\"} > 95");
        }
        for (String role : new String[]{"k8s", "db", "cache", "storage", "queue", "bastion", "monitoring", "ingress", "edge"}) {
            add(out, st, "host-silent:" + role, teamOfRole(role), "host", null, null, role, null, "samples", "<", 10_000,
                    null, null, 300, role.equals("db") || role.equals("ingress") || role.equals("k8s") || role.equals("cache")
                            ? "page" : "ticket", created,
                    "count_over_time(up{role=\"" + role + "\"}[1m]) < 1");
        }
        // внешний опрос
        for (Catalog.Route r : Catalog.ROUTES) {
            if (!r.kind().equals("probe")) continue;
            Catalog.Service s = Catalog.SERVICES.get(r.service() - 1);
            add(out, st, "probe:" + r.host(), s.team(), "probe", s.id(), null, null, r.id(), "probe_failed", ">", 0, null, null,
                    180, "page", created, "probe_failed{target=\"https://" + r.host() + r.path() + "\"} > 0");
        }
        // сертификаты
        add(out, st, "cert-expiring", 7, "certificate", null, null, null, null, "cert_days_left", "<", 140_000, null, null, 0,
                "ticket", created, "cert_expiry_days < 14");
        add(out, st, "cert-expiry-imminent", 7, "certificate", null, null, null, null, "cert_days_left", "<", 20_000, null,
                null, 0, "page", created, "cert_expiry_days < 2");
        return out;
    }

    static String num(long v) {
        String s = String.format(Locale.ROOT, "%.4f", v / 10_000.0);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    static int teamOfRole(String role) {
        return switch (role) {
            case "k8s" -> 10;
            case "db", "cache", "storage", "queue" -> 11;
            case "monitoring" -> 12;
            case "ingress", "edge" -> 7;
            case "bastion" -> 14;
            default -> 10;
        };
    }

    private static void add(List<Rule> out, RandomStreams.Stream st, String name, int team, String scope, Integer service,
                            Integer slo, String role, Integer route, String metric, String op, long thr, Integer lw, Integer sw,
                            int forS, String severity, long created, String expr) {
        Rng g = st.at(name);
        // инструкции нет у малой доли правил (заявки) и у одного вызова (заложено)
        boolean noRunbook = name.equals(PLANTED_NO_RUNBOOK) || (severity.equals("ticket") && g.nextDouble() < 0.07);
        String runbook = noRunbook ? null : "https://runbooks.hvergelmir.example/" + name.replace(':', '/');
        out.add(new Rule(out.size() + 1, name, team, scope, service, slo, role, route, metric, op, thr, lw, sw, forS, severity,
                runbook, expr + (forS > 0 ? "  for " + forS / 60 + "m" : ""), created + 86_400L * g.nextInt(120)));
    }

    // ---------------------------------------------------------------- сертификаты

    /** Сертификат истёк — заложено (п. 7): имя и момент истечения. */
    public static final String PLANTED_EXPIRED = "img.kremen.example";
    public static final String PLANTED_NO_RENEWAL = "callcenter.kremen.example";

    public static List<Cert> certs(Clock clock, RandomStreams rs) {
        RandomStreams.Stream st = rs.stream("world.certs");
        record D(String name, String service, String issuer, boolean auto, int days) {
        }
        List<D> domains = List.of(
                new D("kremen.example", "kremen-web", "public-ca", true, 90),
                new D("api.kremen.example", "kremen-api-gateway", "public-ca", true, 90),
                new D("static.kremen.example", "kremen-static", "public-ca", true, 90),
                new D("svartalfheim.example", "svart-web", "public-ca", true, 90),
                new D("api.svartalfheim.example", "svart-api-gateway", "public-ca", true, 90),
                new D("video.svartalfheim.example", "cdn-edge", "public-ca", true, 90),
                new D("status.hvergelmir.example", "edge-gateway", "public-ca", true, 90),
                new D("*.svc.hvergelmir.example", "k8s-control", "internal-ca", true, 90),
                new D("draupnir.example", "draupnir-web", "public-ca", false, 365),
                new D("api.draupnir.example", "draupnir-api-gateway", "public-ca", false, 365),
                new D(PLANTED_EXPIRED, "kremen-images", "public-ca", false, 365),
                new D("backoffice.kremen.example", "kremen-backoffice", "internal-ca", false, 365),
                new D(PLANTED_NO_RENEWAL, "kremen-callcenter", "internal-ca", false, 365),
                new D("bastion.hvergelmir.example", "bastion", "internal-ca", false, 365));
        record C(String name, int service, String issuer, boolean auto, long issued, long expires, int chain) {
        }
        List<C> all = new ArrayList<>();
        int chain = 0;
        for (D d : domains) {
            chain++;
            Rng g = st.at(d.name());
            int svc = Catalog.service(d.service()).id();
            long issued;
            if (d.auto()) {
                issued = clock.from - 86_400L * (1 + g.nextInt(59)) - g.nextInt(86_400);
                while (issued <= clock.now) {
                    all.add(new C(d.name(), svc, d.issuer(), true, issued, issued + 86_400L * d.days(), chain));
                    issued += 86_400L * 60 + g.nextInt(7_200);
                }
            } else {
                issued = clock.from - 86_400L * (40 + g.nextInt(300));
                while (issued <= clock.now) {
                    long expires = issued + 86_400L * d.days();
                    all.add(new C(d.name(), svc, d.issuer(), false, issued, expires, chain));
                    if (d.name().equals(PLANTED_EXPIRED) && expires > clock.from + 120 * 86_400L && expires < clock.now) {
                        // заложено: продлить забыли — новый выпущен через полтора часа после истечения
                        issued = expires + 5_400 + g.nextInt(1_200);
                    } else {
                        issued = expires - 86_400L * (9 + g.nextInt(20)) - g.nextInt(30_000);
                    }
                }
            }
        }
        all.sort((a, b) -> a.issued() != b.issued() ? Long.compare(a.issued(), b.issued()) : a.name().compareTo(b.name()));
        List<Cert> out = new ArrayList<>();
        for (C c : all) out.add(new Cert(out.size() + 1, c.name(), c.service(), c.issuer(), c.auto(), c.issued(), c.expires(), null));
        // кем заменён — следующий в цепочке того же имени
        for (int i = 0; i < out.size(); i++) {
            Cert a = out.get(i);
            for (int j = i + 1; j < out.size(); j++) {
                if (out.get(j).name().equals(a.name())) {
                    out.set(i, new Cert(a.id(), a.name(), a.service(), a.issuer(), a.autoRenew(), a.issued(), a.expires(),
                            out.get(j).id()));
                    break;
                }
            }
        }
        return out;
    }

    /** Момент истечения заложенного сертификата (SEV2 ровно в этот момент). */
    public static long plantedExpiry(List<Cert> certs) {
        for (Cert c : certs) {
            if (c.name().equals(PLANTED_EXPIRED) && c.replacedBy() != null) {
                Cert n = certs.get(c.replacedBy() - 1);
                if (n.issued() > c.expires()) return c.expires();
            }
        }
        throw new IllegalStateException("нет заложенного истёкшего сертификата");
    }

    /** Понедельник 10:00 по Москве (для подписей). */
    static long mondayTen(LocalDate d) {
        return Clock.epoch(LocalDateTime.of(d, LocalTime.of(10, 0)));
    }
}
