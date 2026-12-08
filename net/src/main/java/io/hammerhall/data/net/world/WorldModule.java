package io.hammerhall.data.net.world;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Модуль {@code world}: справочники мира и правила — клиенты провайдера, команды, инженеры, площадки, операторы,
 * геобаза, узлы профиля, сервисы, граф вызовов, маршруты, SLO, правила тревог, сертификаты, дежурства.
 */
public final class WorldModule implements Module {
    public static final List<String> TABLES = List.of("tenants", "teams", "engineers", "sites", "isps", "subnets", "hosts",
            "services", "service_deps", "routes", "slos", "alert_rules", "certificates", "oncall_shifts");

    @Override
    public String name() {
        return "world";
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        NetInputs.Loaded in = NetInputs.load(ctx.config());
        Clock clock = new Clock(ctx.period(), ctx.profile());
        World w = new World(in, clock, ctx.profile(), ctx.streams());
        ctx.put(World.KEY, w);

        TableSink t = ctx.sink("tenants");
        for (Catalog.Tenant x : Catalog.TENANTS) t.add(x.id(), x.code(), x.name(), x.kind(), x.domain(), x.dataset(), x.since());
        ctx.close("tenants");
        TableSink tm = ctx.sink("teams");
        for (Catalog.Team x : Catalog.TEAMS) tm.add(x.id(), x.code(), x.name(), x.tenant(), x.kind(), (short) x.ackTargetMin());
        ctx.close("teams");
        TableSink en = ctx.sink("engineers");
        for (Staff.Engineer e : w.engineers) en.add(e.id(), e.team(), e.name(), e.role(), e.joined(), e.left());
        ctx.close("engineers");
        TableSink si = ctx.sink("sites");
        for (Places.Site s : w.sites) {
            si.add(s.id(), s.code(), s.kind(), s.cityId(), s.airport(), s.country(), s.serves(), s.opened(), s.closed(),
                    s.uplink(), s.capacityGbps(), s.publicPrefix(), s.internalPrefix());
        }
        ctx.close("sites");
        TableSink is = ctx.sink("isps");
        for (Addresses.Isp x : w.addresses.isps) is.add(x.id(), x.asn(), x.name(), x.country(), x.kind());
        ctx.close("isps");
        TableSink sn = ctx.sink("subnets");
        for (Addresses.Subnet s : w.addresses.subnets) {
            sn.add(s.id(), s.cidr(), (short) s.family(), s.start(), s.end(), s.parent(), s.isp(), s.city(), s.country(),
                    s.validFrom(), s.validTo());
        }
        ctx.close("subnets");
        TableSink h = ctx.sink("hosts");
        for (Fleet.Host x : w.hosts) {
            h.add(x.id(), x.site(), x.name(), x.role(), (short) x.cores(), x.memoryGb(), x.diskGb(), x.ip(), x.rack(),
                    x.commissioned(), x.decommissioned());
        }
        ctx.close("hosts");
        TableSink sv = ctx.sink("services");
        for (Catalog.Service s : Catalog.SERVICES) {
            sv.add(s.id(), s.code(), s.tenant(), s.team(), (short) s.tier(), s.kind(), s.host(), (short) s.minInst(),
                    (short) s.maxInst(), s.sloMs());
        }
        ctx.close("services");
        TableSink d = ctx.sink("service_deps");
        for (Catalog.Dep x : Catalog.DEPS) d.add(x.caller(), x.callee(), x.mode(), x.critical());
        ctx.close("service_deps");
        TableSink r = ctx.sink("routes");
        for (Catalog.Route x : Catalog.ROUTES) {
            r.add(x.id(), x.service(), x.host(), x.method(), x.path(), x.refKind(), x.kind(), x.sampled(), x.baseMs());
        }
        ctx.close("routes");
        TableSink so = ctx.sink("slos");
        for (Rules.Slo x : w.slos) {
            so.add(x.id(), x.service(), x.kind(), x.thresholdMs(), BigDecimal.valueOf(x.objective(), 4), (short) x.windowDays(),
                    x.description());
        }
        ctx.close("slos");
        TableSink ar = ctx.sink("alert_rules");
        for (Rules.Rule x : w.rules) {
            ar.add(x.id(), x.name(), x.team(), x.scope(), x.service(), x.slo(), x.hostRole(), x.route(), x.metric(), x.op(),
                    BigDecimal.valueOf(x.threshold(), 4), x.longWin(), x.shortWin(), x.forS(), x.severity(), x.runbook(),
                    x.expr(), x.createdAt());
        }
        ctx.close("alert_rules");
        TableSink ce = ctx.sink("certificates");
        for (Rules.Cert x : w.certs) {
            ce.add(x.id(), x.name(), x.service(), x.issuer(), x.autoRenew(), x.issued(), x.expires(), x.replacedBy());
        }
        ctx.close("certificates");
        TableSink os = ctx.sink("oncall_shifts");
        for (Staff.Shift x : w.shifts) os.add(x.id(), x.team(), x.engineer(), x.role(), x.starts(), x.ends());
        ctx.close("oncall_shifts");
        ctx.log("мир: площадок " + w.sites.size() + " (точек CDN " + w.pops.size() + "), узлов " + w.hosts.size()
                + " (рядов и журналов в профиле — " + count(w.hostIncluded) + "), префиксов " + w.addresses.subnets.size() + ", инженеров " + w.engineers.size()
                + ", правил " + w.rules.size() + ", сертификатов " + w.certs.size());
        for (Map.Entry<Integer, Long> e : w.addresses.staleMoves.entrySet()) {
            ctx.planted().add("geo.stale", e.getKey());
        }
    }

    static int count(boolean[] b) {
        int n = 0;
        for (boolean x : b) if (x) n++;
        return n;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        // дежурства: у команды и роли смены без пересечений и дыр, и покрывают окно
        List<String> bad = new ArrayList<>();
        Map<String, Long> lastEnd = new HashMap<>();
        for (Staff.Shift s : w.shifts) {
            String k = s.team() + "/" + s.role();
            Long prev = lastEnd.get(k);
            if (prev != null && prev != s.starts()) bad.add(k + ": смена " + s.id() + " начинается не там, где кончилась прежняя");
            lastEnd.put(k, s.ends());
            Staff.Engineer e = w.engineers.get(s.engineer() - 1);
            if (e.team() != s.team()) bad.add("смена " + s.id() + ": дежурный из другой команды");
            if (!e.activeOn(Clock.mskDate(s.starts()))) bad.add("смена " + s.id() + ": дежурный не работает");
        }
        for (Map.Entry<String, Long> e : lastEnd.entrySet()) if (e.getValue() < w.clock.end) bad.add(e.getKey() + ": смены кончились до конца окна");
        report.expectNone("дежурства: без пересечений и дыр, дежурный — из команды и работает", bad,
                w.shifts.size() + " смен");
        // адреса: префиксы вложены верно, числа — по CIDR, всё — в разрешённых сетях
        List<String> addr = new ArrayList<>();
        Map<Integer, Addresses.Subnet> byId = new HashMap<>();
        for (Addresses.Subnet s : w.addresses.subnets) byId.put(s.id(), s);
        for (Addresses.Subnet s : w.addresses.subnets) {
            String[] p = s.cidr().split("/");
            int len = Integer.parseInt(p[1]);
            if (s.family() == 4) {
                long st = Ip.parse4(p[0]);
                long size = 1L << (32 - len);
                if (st % size != 0 || s.start() != st || s.end() != st + size - 1) addr.add(s.cidr() + ": числа не по CIDR");
                if (!Allowed.v4(st) || !Allowed.v4(st + size - 1)) addr.add(s.cidr() + ": вне разрешённых сетей");
            } else if (!s.cidr().startsWith("2001:db8:")) {
                addr.add(s.cidr() + ": IPv6 вне 2001:db8::/32");
            }
            if (s.parent() != null) {
                Addresses.Subnet par = byId.get(s.parent());
                if (par.family() != s.family()) addr.add(s.cidr() + ": родитель другого семейства");
                else if (s.family() == 4 && (s.start() < par.start() || s.end() > par.end())) addr.add(s.cidr() + " вне " + par.cidr());
                else if (s.family() == 6 && !Allowed.inside6(s.cidr(), par.cidr())) addr.add(s.cidr() + " вне " + par.cidr());
            }
        }
        report.expectNone("геобаза: префиксы вложены верно, начало и конец — по CIDR, только разрешённые сети", addr,
                w.addresses.subnets.size() + " префиксов");
        Set<Integer> asns = new HashSet<>();
        List<String> as = new ArrayList<>();
        for (Addresses.Isp x : w.addresses.isps) {
            if (!(x.asn() >= 64496 && x.asn() <= 64511 || x.asn() >= 65536 && x.asn() <= 65551)) as.add(x.name() + ": AS " + x.asn());
            if (!asns.add(x.asn())) as.add("AS " + x.asn() + " дважды");
        }
        report.expectNone("операторы: номера AS — только документации, без повторов", as, w.addresses.isps.size() + " операторов");
        List<String> names = new ArrayList<>();
        for (Catalog.Route x : Catalog.ROUTES) if (!x.host().endsWith(".example")) names.add(x.host());
        for (Catalog.Tenant x : Catalog.TENANTS) if (!x.domain().endsWith(".example")) names.add(x.domain());
        for (Rules.Cert x : w.certs) if (!x.name().endsWith(".example")) names.add(x.name());
        for (Catalog.Service x : Catalog.SERVICES) if (x.host() != null && !x.host().endsWith(".example")) names.add(x.host());
        report.expectNone("имена хостов — только .example", names, "маршрутов " + Catalog.ROUTES.size());
        // мягкие ссылки: города — World, коды аэропортов — авиа
        List<String> soft = new ArrayList<>();
        for (Places.Site x : w.sites) {
            if (!w.in.cities.containsKey(x.cityId())) soft.add(x.code() + ": город " + x.cityId());
            if (!w.in.airportCity.containsKey(x.airport())) soft.add(x.code() + ": аэропорт " + x.airport());
        }
        for (Addresses.Subnet x : w.addresses.subnets) if (x.city() != null && !w.in.cities.containsKey(x.city())) soft.add(x.cidr());
        report.expectNone("мягкие ссылки: города площадок и префиксов — в World, коды площадок — аэропорты авиа", soft,
                w.sites.size() + " площадок, " + w.addresses.subnets.size() + " префиксов");
        List<String> brands = new ArrayList<>();
        for (Catalog.Route x : Catalog.ROUTES) if (Brands.find(x.host() + " " + x.path()) != null) brands.add(x.key());
        for (Addresses.Isp x : w.addresses.isps) if (Brands.find(x.name()) != null) brands.add(x.name());
        for (Rules.Rule x : w.rules) if (Brands.find(x.name() + " " + x.expr()) != null) brands.add(x.name());
        for (Catalog.Service x : Catalog.SERVICES) if (Brands.find(x.code()) != null) brands.add(x.code());
        report.expectNone("справочники — без названий настоящих продуктов и компаний", brands, "маршруты, операторы, правила, сервисы");
        List<String> ip = new ArrayList<>();
        for (Fleet.Host x : w.hosts) if (!x.ip().startsWith("10.")) ip.add(x.name() + " " + x.ip());
        report.expectNone("узлы — адреса 10.0.0.0/8", ip, w.hosts.size() + " узлов");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("sites", "kind", "pop"), Aggregate.countEq("hosts", "role", "k8s"),
                Aggregate.countEq("alert_rules", "severity", "page"), Aggregate.nulls("alert_rules", "runbook"),
                Aggregate.countEq("subnets", "family", "6"));
    }
}
