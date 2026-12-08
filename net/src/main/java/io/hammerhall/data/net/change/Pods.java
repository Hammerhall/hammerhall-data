package io.hammerhall.data.net.change;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.World;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Поды сервисов в Kubernetes — по плану, одни во всех профилях (в выпуске — поды узлов профиля): выкатка заменяет поды
 * по одному, неудачная — канарейка в {@code CrashLoopBackOff} (пауза перезапуска 10·2ⁿ с, не больше 300), откат — снова
 * прежняя версия; автомасштабирование по часам; упавший узел — {@code node_lost} и замена на другом; выводимый узел —
 * {@code evicted}; версия с утечкой памяти — перезапуски {@code OOMKilled} до выкатки-исправления.
 */
public final class Pods {
    /** Под; перезапуски — моменты и причины (1 — OOMKilled, 2 — ошибка, 3 — CrashLoop). */
    public static final class Pod {
        public int id;
        public final int service;
        public final Integer deploy;
        public final int host;
        public final long started;
        public long ended = Long.MAX_VALUE;
        public String reason;
        public String name;
        public long[] restarts = new long[0];
        public byte[] restartKind = new byte[0];

        Pod(int service, Integer deploy, int host, long started) {
            this.service = service;
            this.deploy = deploy;
            this.host = host;
            this.started = started;
        }

        void restart(long t, int kind) {
            int n = restarts.length;
            restarts = java.util.Arrays.copyOf(restarts, n + 1);
            restartKind = java.util.Arrays.copyOf(restartKind, n + 1);
            restarts[n] = t;
            restartKind[n] = (byte) kind;
        }

        public boolean endedBy(long t) {
            return ended <= t;
        }
    }

    public static final String SAFE = "bcdfghjklmnpqrstvwxz2456789";

    private Pods() {
    }

    /** Сервисы с подами: веб, API, фоновые и часть платформы. */
    public static boolean podded(Catalog.Service s) {
        return switch (s.kind()) {
            case "web", "api", "worker" -> true;
            default -> s.code().equals("dns") || s.code().equals("logs-pipeline") || s.code().equals("metrics-store")
                    || s.code().equals("alerting") || s.code().equals("image-registry");
        };
    }

    public static List<Pod> build(World w, Plan plan, RandomStreams rs) {
        Clock clock = w.clock;
        RandomStreams.Stream st = rs.stream("change.pods");
        RandomStreams.Stream nm = rs.stream("change.pods.names");
        List<List<Fleet.Host>> dcK8s = new ArrayList<>();
        for (int d = 0; d < 3; d++) dcK8s.add(new ArrayList<>());
        for (Fleet.Host h : w.hosts) {
            if (!h.role().equals("k8s")) continue;
            for (int d = 0; d < 3; d++) if (h.site() == w.dcs.get(d).id()) dcK8s.get(d).add(h);
        }
        List<Plan.HostEvent> crashes = new ArrayList<>();
        for (Plan.HostEvent e : plan.hostEvents) if (e.kind().equals("crash")) crashes.add(e);
        crashes.sort(Comparator.comparingLong(Plan.HostEvent::start));
        List<Pod> all = new ArrayList<>();
        for (Catalog.Service s : Catalog.SERVICES) {
            if (!podded(s)) continue;
            List<Plan.Deploy> deps = new ArrayList<>();
            for (Plan.Deploy d : plan.deploys) if (d.service() == s.id()) deps.add(d);
            List<Pod> running = new ArrayList<>();
            Integer live = null;
            int seq = 0;
            // поды на начало окна — версия старше окна
            int n0 = plan.instances(s.id(), 0);
            for (int i = 0; i < n0; i++) {
                Rng r = st.at(s.id(), 0, seq);
                long t = clock.from - 86_400L * (1 + r.nextInt(20)) - r.nextInt(86_400);
                running.add(place(w, dcK8s, crashes, s, null, t, r, seq++));
            }
            int di = 0;
            for (int h = 0; h <= clock.hours; h++) {
                long t0 = clock.hourStart(h), t1 = t0 + 3600;
                if (t0 >= clock.now) break;
                // упавшие и выводимые узлы
                for (int i = 0; i < running.size(); i++) {
                    Pod p = running.get(i);
                    Fleet.Host host = w.host(p.host);
                    Long gone = null;
                    String why = null;
                    for (Plan.HostEvent e : crashes) {
                        if (e.host() == p.host && e.start() >= t0 && e.start() < t1 && e.start() > p.started) {
                            gone = e.start();
                            why = "node_lost";
                        }
                    }
                    if (gone == null && host.decommissioned() != null && host.decommissioned() - 900 >= t0
                            && host.decommissioned() - 900 < t1) {
                        gone = Math.max(p.started + 60, host.decommissioned() - 900);
                        why = "evicted";
                    }
                    if (gone == null) continue;
                    p.ended = gone;
                    p.reason = why;
                    all.add(p);
                    Rng g = st.at(s.id(), 3, p.started);
                    running.set(i, place(w, dcK8s, crashes, s, p.deploy, gone + 40 + g.nextInt(140), g, seq++));
                }
                // выкатки часа
                while (di < deps.size() && deps.get(di).started() < t1) {
                    Plan.Deploy d = deps.get(di++);
                    Rng r = st.at(s.id(), 1, d.id());
                    if (d.result().equals("failed")) {
                        Pod c = place(w, dcK8s, crashes, s, d.id(), d.started() + 30 + r.nextInt(60), r, seq++);
                        long t = c.started + 5 + r.nextInt(25);
                        int k = 0;
                        while (t < d.finished()) {
                            c.restart(t, 3);
                            long pause = Math.min(300, 10L << Math.min(5, k++));
                            t += pause + 5 + r.nextInt(25);
                        }
                        c.ended = Math.max(d.finished(), c.started + 1);
                        c.reason = "crash_loop";
                        all.add(c);
                        continue;
                    }
                    // по одному: новый под — старый уходит
                    List<Pod> old = new ArrayList<>(running);
                    running.clear();
                    long dur = Math.max(60, d.finished() - d.started());
                    for (int i = 0; i < old.size(); i++) {
                        Pod p = old.get(i);
                        long at = Math.max(p.started + 30, d.started() + dur * (i + 1) / (old.size() + 1));
                        if (p.endedBy(at)) {
                            continue;
                        }
                        p.ended = at;
                        p.reason = "replaced";
                        all.add(p);
                        running.add(place(w, dcK8s, crashes, s, d.id(), at - 20 - r.nextInt(40), r, seq++));
                    }
                    live = d.id();
                }
                // масштаб
                int target = plan.instances(s.id(), h);
                Rng r = st.at(s.id(), 2, h);
                while (running.size() < target) running.add(place(w, dcK8s, crashes, s, live, t0 + r.nextInt(300), r, seq++));
                while (running.size() > target) {
                    Pod p = running.removeLast();
                    p.ended = Math.max(p.started + 60, t0 + r.nextInt(600));
                    p.reason = "scaled_down";
                    all.add(p);
                }
            }
            all.addAll(running);
        }
        // под, переживший падение своего узла (его конец назначила выкатка часом раньше), — кончился с узлом
        for (Pod p : all) {
            for (Plan.HostEvent e : crashes) {
                if (e.host() == p.host && p.started < e.start() && p.ended > e.start()) {
                    p.ended = e.start();
                    p.reason = "node_lost";
                }
            }
        }
        // перезапуски: утечка памяти (OOMKilled каждые 5–8 ч) и редкие ошибки
        RandomStreams.Stream rr = rs.stream("change.pods.restarts");
        for (Pod p : all) {
            long end = Math.min(p.ended, clock.now);
            if (p.deploy != null && p.deploy == plan.leakDeploy && plan.leakDeploy != 0) {
                Rng r = rr.at(p.started, p.host);
                long t = p.started + 5 * 3600 + r.nextInt(3 * 3600);
                while (t < end) {
                    p.restart(t, 1);
                    t += 5 * 3600 + r.nextInt(3 * 3600);
                }
            } else if (!"crash_loop".equals(p.reason)) {
                Rng r = rr.at(p.started, p.host, 1);
                double days = (end - p.started) / 86_400.0;
                int k = r.poisson(days * 0.004);
                for (int i = 0; i < k; i++) p.restart(p.started + 60 + (long) (r.nextDouble() * Math.max(1, end - p.started - 120)), 2);
                if (k > 1) {
                    long[] a = p.restarts.clone();
                    java.util.Arrays.sort(a);
                    p.restarts = a;
                }
            }
        }
        all.removeIf(p -> p.started >= clock.now);
        all.sort(Comparator.comparingLong((Pod p) -> p.started).thenComparingInt(p -> p.service).thenComparingInt(p -> p.host));
        int id = 0;
        for (Pod p : all) {
            p.id = ++id;
            Plan.Deploy d = p.deploy == null ? null : plan.deploy(p.deploy);
            String rsHash = name(nm.at(p.service, d == null ? 0 : d.id()), 10);
            String suffix = name(nm.at(p.id, 5), 5);
            p.name = Catalog.SERVICES.get(p.service - 1).code() + "-" + rsHash + "-" + suffix;
            if (p.ended >= clock.now) {
                p.ended = Long.MAX_VALUE;
                p.reason = null;
            }
        }
        return all;
    }

    /** Строка из безопасного алфавита Kubernetes; без внутренних имён (пересоздаётся). */
    static String name(Rng r, int n) {
        while (true) {
            StringBuilder sb = new StringBuilder(n);
            for (int i = 0; i < n; i++) sb.append(SAFE.charAt(r.nextInt(SAFE.length())));
            if (!PublicNames.isInternal(sb.toString())) return sb.toString();
        }
    }

    /** Узел для пода: ЦОД по долям 45/35/20, узел Kubernetes, живой и не упавший в этот момент. */
    static Pod place(World w, List<List<Fleet.Host>> dcK8s, List<Plan.HostEvent> crashes, Catalog.Service s, Integer deploy,
                     long t, Rng r, int seq) {
        for (int attempt = 0; attempt < 200; attempt++) {
            double u = r.nextDouble();
            List<Fleet.Host> l = dcK8s.get(u < 0.45 ? 0 : u < 0.8 ? 1 : 2);
            Fleet.Host h = l.get(r.nextInt(l.size()));
            if (!h.aliveAt(t) || (h.decommissioned() != null && t >= h.decommissioned() - 1800)) continue;
            boolean down = false;
            // не на узле, который упал или упадёт в ближайшие часы (поды узла проверяются по часам)
            for (Plan.HostEvent e : crashes) if (e.host() == h.id() && t >= e.start() - 7200 && t < e.end()) down = true;
            if (down) continue;
            return new Pod(s.id(), deploy, h.id(), t);
        }
        throw new IllegalStateException("нет живого узла для пода " + s.code() + " в " + t);
    }
}
