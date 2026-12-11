package io.hammerhall.data.net.changes;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Вебхуки тревог — по выпущенным {@code alerts}, {@code alert_rules}, {@code teams}, {@code tenants}, {@code services},
 * {@code slos}, {@code hosts}, {@code sites}, {@code routes} и {@code certificates}; правило одно у генератора и у
 * самопроверки. Маршрут Alertmanager: группа — правило и то, на чём оно горит (одна тревога), {@code group_wait} 0,
 * {@code group_interval} 5 мин, {@code repeat_interval} 4 ч, {@code send_resolved}:
 * <ul>
 *   <li>{@code firing} — в секунду срабатывания ({@code alerts.started_at}; у тревог page — та же секунда, что вызов
 *       дежурного {@code notifications.sent_at});</li>
 *   <li>{@code repeat} — каждые 4 ч от срабатывания, пока горит ({@code started_at + 4 ч × k < ended_at});</li>
 *   <li>{@code resolved} — на первом такте группы (раз в 5 мин от срабатывания) не раньше {@code ended_at};</li>
 *   <li>только до «сейчас»; реплика {@code am-0}; изредка вторая реплика пары ({@code am-1}) не дождалась журнала
 *       уведомлений и отправила то же тело ещё раз через 15–20 с (дубль).</li>
 * </ul>
 */
final class Webhooks {
    static final long REPEAT = 4 * 3_600L, TICK = 300L, ZERO_TIME = -62_135_596_800L;
    static final double DUPLICATE = 0.003;

    /** Тревога и всё для её тела. */
    static final class Alert {
        int id;
        long started, ended = -1;
        String severity, team, rule, metric, op, threshold, runbook;
        long forS;
        Map<String, String> labels = new LinkedHashMap<>(), group = new LinkedHashMap<>();
    }

    /** Отправка: тревога, вид, номер повтора, реплика, момент (мс). */
    record Send(Alert alert, byte kind, int repeat, byte replica, long sentMs) {
    }

    private Webhooks() {
    }

    private static Map<String, String[]> table(Path dir, String name, String key, String... cols) throws IOException {
        Map<String, String[]> out = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve(name + ".tsv.gz"))) {
            int k = r.col(key);
            int[] c = new int[cols.length];
            for (int i = 0; i < cols.length; i++) c[i] = r.col(cols[i]);
            while (r.next()) {
                String[] v = new String[cols.length];
                for (int i = 0; i < cols.length; i++) v[i] = r.isNull(c[i]) ? null : r.get(c[i]);
                out.put(r.get(k), v);
            }
        }
        return out;
    }

    /** Домен провайдера ({@code tenants.kind = provider}). */
    static String providerDomain(Path dir) throws IOException {
        for (String[] t : table(dir, "tenants", "id", "kind", "domain").values()) if ("provider".equals(t[0])) return t[1];
        throw new IllegalStateException("tenants: нет провайдера");
    }

    /** Тревоги выпуска с метками — по возрастанию id. */
    static List<Alert> load(Path dir) throws IOException {
        Map<String, String[]> rules = table(dir, "alert_rules", "id", "name", "team_id", "scope", "slo_id", "route_id", "metric",
                "op", "threshold", "for_s", "severity", "runbook", "host_role");
        Map<String, String[]> teams = table(dir, "teams", "id", "code", "tenant_id");
        Map<String, String[]> tenants = table(dir, "tenants", "id", "code");
        Map<String, String[]> services = table(dir, "services", "id", "code");
        Map<String, String[]> slos = table(dir, "slos", "id", "kind");
        Map<String, String[]> hosts = table(dir, "hosts", "id", "name", "site_id");
        Map<String, String[]> sites = table(dir, "sites", "id", "code");
        Map<String, String[]> routes = table(dir, "routes", "id", "host", "path");
        Map<String, String[]> certs = table(dir, "certificates", "id", "name");
        List<Alert> out = new ArrayList<>();
        try (TsvReader r = TsvReader.open(dir.resolve("alerts.tsv.gz"))) {
            int cId = r.col("id"), cR = r.col("rule_id"), cS = r.col("service_id"), cH = r.col("host_id"), cSite = r.col("site_id"),
                    cC = r.col("certificate_id"), cSt = r.col("started_at"), cE = r.col("ended_at");
            while (r.next()) {
                Alert a = new Alert();
                a.id = r.getInt(cId);
                a.started = r.getLong(cSt);
                if (!r.isNull(cE)) a.ended = r.getLong(cE);
                String[] rule = rules.get(r.get(cR));
                String[] team = teams.get(rule[1]);
                a.rule = rule[0];
                a.team = team[0];
                a.metric = rule[5];
                a.op = rule[6];
                a.threshold = rule[7];
                a.forS = Long.parseLong(rule[8]);
                a.severity = rule[9];
                a.runbook = rule[10];
                String scope = rule[2];
                Map<String, String> l = a.labels;
                l.put("alertname", a.rule);
                l.put("severity", a.severity);
                l.put("team", a.team);
                l.put("tenant", tenants.get(team[1])[0]);
                a.group.put("alertname", a.rule);
                switch (scope) {
                    case "host" -> {
                        String[] h = hosts.get(r.get(cH));
                        l.put("instance", h[0]);
                        l.put("role", rule[11]);
                        l.put("site", sites.get(h[1])[0]);
                        a.group.put("instance", h[0]);
                    }
                    case "probe" -> {
                        String svc = services.get(r.get(cS))[0], site = sites.get(r.get(cSite))[0];
                        String[] route = routes.get(rule[4]);
                        l.put("service", svc);
                        l.put("probe_site", site);
                        l.put("target", "https://" + route[0] + route[1]);
                        a.group.put("service", svc);
                        a.group.put("probe_site", site);
                    }
                    case "certificate" -> {
                        String cert = certs.get(r.get(cC))[0];
                        l.put("service", services.get(r.get(cS))[0]);
                        l.put("certificate", cert);
                        a.group.put("certificate", cert);
                    }
                    default -> {
                        String svc = services.get(r.get(cS))[0];
                        l.put("service", svc);
                        if (scope.equals("slo")) l.put("slo", slos.get(rule[3])[0]);
                        a.group.put("service", svc);
                    }
                }
                out.add(a);
            }
        }
        return out;
    }

    /** Отправки по правилу маршрута, в порядке id: момент, тревога, вид, повтор, реплика. */
    static List<Send> sends(List<Alert> alerts, long cutoff, RandomStreams.Stream st) {
        List<Send> out = new ArrayList<>();
        for (Alert a : alerts) {
            long end = a.ended < 0 ? cutoff : Math.min(a.ended, cutoff);
            emit(out, a, (byte) 0, 0, a.started, cutoff, st);
            for (int k = 1; a.started + REPEAT * k < end; k++) emit(out, a, (byte) 1, k, a.started + REPEAT * k, cutoff, st);
            if (a.ended >= 0) emit(out, a, (byte) 2, 0, resolvedAt(a), cutoff, st);
        }
        out.sort((x, y) -> {
            int c = Long.compare(x.sentMs(), y.sentMs());
            if (c == 0) c = Integer.compare(x.alert().id, y.alert().id);
            if (c == 0) c = Byte.compare(x.kind(), y.kind());
            if (c == 0) c = Integer.compare(x.repeat(), y.repeat());
            if (c == 0) c = Byte.compare(x.replica(), y.replica());
            return c;
        });
        return out;
    }

    /** Первый такт группы (раз в 5 мин от срабатывания) не раньше конца тревоги. */
    static long resolvedAt(Alert a) {
        return a.started + TICK * Math.ceilDiv(a.ended - a.started, TICK);
    }

    private static void emit(List<Send> out, Alert a, byte kind, int k, long at, long cutoff, RandomStreams.Stream st) {
        if (at >= cutoff) return;
        Rng r = st.at(a.id, kind, k);
        long ms = at * 1000 + r.nextInt(1000);
        out.add(new Send(a, kind, k, (byte) 0, ms));
        if (r.chance(DUPLICATE)) {
            long dup = ms + 15_000 + r.nextInt(5_000);
            if (dup < cutoff * 1000) out.add(new Send(a, kind, k, (byte) 1, dup));
        }
    }

    static String receiver(Alert a) {
        return a.team + (a.severity.equals("page") ? "-pager" : "-tickets");
    }

    /** Ключ группы: {@code {}:{alertname=…, service=…}} — как у Alertmanager, только без кавычек. */
    static String groupKey(Alert a) {
        StringBuilder sb = new StringBuilder("{}:{");
        boolean first = true;
        for (Map.Entry<String, String> e : a.group.entrySet()) {
            if (!first) sb.append(", ");
            first = false;
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.append('}').toString();
    }

    /** Отпечаток тревоги: FNV-1a 64 по меткам в порядке имён (имя, 0xff, значение, 0xff) — 16 hex, как у Alertmanager. */
    static String fingerprint(Alert a) {
        long h = 0xcbf29ce484222325L;
        for (Map.Entry<String, String> e : new TreeMap<>(a.labels).entrySet()) {
            for (String s : new String[]{e.getKey(), e.getValue()}) {
                for (byte b : s.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
                    h ^= b & 0xff;
                    h *= 0x100000001b3L;
                }
                h ^= 0xff;
                h *= 0x100000001b3L;
            }
        }
        return String.format(Locale.ROOT, "%016x", h);
    }

    static String iso(long epochSecond) {
        return Instant.ofEpochSecond(epochSecond).toString();
    }

    /** Тело вебхука (Alertmanager, version 4). */
    static Map<String, Object> body(Send s, String domain) {
        Alert a = s.alert();
        boolean resolved = s.kind() == 2;
        String status = resolved ? "resolved" : "firing";
        Map<String, Object> ann = new LinkedHashMap<>();
        ann.put("summary", a.metric + " " + a.op + " " + a.threshold + (a.forS > 0 ? " for " + a.forS + "s" : "") + " — "
                + a.labels.getOrDefault("instance", a.labels.getOrDefault("certificate", a.labels.get("service"))));
        if (a.runbook != null) ann.put("runbook_url", a.runbook);
        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("status", status);
        alert.put("labels", new LinkedHashMap<String, Object>(a.labels));
        alert.put("annotations", ann);
        alert.put("startsAt", iso(a.started));
        alert.put("endsAt", resolved ? iso(a.ended) : iso(ZERO_TIME));
        alert.put("generatorURL", "https://prometheus." + domain + "/alerts?rule=" + a.rule);
        alert.put("fingerprint", fingerprint(a));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("receiver", receiver(a));
        m.put("status", status);
        m.put("alerts", List.of(alert));
        m.put("groupLabels", new LinkedHashMap<String, Object>(a.group));
        m.put("commonLabels", new LinkedHashMap<String, Object>(a.labels));
        m.put("commonAnnotations", new LinkedHashMap<>(ann));
        m.put("externalURL", "https://alertmanager." + domain);
        m.put("version", "4");
        m.put("groupKey", groupKey(a));
        m.put("truncatedAlerts", 0L);
        return m;
    }
}
