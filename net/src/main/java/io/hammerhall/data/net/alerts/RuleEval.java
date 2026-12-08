package io.hammerhall.data.net.alerts;

import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Fleet;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.World;

import java.util.ArrayList;
import java.util.List;

/**
 * Правила по минутному ряду. Тревога загорается в минуту {@code m}, если условие держалось {@code F} минут подряд
 * ({@code F = max(1, for/60)}), — в момент {@code at(m) + 60}; гаснет в первую минуту без условия — в {@code at(m') + 60}.
 * Пропуск замера узла — условие ложно (кроме {@code samples}: пропуск и есть условие). Сравнения — в целых
 * (пороги в десятитысячных): так же их считает {@code pg-check.sql}.
 *
 * <p>Скорость сгорания бюджета SLO: {@code (плохих / всех за окно) / (1 − цель) > порог} в длинном и коротком окне сразу.
 */
public final class RuleEval {
    private static final class State {
        int run;
        int start = -1;
        double peak;
    }

    private final Clock clock;
    private final AlertSink sink;
    private final World w;
    private final List<List<Rules.Rule>> byService = new ArrayList<>();
    private final List<List<Rules.Rule>> bySlo = new ArrayList<>();
    private final java.util.Map<String, List<Rules.Rule>> byRole = new java.util.HashMap<>();
    private final java.util.Map<Integer, Rules.Rule> byRoute = new java.util.HashMap<>();
    private final State[][] state;
    /** SLO: минуты плохих и всех в кольце на самое длинное окно; суммы окон. */
    private final long[][] sloBad, sloTotal;
    /** Скользящие суммы [slo][окно][плохих, всех]; последняя учтённая минута SLO. */
    private final long[][][] run;
    private final int[] last;
    private static final int SLO_RING = 4320;

    public RuleEval(World w, AlertSink sink) {
        this.w = w;
        this.clock = w.clock;
        this.sink = sink;
        for (int i = 0; i <= Catalog.SERVICES.size(); i++) byService.add(new ArrayList<>());
        for (int i = 0; i <= w.slos.size(); i++) bySlo.add(new ArrayList<>());
        for (Rules.Rule r : w.rules) {
            switch (r.scope()) {
                case "service" -> byService.get(r.service()).add(r);
                case "slo" -> bySlo.get(r.slo()).add(r);
                case "host" -> byRole.computeIfAbsent(r.hostRole(), k -> new ArrayList<>()).add(r);
                case "probe" -> byRoute.put(r.route(), r);
                default -> {
                }
            }
        }
        state = new State[w.rules.size() + 1][];
        sloBad = new long[w.slos.size() + 1][SLO_RING];
        sloTotal = new long[w.slos.size() + 1][SLO_RING];
        run = new long[w.slos.size() + 1][WINDOWS.length][2];
        last = new int[w.slos.size() + 1];
        java.util.Arrays.fill(last, -1);
    }

    private State st(int rule, int entity, int size) {
        State[] a = state[rule];
        if (a == null) {
            a = new State[size];
            state[rule] = a;
        }
        State s = a[entity];
        if (s == null) {
            s = new State();
            a[entity] = s;
        }
        return s;
    }

    /** Шаг правила: условие и значение в минуту {@code m}. */
    private void step(Rules.Rule r, State s, int m, boolean cond, double v, Integer svc, Integer host, Integer site) {
        int f = Math.max(1, r.forMin());
        if (cond) {
            s.run++;
            if (s.start >= 0) {
                s.peak = r.op().equals(">") ? Math.max(s.peak, v) : Math.min(s.peak, v);
            } else if (s.run >= f) {
                s.start = m;
                s.peak = v;
            }
        } else {
            if (s.start >= 0) {
                sink.add(new AlertSink.Alert(r.id(), svc, host, site, null, clock.minuteStart(s.start) + 60,
                        clock.minuteStart(m) + 60, s.peak));
            }
            s.run = 0;
            s.start = -1;
        }
    }

    // ---------------------------------------------------------------- сервисы и SLO

    public void service(Catalog.Service svc, int m, int req, int e5, int thr, int slow, int p99, int inst) {
        for (Rules.Rule r : byService.get(svc.id())) {
            boolean c;
            double v;
            switch (r.metric()) {
                case "error_ratio" -> {
                    c = req > 0 && (long) e5 * 10_000 > r.threshold() * req;
                    v = req > 0 ? e5 / (double) req : 0;
                }
                case "throttled_ratio" -> {
                    c = req > 0 && (long) thr * 10_000 > r.threshold() * req;
                    v = req > 0 ? thr / (double) req : 0;
                }
                case "p99_ms" -> {
                    c = (long) p99 * 10_000 > r.threshold();
                    v = p99;
                }
                case "instances_ratio" -> {
                    c = (long) inst * 10_000 > r.threshold() * svc.maxInst();
                    v = inst / (double) svc.maxInst();
                }
                default -> throw new IllegalStateException("правило сервиса " + r.name() + ": метрика " + r.metric());
            }
            step(r, st(r.id(), 0, 1), m, c, v, svc.id(), null, null);
        }
        for (Rules.Slo slo : w.slos) {
            if (slo.service() != svc.id()) continue;
            int k = Math.floorMod(m, SLO_RING);
            long bad = slo.kind().equals("availability") ? e5 : slow;
            // скользящие суммы окон: прибавить минуту, вычесть ушедшую из окна
            for (int wi = 0; wi < WINDOWS.length; wi++) {
                int out = m - WINDOWS[wi];
                if (out >= 0 && last[slo.id()] >= out) {
                    int ko = Math.floorMod(out, SLO_RING);
                    run[slo.id()][wi][0] -= sloBad[slo.id()][ko];
                    run[slo.id()][wi][1] -= sloTotal[slo.id()][ko];
                }
                run[slo.id()][wi][0] += bad;
                run[slo.id()][wi][1] += req;
            }
            sloBad[slo.id()][k] = bad;
            sloTotal[slo.id()][k] = req;
            last[slo.id()] = m;
            for (Rules.Rule r : bySlo.get(slo.id())) {
                long[] lw = run[slo.id()][window(r.longWin())], sw = run[slo.id()][window(r.shortWin())];
                long lim = r.threshold() * slo.budget();
                boolean c = lw[1] > 0 && sw[1] > 0 && lw[0] * 100_000_000L > lim * lw[1] && sw[0] * 100_000_000L > lim * sw[1];
                double v = lw[1] > 0 ? (lw[0] / (double) lw[1]) / (slo.budget() / 10_000.0) : 0;
                step(r, st(r.id(), 0, 1), m, c, v, svc.id(), null, null);
            }
        }
    }

    /** Окна скорости сгорания, мин. */
    static final int[] WINDOWS = {5, 30, 60, 360, 4320};

    static int window(int minutes) {
        for (int i = 0; i < WINDOWS.length; i++) if (WINDOWS[i] == minutes) return i;
        throw new IllegalArgumentException("окно " + minutes + " мин не из " + java.util.Arrays.toString(WINDOWS));
    }

    // ---------------------------------------------------------------- узлы и опрос

    /** Замер узла (десятые доли процента); {@code present = false} — пропуск сбора. */
    public void host(Fleet.Host h, int m, boolean present, int cpu, int mem, int disk) {
        List<Rules.Rule> rules = byRole.get(h.role());
        if (rules == null) return;
        for (Rules.Rule r : rules) {
            boolean c;
            double v;
            switch (r.metric()) {
                case "samples" -> {
                    c = !present;
                    v = present ? 1 : 0;
                }
                case "cpu" -> {
                    c = present && (long) cpu * 1000 > r.threshold();
                    v = cpu / 10.0;
                }
                case "mem" -> {
                    c = present && (long) mem * 1000 > r.threshold();
                    v = mem / 10.0;
                }
                case "disk" -> {
                    c = present && (long) disk * 1000 > r.threshold();
                    v = disk / 10.0;
                }
                default -> throw new IllegalStateException("правило узла " + r.name() + ": метрика " + r.metric());
            }
            step(r, st(r.id(), h.id(), w.hosts.size() + 1), m, c, v, null, h.id(), null);
        }
    }

    /** Итог опроса проверочного адреса с точки опроса в минуту. */
    public void probe(int site, int route, int m, boolean failed) {
        Rules.Rule r = byRoute.get(route);
        if (r == null) return;
        step(r, st(r.id(), site, w.sites.size() + 1), m, failed, failed ? 1 : 0, r.service(), null, site);
    }

    /** Конец окна: горящие тревоги — без конца. */
    public void finish() {
        for (Rules.Rule r : w.rules) {
            State[] a = state[r.id()];
            if (a == null) continue;
            for (int e = 0; e < a.length; e++) {
                State s = a[e];
                if (s == null || s.start < 0) continue;
                Integer svc = r.scope().equals("host") ? null : r.service();
                Integer host = r.scope().equals("host") ? e : null;
                Integer site = r.scope().equals("probe") ? e : null;
                sink.add(new AlertSink.Alert(r.id(), svc, host, site, null, clock.minuteStart(s.start) + 60, null, s.peak));
                s.start = -1;
            }
        }
    }
}
