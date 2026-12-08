package io.hammerhall.data.net.world;

import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Парк узлов: серверы ЦОДов по ролям, серверы точек CDN (4–24 на точку), узлы опроса. Парк растёт (новые узлы
 * Kubernetes по окну) и обновляется (часть узлов выведена с заменой). Профиль — выбор из полного парка: {@code small} —
 * по узлу на площадку и роль, {@code medium} — ≈ 10 % (не меньше узла на площадку и роль), {@code full} — все; номера —
 * из полного парка.
 */
public final class Fleet {
    private Fleet() {
    }

    public record Host(int id, int site, String name, String role, int cores, int memoryGb, int diskGb, String ip,
                       String rack, long commissioned, Long decommissioned, int rackNo, int slot) {
        public boolean aliveAt(long t) {
            return t >= commissioned && (decommissioned == null || t < decommissioned);
        }
    }

    public static final String[] DC_ROLES = {"k8s", "db", "cache", "storage", "queue", "bastion", "monitoring", "ingress"};
    static final int[][] DC_COUNTS = {{80, 12, 8, 14, 5, 2, 6, 8}, {70, 10, 6, 12, 5, 2, 4, 6}, {40, 6, 4, 6, 3, 1, 3, 4}};
    static final int[] DC_GROWTH = {12, 8, 4};
    static final int[] RU_POP_HOSTS = {24, 16, 12, 12, 10, 10, 8, 8, 8, 8, 6, 6, 6, 6, 6, 6, 4, 4, 4, 4, 4, 4, 4, 4};
    static final int[] FOREIGN_POP_HOSTS = {6, 6, 4, 4, 4, 4};

    static int[] spec(String role) {
        return switch (role) {
            case "k8s" -> new int[]{32, 128, 960};
            case "db" -> new int[]{64, 512, 7680};
            case "cache" -> new int[]{16, 256, 480};
            case "storage" -> new int[]{32, 128, 61440};
            case "queue" -> new int[]{16, 64, 3840};
            case "bastion" -> new int[]{4, 16, 240};
            case "monitoring" -> new int[]{32, 256, 15360};
            case "ingress" -> new int[]{16, 64, 480};
            case "edge" -> new int[]{48, 384, 30720};
            case "probe" -> new int[]{4, 8, 120};
            default -> throw new IllegalArgumentException(role);
        };
    }

    /** Полный парк — одинаков во всех профилях. */
    public static List<Host> build(List<Places.Site> sites, Clock clock, RandomStreams rs) {
        RandomStreams.Stream st = rs.stream("world.hosts");
        record Plan(int site, String role, long commissioned, Long decommissioned) {
        }
        List<Plan> plan = new ArrayList<>();
        int dc = 0, ru = 0, fo = 0;
        long early = Clock.utc(LocalDate.of(2021, 1, 1));
        for (Places.Site s : sites) {
            long open = Clock.utc(s.opened());
            if (s.dc()) {
                for (int r = 0; r < DC_ROLES.length; r++) {
                    int n = DC_COUNTS[dc][r];
                    for (int i = 0; i < n; i++) {
                        Rng g = st.at(s.id(), r, i);
                        long c = Math.max(open, early) + (long) (g.nextDouble() * Math.max(1, clock.from - 90 * 86_400L
                                - Math.max(open, early)));
                        Long d = null;
                        // обновление: ≈ 4 % узлов выведены внутри окна, замена введена за несколько дней до вывода
                        if (g.nextDouble() < 0.04 && !DC_ROLES[r].equals("bastion")) {
                            d = clock.from + 86_400L * (20 + g.nextInt(Math.max(1, clock.days - 40)));
                            plan.add(new Plan(s.id(), DC_ROLES[r], d - 86_400L * (2 + g.nextInt(10)), null));
                        }
                        plan.add(new Plan(s.id(), DC_ROLES[r], c, d));
                    }
                }
                for (int i = 0; i < DC_GROWTH[dc]; i++) {
                    Rng g = st.at(s.id(), 99, i);
                    plan.add(new Plan(s.id(), "k8s", clock.from + 86_400L * (10 + g.nextInt(Math.max(1, clock.days - 20)))
                            + g.nextInt(36_000), null));
                }
                dc++;
            } else if (s.pop()) {
                int n = s.country().equals("RUS") ? RU_POP_HOSTS[Math.min(ru++, RU_POP_HOSTS.length - 1)]
                        : FOREIGN_POP_HOSTS[Math.min(fo++, FOREIGN_POP_HOSTS.length - 1)];
                for (int i = 0; i < n; i++) {
                    Rng g = st.at(s.id(), 50, i);
                    long c = open >= clock.from ? open - 86_400L * (1 + g.nextInt(5))
                            : Math.max(open, early) + (long) (g.nextDouble() * Math.max(1, clock.from - 90 * 86_400L - Math.max(open, early)));
                    plan.add(new Plan(s.id(), "edge", c, null));
                }
            } else {
                for (int i = 0; i < 2; i++) plan.add(new Plan(s.id(), "probe", Math.max(open, early) + 86_400L * i, null));
            }
        }
        // номера: по площадке, роли, вводу; стойка — по 20 узлов
        plan.sort(Comparator.comparingInt(Plan::site).thenComparing(p -> roleOrder(p.role())).thenComparingLong(Plan::commissioned));
        Map<Integer, Integer> rackCursor = new HashMap<>();
        Map<String, Integer> slotCursor = new HashMap<>();
        List<Host> out = new ArrayList<>();
        String lastKey = "";
        int rack = 0, slot = 0;
        for (Plan p : plan) {
            Places.Site s = sites.get(p.site() - 1);
            String key = p.site() + "/" + p.role();
            if (!key.equals(lastKey)) {
                rack = rackCursor.merge(p.site(), 1, Integer::sum);
                slot = 0;
                lastKey = key;
            }
            if (slot == 20) {
                rack = rackCursor.merge(p.site(), 1, Integer::sum);
                slot = 0;
            }
            slot++;
            slotCursor.merge(key, 1, Integer::sum);
            int[] sp = spec(p.role());
            String name = String.format(Locale.ROOT, "%s-%s-%02d%02d", p.role(), s.code().toLowerCase(Locale.ROOT), rack, slot);
            String ip = "10." + s.internalOctet() + "." + rack + "." + (10 + slot);
            out.add(new Host(0, p.site(), name, p.role(), sp[0], sp[1], sp[2], ip, String.format(Locale.ROOT, "r%02d", rack),
                    p.commissioned(), p.decommissioned(), rack, slot));
        }
        // id — по вводу (стабильно), имя — по стойке
        out.sort(Comparator.comparingLong(Host::commissioned).thenComparing(Host::name));
        List<Host> ids = new ArrayList<>();
        for (Host h : out) {
            ids.add(new Host(ids.size() + 1, h.site(), h.name(), h.role(), h.cores(), h.memoryGb(), h.diskGb(), h.ip(), h.rack(),
                    h.commissioned(), h.decommissioned(), h.rackNo(), h.slot()));
        }
        return ids;
    }

    static int roleOrder(String role) {
        for (int i = 0; i < DC_ROLES.length; i++) if (DC_ROLES[i].equals(role)) return i;
        return role.equals("edge") ? 20 : 21;
    }

    /** Узлы профиля: {@code included[id]}. */
    public static boolean[] select(List<Host> hosts, Profile profile, Clock clock, RandomStreams rs) {
        boolean[] in = new boolean[hosts.size() + 1];
        if (profile == Profile.FULL) {
            for (Host h : hosts) in[h.id()] = true;
            return in;
        }
        RandomStreams.Stream st = rs.stream("world.hosts.profile");
        Map<String, Host> best = new HashMap<>();
        for (Host h : hosts) {
            String k = h.site() + "/" + h.role();
            boolean whole = h.commissioned() < clock.from && h.decommissioned() == null;
            Host b = best.get(k);
            if (b == null) {
                best.put(k, h);
                continue;
            }
            boolean bw = b.commissioned() < clock.from && b.decommissioned() == null;
            if ((whole && !bw) || (whole == bw && st.unit(h.id()) < st.unit(b.id()))) best.put(k, h);
        }
        for (Host h : best.values()) in[h.id()] = true;
        if (profile == Profile.MEDIUM) for (Host h : hosts) if (st.unit(h.id()) < 0.10) in[h.id()] = true;
        return in;
    }
}
