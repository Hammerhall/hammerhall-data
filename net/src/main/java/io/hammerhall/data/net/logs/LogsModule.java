package io.hammerhall.data.net.logs;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.change.ChangeModule;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.change.Pods;
import io.hammerhall.data.net.traffic.Req;
import io.hammerhall.data.net.traffic.TrafficModule;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Модуль {@code logs}: сырые строки журналов узлов профиля, по-английски, как в жизни — без названий настоящих
 * продуктов. {@code access} — строки запросов входа SVO1 за последние сутки (формат combined и поля host, rt, rid —
 * строка разбирается ровно в свою {@code http_requests}); {@code app} — ошибки 5xx с {@code request_id}, старт и стоп
 * подов; {@code k8s} — события подов (пауза перезапуска — 10·2ⁿ с, не больше 300); {@code syslog} — ядро (в том числе
 * убийца OOM), диск, синхронизация часов, sshd.
 *
 * <p>Момент строки — по часам узла; {@code received_at} — когда дошла до хранилища. Заложено (п. 2): точка без связи —
 * строки её узлов приходят пачкой, часть — дважды (тот же узел, файл и смещение); у одного узла часы убежали вперёд на
 * минуты — момент строки позже {@code received_at}.
 */
public final class LogsModule implements Module {
    @Override
    public String name() {
        return "logs";
    }

    @Override
    public List<String> requires() {
        return List.of("world", "change", "traffic");
    }

    @Override
    public List<String> tables() {
        return List.of("log_lines");
    }

    /** Строка до записи: узел, источник, файл, момент (истинный и по часам узла), миллисекунды, приход, запрос, текст. */
    static final class Line {
        int host;
        byte source;
        String file;
        long trueAt;
        long at;
        int ms;
        long received;
        long request;
        String text;
        long offset;
        long key;
        boolean dup;
    }

    static final String[] SOURCES = {"access", "app", "syslog", "k8s"};
    static final DateTimeFormatter COMBINED = DateTimeFormatter.ofPattern("dd/MMM/yyyy:HH:mm:ss", Locale.ROOT);
    static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
    static final DateTimeFormatter SYSLOG = DateTimeFormatter.ofPattern("MMM dd HH:mm:ss", Locale.ROOT);

    @Override
    public void generate(GenContext ctx) throws IOException {
        World w = ctx.get(World.KEY);
        Plan plan = ctx.get(Plan.KEY);
        List<Pods.Pod> pods = ctx.get(ChangeModule.PODS);
        TrafficModule.Out tr = ctx.get(TrafficModule.OUT);
        Clock clock = w.clock;
        Lines lines = new Lines(w, plan, pods, tr, ctx.streams());
        TableSink sink = ctx.streamSink("log_lines");
        long id = 0;
        Map<String, Long> offsets = new HashMap<>();
        java.util.TreeMap<Integer, List<Line>> byReceivedDay = new java.util.TreeMap<>();
        long dups = 0, drift = 0;
        for (int d = 0; d < clock.days; d++) {
            List<Line> day = lines.day(d);
            // смещения в файле — по порядку строк узла (по его часам)
            day.sort(Comparator.comparingInt((Line l) -> l.host).thenComparing(l -> l.file).thenComparingLong(l -> l.at)
                    .thenComparingInt(l -> l.ms).thenComparingLong(l -> l.key));
            List<Line> resend = new ArrayList<>();
            for (Line l : day) {
                String k = l.host + "|" + l.file;
                long off = offsets.getOrDefault(k, 0L);
                l.offset = off;
                offsets.put(k, off + l.text.length() + 1);
                if (l.dup) resend.add(copyResent(l, lines.rng(l)));
                if (l.at > l.received) drift++;
            }
            day.addAll(resend);
            dups += resend.size();
            for (Line l : day) byReceivedDay.computeIfAbsent(clock.day(l.received), x -> new ArrayList<>()).add(l);
            // день прихода d закрыт: строки с истинным моментом позже приходят не раньше следующего дня
            while (!byReceivedDay.isEmpty() && byReceivedDay.firstKey() <= d) {
                List<Line> b = byReceivedDay.pollFirstEntry().getValue();
                b.sort(Comparator.comparingLong((Line l) -> l.received).thenComparingInt(l -> l.host).thenComparing(l -> l.file)
                        .thenComparingLong(l -> l.offset).thenComparing(l -> l.dup));
                for (Line l : b) {
                    sink.add(++id, l.host, SOURCES[l.source], l.at, (short) l.ms, l.received, l.file, l.offset,
                            l.request == 0 ? null : l.request, l.text);
                }
            }
        }
        for (List<Line> b : byReceivedDay.values()) {
            b.sort(Comparator.comparingLong((Line l) -> l.received).thenComparingInt(l -> l.host).thenComparing(l -> l.file)
                    .thenComparingLong(l -> l.offset).thenComparing(l -> l.dup));
            for (Line l : b) {
                sink.add(++id, l.host, SOURCES[l.source], l.at, (short) l.ms, l.received, l.file, l.offset,
                        l.request == 0 ? null : l.request, l.text);
            }
        }
        ctx.close("log_lines");
        ctx.log(String.format(Locale.ROOT, "журналы: строк %,d (access %,d, app %,d, syslog %,d, k8s %,d), дублей при повторной "
                + "отправке %,d, позже прихода (часы узла) %,d", id, lines.count[0], lines.count[1], lines.count[2], lines.count[3], dups, drift));
        for (Plan.HostEvent e : plan.hostEvents) if (e.kind().equals("ntp")) ctx.planted().add("log.clock_drift", e.host());
        if (plan.darkSite != 0) ctx.planted().add("log.dark_site", plan.darkSite);
    }

    /** Повторная отправка: тот же узел, файл, смещение и текст — позже. */
    static Line copyResent(Line l, Rng r) {
        Line c = new Line();
        c.host = l.host;
        c.source = l.source;
        c.file = l.file;
        c.trueAt = l.trueAt;
        c.at = l.at;
        c.ms = l.ms;
        c.received = l.received + 60 + r.nextInt(900);
        c.request = l.request;
        c.text = l.text;
        c.offset = l.offset;
        c.key = l.key ^ 1;
        c.dup = true;
        return c;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Checks.logs(ctx, report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("log_lines", "source", "access"), Aggregate.countEq("log_lines", "source", "syslog"),
                Aggregate.nulls("log_lines", "request_id"));
    }

    // ---------------------------------------------------------------- строки по дням

    /** Источники строк: по дням истинного времени. */
    static final class Lines {
        final World w;
        final Plan plan;
        final Clock clock;
        final List<Req> access;
        final List<long[]> errors;
        final RandomStreams.Stream st;
        final long[] count = new long[4];
        final List<long[]> podEvents = new ArrayList<>();
        final List<Pods.Pod> pods;
        final Map<Integer, List<Pods.Pod>> podsByService = new HashMap<>();
        int ai, ei, pi;
        final List<Fleet.Host> ingress = new ArrayList<>();
        final Map<Integer, List<Fleet.Host>> edgeBySite = new HashMap<>();
        final long[] ntp;
        final Map<Integer, Integer> pid = new HashMap<>();
        final List<Plan.SiteEvent> dark = new ArrayList<>();

        Lines(World w, Plan plan, List<Pods.Pod> pods, TrafficModule.Out tr, RandomStreams rs) {
            this.w = w;
            this.plan = plan;
            this.clock = w.clock;
            this.access = tr.access();
            this.errors = tr.appErrors();
            this.pods = pods;
            this.st = rs.stream("logs.lines");
            for (Pods.Pod p : pods) podsByService.computeIfAbsent(p.service, k -> new ArrayList<>()).add(p);
            for (Pods.Pod p : pods) {
                if (!w.hostIncluded[p.host]) continue;
                podEvents.add(new long[]{p.started, p.id, 0});
                if (p.ended != Long.MAX_VALUE) podEvents.add(new long[]{p.ended, p.id, 1});
                for (int i = 0; i < p.restarts.length; i++) podEvents.add(new long[]{p.restarts[i], p.id, 2 + p.restartKind[i], i});
            }
            podEvents.sort(Comparator.comparingLong((long[] x) -> x[0]).thenComparingLong(x -> x[1]));
            for (Fleet.Host h : w.hosts) {
                if (h.role().equals("ingress") && h.site() == w.site("SVO1").id()) ingress.add(h);
                if (h.role().equals("edge")) edgeBySite.computeIfAbsent(h.site(), k -> new ArrayList<>()).add(h);
            }
            long[] n = null;
            for (Plan.HostEvent e : plan.hostEvents) if (e.kind().equals("ntp")) n = new long[]{e.host(), e.start(), e.end(), (long) e.value()};
            ntp = n;
            for (Plan.SiteEvent e : plan.siteEvents) if (e.kind().equals("dark")) dark.add(e);
        }

        Rng rng(Line l) {
            return st.at(l.key, 3);
        }

        /** Приход строки: задержка доставки; точка без связи — после восстановления, часть — дважды. */
        void deliver(Line l, Rng r) {
            Fleet.Host h = w.host(l.host);
            l.received = l.trueAt + 1 + (long) Math.min(120, r.logNormal(3, 0.7));
            for (Plan.SiteEvent e : dark) {
                if (e.site() == h.site() && l.trueAt >= e.start() && l.trueAt < e.end()) {
                    l.received = e.end() + 20 + r.nextInt(1500);
                    l.dup = r.nextDouble() < 0.18 && l.received < clock.now - 2000;
                }
            }
            // к срезу всё дошло: приход — не позже последней секунды до «сейчас»
            l.received = Math.max(l.trueAt, Math.min(l.received, clock.now - 1));
            l.at = l.trueAt;
            if (ntp != null && l.host == ntp[0] && l.trueAt >= ntp[1] && l.trueAt < ntp[2]) l.at = l.trueAt + ntp[3];
        }

        Line line(int host, int source, String file, long t, int ms, long request, String text, Rng r) {
            Line l = new Line();
            l.host = host;
            l.source = (byte) source;
            l.file = file;
            l.trueAt = t;
            l.ms = ms;
            l.request = request;
            l.text = text;
            l.key = r.nextLong();
            deliver(l, r);
            count[source]++;
            return l;
        }

        static String utc(long t, DateTimeFormatter f) {
            return LocalDateTime.ofEpochSecond(t, 0, java.time.ZoneOffset.UTC).format(f);
        }

        List<Line> day(int d) {
            long d0 = clock.from + 86_400L * d, d1 = Math.min(clock.now, d0 + 86_400L);
            List<Line> out = new ArrayList<>();
            while (ai < access.size() && access.get(ai).at < d1) accessLine(access.get(ai++), out);
            while (ei < errors.size() && errors.get(ei)[1] < d1) errorLine(errors.get(ei++), out);
            while (pi < podEvents.size() && podEvents.get(pi)[0] < d1) podLine(podEvents.get(pi++), out);
            syslog(d0, d1, out);
            out.removeIf(l -> l.trueAt >= clock.now || l.trueAt < clock.from);
            return out;
        }

        // ------------------------------------------------------------ access

        void accessLine(Req q, List<Line> out) {
            if (ingress.isEmpty()) return;
            Rng r = st.at(q.key, 1);
            Fleet.Host h = null;
            for (int i = 0; i < 8 && h == null; i++) {
                Fleet.Host c = ingress.get(Math.floorMod(st.hash(q.key + i), ingress.size()));
                if (c.aliveAt(q.at)) h = c;
            }
            if (h == null || !w.hostIncluded[h.id()]) return;
            Catalog.Route route = Catalog.ROUTES.get(q.route - 1);
            StringBuilder sb = new StringBuilder(220);
            q.addr.append(sb);
            sb.append(" - - [").append(utc(q.at, COMBINED)).append(" +0000] \"").append(route.method()).append(' ')
                    .append(q.ref < 0 ? route.path().replace("{id}", "0") : route.path(q.ref)).append(" HTTP/1.1\" ")
                    .append(q.status).append(' ').append(q.bytes).append(" \"-\" \"").append(q.ua).append("\" host=")
                    .append(route.host()).append(" rt=").append(String.format(Locale.ROOT, "%.3f", q.dur / 1000.0)).append(" rid=")
                    .append(q.key);
            out.add(line(h.id(), 0, "/var/log/edge/access.log", q.at, q.ms, q.key, sb.toString(), r));
        }

        // ------------------------------------------------------------ ошибки приложений

        void errorLine(long[] e, List<Line> out) {
            long id = e[0], t = e[1];
            int ms = (int) e[2];
            Catalog.Route route = Catalog.ROUTES.get((int) e[3] - 1);
            int status = (int) e[4];
            Catalog.Service svc = Catalog.SERVICES.get(route.service() - 1);
            Rng r = st.at(id, 2);
            String text;
            String what = route.method() + " " + route.path();
            boolean nx = false;
            for (Plan.Fault f : plan.faults) {
                if (f.has(Plan.DNS) && t >= f.start() && t < f.mitigated()) nx = true;
            }
            String reason = nx && svc.tenant() == Catalog.SVARTALFHEIM ? "upstream name resolution failed: NXDOMAIN for "
                    + "svart-catalog.svc.hvergelmir.example" : switch (status) {
                case 500 -> "unhandled error: " + new String[]{"invalid state transition", "null reference in handler",
                        "constraint violation on write", "unexpected end of input"}[r.nextInt(4)];
                case 502 -> "bad gateway: upstream " + new String[]{"managed-db", "managed-cache", "queue"}[r.nextInt(3)]
                        + " reset connection";
                case 503 -> "service unavailable: circuit breaker open";
                default -> "upstream timeout after 30000 ms";
            };
            if (Pods.podded(svc)) {
                Pods.Pod p = runningPod(svc.id(), t, r);
                if (p == null || !w.hostIncluded[p.host]) return;
                text = utc(t, ISO) + String.format(Locale.ROOT, ".%03dZ", ms) + " ERROR " + p.name + " request_id=" + id + " " + what
                        + " -> " + status + ": " + reason;
                out.add(line(p.host, 1, "/var/log/pods/" + p.name + "/app.log", t, Math.min(999, ms + 1), id, text, r));
            }
        }

        Pods.Pod runningPod(int svc, long t, Rng r) {
            List<Pods.Pod> l = podsByService.get(svc);
            if (l == null) return null;
            int lo = 0, hi = l.size() - 1, last = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (l.get(mid).started <= t) {
                    last = mid;
                    lo = mid + 1;
                } else hi = mid - 1;
            }
            List<Pods.Pod> alive = new ArrayList<>();
            for (int i = last; i >= 0 && alive.size() < 64 && last - i < 2000; i--) {
                Pods.Pod p = l.get(i);
                if (p.ended > t) alive.add(p);
            }
            return alive.isEmpty() ? null : alive.get(r.nextInt(alive.size()));
        }

        // ------------------------------------------------------------ поды

        void podLine(long[] e, List<Line> out) {
            Pods.Pod p = pods.get((int) e[1] - 1);
            long t = e[0];
            Rng r = st.at(p.id, e[2] * 1000 + (e.length > 3 ? e[3] : 0));
            String file = "/var/log/pods/" + p.name + "/app.log", kube = "/var/log/kubelet.log";
            Fleet.Host h = w.host(p.host);
            String ver = p.deploy == null ? "older" : plan.deploy(p.deploy).version();
            switch ((int) e[2]) {
                case 0 -> {
                    if (r.nextDouble() < 0.02) {
                        out.add(line(p.host, 3, kube, t - 20 - r.nextInt(40), r.nextInt(1000), 0, "Warning FailedScheduling pod/" + p.name
                                + ": 0/" + (30 + r.nextInt(40)) + " nodes are available: insufficient memory", r));
                    }
                    out.add(line(p.host, 3, kube, t, r.nextInt(1000), 0, "Normal Scheduled pod/" + p.name + ": assigned to node " + h.name(), r));
                    out.add(line(p.host, 3, kube, t + 1, r.nextInt(1000), 0, "Normal Pulled pod/" + p.name + ": image " + svcCode(p)
                            + ":" + ver + " already present on node", r));
                    out.add(line(p.host, 3, kube, t + 2, r.nextInt(1000), 0, "Normal Started pod/" + p.name + ": started container app", r));
                    out.add(line(p.host, 1, file, t + 3, r.nextInt(1000), 0, utc(t + 3, ISO) + ".000Z INFO " + p.name + " starting "
                            + svcCode(p) + " " + ver + ", listening on :8080", r));
                }
                case 1 -> {
                    String why = p.reason == null ? "" : p.reason;
                    if (why.equals("node_lost")) {
                        out.add(line(p.host, 3, kube, t + 40, r.nextInt(1000), 0, "Warning NodeNotReady pod/" + p.name + ": node "
                                + h.name() + " is not ready", r));
                    } else if (!why.equals("crash_loop")) {
                        out.add(line(p.host, 3, kube, t, r.nextInt(1000), 0, "Normal Killing pod/" + p.name + ": stopping container app ("
                                + (why.equals("evicted") ? "node drained" : why.equals("scaled_down") ? "scaled down" : "replaced") + ")", r));
                        out.add(line(p.host, 1, file, t, r.nextInt(1000), 0, utc(t, ISO) + ".000Z INFO " + p.name
                                + " received SIGTERM, shutting down gracefully", r));
                    } else {
                        out.add(line(p.host, 3, kube, t, r.nextInt(1000), 0, "Normal Killing pod/" + p.name
                                + ": stopping container app (rollout aborted)", r));
                    }
                }
                case 3 -> {
                    out.add(line(p.host, 3, kube, t, r.nextInt(1000), 0, "Warning OOMKilled pod/" + p.name
                            + ": container app exceeded memory limit 2Gi", r));
                    out.add(line(p.host, 2, "/var/log/syslog", t, r.nextInt(1000), 0, utc(t, SYSLOG) + " " + h.name()
                            + " kernel: Memory cgroup out of memory: Killed process " + (4000 + r.nextInt(60_000)) + " (" + svcCode(p)
                            + ") total-vm:" + (2_600_000 + r.nextInt(400_000)) + "kB", r));
                }
                case 4 -> out.add(line(p.host, 1, file, t, r.nextInt(1000), 0, utc(t, ISO) + ".000Z ERROR " + p.name
                        + " fatal: health check failed 3 times, exiting", r));
                default -> {
                    int k = (int) e[3];
                    long pause = Math.min(300, 10L << Math.min(5, k));
                    out.add(line(p.host, 1, file, t, r.nextInt(1000), 0, utc(t, ISO) + ".000Z ERROR " + p.name
                            + " fatal: config key \"pool.size\" is required", r));
                    out.add(line(p.host, 3, kube, t + 1, r.nextInt(1000), 0, "Warning BackOff pod/" + p.name
                            + ": back-off " + pause + "s restarting failed container app", r));
                }
            }
        }

        static String svcCode(Pods.Pod p) {
            return Catalog.SERVICES.get(p.service - 1).code();
        }

        // ------------------------------------------------------------ syslog

        void syslog(long d0, long d1, List<Line> out) {
            for (Fleet.Host h : w.hosts) {
                if (!w.hostIncluded[h.id()] || !h.aliveAt(d0 + 43_200) && !h.aliveAt(d0)) continue;
                Rng r = st.at(h.id(), d0);
                String f = "/var/log/syslog";
                boolean down = false;
                for (Plan.HostEvent e : plan.hostEvents) {
                    if (e.host() == h.id() && e.kind().equals("crash") && e.start() < d1 && e.end() > d0) {
                        down = true;
                        out.add(line(h.id(), 2, f, e.start() - 3, 0, 0, utc(e.start() - 3, SYSLOG) + " " + h.name()
                                + " kernel: mce: [Hardware Error]: Machine check events logged", r));
                        long up = e.end() - 120;
                        out.add(line(h.id(), 2, f, up, 0, 0, utc(up, SYSLOG) + " " + h.name() + " kernel: booting kernel 6.8.0-hv, command line: ro quiet", r));
                        out.add(line(h.id(), 2, f, up + 9, 0, 0, utc(up + 9, SYSLOG) + " " + h.name()
                                + " init[1]: reached target multi-user", r));
                    }
                }
                int n = 12 + r.poisson(h.role().equals("bastion") ? 14 : 6);
                for (int i = 0; i < n; i++) {
                    long t = d0 + r.nextInt((int) Math.max(1, d1 - d0));
                    if (down && crashing(h, t)) continue;
                    String text = switch (r.nextInt(7)) {
                        case 0 -> "timesync: synchronized to time server 10." + w.site(h.site()).internalOctet() + ".0.1, offset "
                                + String.format(Locale.ROOT, "%+.3f", (r.nextDouble() - 0.5) / 50) + " s";
                        case 1 -> "CRON[" + (1000 + r.nextInt(30_000)) + "]: (root) CMD (/usr/local/bin/rotate-logs)";
                        case 2 -> "kernel: nvme0n1: I/O " + (r.nextInt(900) + 100) + " QID " + r.nextInt(8) + " timeout, reset controller";
                        case 3 -> "init[1]: started metrics collection agent";
                        case 4 -> "kernel: TCP: request_sock_TCP: possible SYN flooding on port 443. Sending cookies.";
                        case 5 -> "sshd[" + (1000 + r.nextInt(30_000)) + "]: Accepted publickey for deploy from 10."
                                + w.site(h.site()).internalOctet() + ".1." + (10 + r.nextInt(5)) + " port " + (40_000 + r.nextInt(20_000));
                        default -> "kernel: fs (sda1): remounted, journal mode ordered";
                    };
                    if (r.nextDouble() < 0.6 && text.startsWith("kernel: TCP")) continue;
                    if (r.nextDouble() < 0.7 && text.startsWith("kernel: nvme")) continue;
                    out.add(line(h.id(), 2, f, t, r.nextInt(1000), 0, utc(t, SYSLOG) + " " + h.name() + " " + text, r));
                }
                if (h.id() == plan.diskHost && d0 > clock.now - 40 * 86_400L) {
                    long t = d0 + 3600 * (2 + r.nextInt(20));
                    out.add(line(h.id(), 2, f, t, 0, 0, utc(t, SYSLOG) + " " + h.name() + " diskmon: /data usage "
                            + (88 + (int) ((t - clock.now + 40 * 86_400L) / 86_400 / 6)) + "% (threshold 85%)", r));
                }
                if (ntp != null && h.id() == ntp[0] && ntp[2] >= d0 && ntp[2] < d1) {
                    out.add(line(h.id(), 2, f, ntp[2], 0, 0, utc(ntp[2] + ntp[3], SYSLOG) + " " + h.name() + " timesync: clock offset "
                            + String.format(Locale.ROOT, "%+.1f", (double) ntp[3]) + " s exceeds threshold, stepping clock", r));
                }
                if (h.role().equals("bastion")) sshBrute(h, d0, d1, out);
            }
        }

        boolean crashing(Fleet.Host h, long t) {
            for (Plan.HostEvent e : plan.hostEvents) if (e.host() == h.id() && e.kind().equals("crash") && t >= e.start() && t < e.end()) return true;
            return false;
        }

        void sshBrute(Fleet.Host h, long d0, long d1, List<Line> out) {
            for (Plan.Attack a : plan.attacks) {
                if (!a.kind().equals("ssh") || a.end() <= d0 || a.start() >= d1) continue;
                Rng r = st.at(h.id(), a.no(), 9);
                double rate = a.requests() / (double) (a.end() - a.start()) / Math.max(1, bastions());
                for (long t = Math.max(a.start(), d0); t < Math.min(a.end(), d1); t++) {
                    int k = r.poisson(rate);
                    for (int i = 0; i < k; i++) {
                        String ip = w.addresses.hosting(2, ((long) a.no() << 16) | r.nextInt(Math.max(1, a.sources()))).text();
                        String user = new String[]{"admin", "root", "test", "backup", "deploy", "builder", "dbadmin", "user"}[r.nextInt(8)];
                        out.add(line(h.id(), 2, "/var/log/syslog", t, r.nextInt(1000), 0, utc(t, SYSLOG) + " " + h.name() + " sshd["
                                + (1000 + r.nextInt(60_000)) + "]: Failed password for invalid user " + user + " from " + ip + " port "
                                + (30_000 + r.nextInt(35_000)) + " ssh2", r));
                    }
                }
            }
        }

        int bastions() {
            int n = 0;
            for (Fleet.Host h : w.hosts) if (h.role().equals("bastion")) n++;
            return n;
        }

        Places.Site site(int id) {
            return w.site(id);
        }
    }
}
