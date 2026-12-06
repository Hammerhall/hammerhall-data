package io.hammerhall.data.gam.replay;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Модуль {@code replay}: записи поединков, выбранных модулем {@code play} (по одному на равный промежуток окна: 1 000 в
 * {@code full}, 100 в {@code medium}, 20 в {@code small}; исход матча — из записи). Запись — тот же {@link Duel}, что дал
 * исход; после записи — независимый пересчёт мира по командам: те же позиции, здоровье и контрольная сумма на каждом
 * тике, ящик — по правилу, выстрелы — по правилу, снимок получен не раньше отправки.
 */
public final class ReplayModule implements Module {
    public static final String NAME = "replay";
    static final Key<Stats> STATS = Key.of("gam.replay.stats");

    record Stats(int matches, long ticks, long inputs, long snapshots, long shots, List<String> errors, long expired,
                 long duplicates, long lost) {
    }

    /** Параметры записанного поединка (от модуля {@code play}). */
    public record Spec(long matchId, double skill1, double skill2, int ping1, int ping2) {
    }

    public static final Key<List<Spec>> SPECS = Key.of("gam.replay.specs");

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("play");
    }

    @Override
    public List<String> tables() {
        return List.of("replay_ticks", "replay_inputs", "replay_snapshots", "replay_shots");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        List<Spec> specs = ctx.get(SPECS);
        TableSink ticks = ctx.streamSink("replay_ticks"), inputs = ctx.streamSink("replay_inputs"),
                snaps = ctx.streamSink("replay_snapshots"), shots = ctx.streamSink("replay_shots");
        long nt = 0, ni = 0, ns = 0, nsh = 0, expired = 0, dup = 0, lost = 0;
        List<String> errors = new ArrayList<>();
        for (Spec s : specs) {
            Buffer b = new Buffer();
            Duel.run(ctx.streams(), s.matchId(), s.skill1(), s.skill2(), s.ping1(), s.ping2(), b);
            long m = s.matchId();
            for (int[] t : b.ticks) ticks.add(m, t[0], (short) t[1], t[2], t[3], (short) t[4], t[5], t[6], (short) t[7], b.hash.get(t[0]));
            for (Object[] in : b.inputs) {
                Object[] row = new Object[in.length + 1];
                row[0] = m;
                System.arraycopy(in, 0, row, 1, in.length);
                inputs.add(row);
                if ("expired".equals(in[6])) expired++;
                if ("duplicate".equals(in[6])) dup++;
            }
            for (Object[] sn : b.snaps) {
                snaps.add(m, sn[0], sn[1], sn[2]);
                if (sn[2] == null) lost++;
            }
            for (Object[] sh : b.shots) shots.add(m, sh[0], sh[1], sh[2], sh[3], sh[4], sh[5], sh[6]);
            nt += b.ticks.size();
            ni += b.inputs.size();
            ns += b.snaps.size();
            nsh += b.shots.size();
            if (errors.size() < 5) {
                String err = verify(m, b);
                if (err != null) errors.add(err);
            }
        }
        ctx.put(STATS, new Stats(specs.size(), nt, ni, ns, nsh, errors, expired, dup, lost));
        ctx.log("replay: записей " + specs.size() + ", тиков " + nt + ", команд " + ni + ", снимков " + ns + ", выстрелов " + nsh);
    }

    /** Строки одной записи. */
    static final class Buffer implements Duel.Rows {
        final List<int[]> ticks = new ArrayList<>();
        final Map<Integer, Long> hash = new HashMap<>();
        final List<Object[]> inputs = new ArrayList<>(), snaps = new ArrayList<>(), shots = new ArrayList<>();

        @Override
        public void tick(int tick, int round, int x1, int y1, int hp1, int x2, int y2, int hp2, long h) {
            ticks.add(new int[]{tick, round, x1, y1, hp1, x2, y2, hp2});
            hash.put(tick, h);
        }

        @Override
        public void input(int arrival, int seat, int seq, int clientTick, int deliveredMs, Integer appliedTick, String outcome,
                          int mx, int my, Integer ax, Integer ay) {
            inputs.add(new Object[]{arrival, (short) seat, seq, clientTick, deliveredMs, appliedTick, outcome, (short) mx,
                    (short) my, ax == null ? null : (short) (int) ax, ay == null ? null : (short) (int) ay});
        }

        @Override
        public void snapshot(int tick, int seat, Integer receivedMs) {
            snaps.add(new Object[]{tick, (short) seat, receivedMs});
        }

        @Override
        public void shot(int seat, int seq, int clientTick, int serverTick, int rollbackMs, boolean hit, boolean hitNo) {
            shots.add(new Object[]{(short) seat, seq, clientTick, serverTick, (short) rollbackMs, hit, hitNo});
        }
    }

    /**
     * Независимый пересчёт по строкам: ящик (тик применения, истечение, повтор), мир по применённым командам (позиции,
     * здоровье, сумма), выстрелы, снимки. {@code null} — сошлось.
     */
    static String verify(long m, Buffer b) {
        // тики по номеру и раунды
        Map<Integer, int[]> byTick = new HashMap<>();
        List<Integer> tickList = new ArrayList<>();
        for (int[] t : b.ticks) {
            byTick.put(t[0], t);
            tickList.add(t[0]);
        }
        // ящик
        Set<Long> delivered = new HashSet<>();
        Map<Integer, List<Object[]>> applied = new HashMap<>();
        for (Object[] in : b.inputs) {
            int seat = (Short) in[1], seq = (Integer) in[2], ct = (Integer) in[3], dm = (Integer) in[4];
            Integer at = (Integer) in[5];
            String outcome = (String) in[6];
            boolean dupe = !delivered.add(((long) seat << 32) | seq);
            Integer first = null;
            for (int t : tickList) if (t * Duel.TICK_MS >= dm) {
                first = t;
                break;
            }
            String want;
            Integer wantAt = null;
            if (dupe) want = "duplicate";
            else if (first == null || (first - ct) * Duel.TICK_MS > Duel.EXPIRE_MS) want = "expired";
            else {
                want = "applied";
                wantAt = first;
            }
            if (!want.equals(outcome) || (wantAt == null ? at != null : !wantAt.equals(at))) {
                return "матч " + m + ": команда " + seat + "/" + seq + " — " + outcome + " @" + at + ", по правилу " + want + " @" + wantAt;
            }
            if (at != null) applied.computeIfAbsent(at, k -> new ArrayList<>()).add(in);
        }
        // мир
        Map<Long, Object[]> shots = new HashMap<>();
        for (Object[] s : b.shots) shots.put(((long) (Short) s[0] << 32) | (Integer) s[1], s);
        int[] pos = null, hp = null, dir = null;
        int round = 0;
        Map<Integer, int[]> hist = new HashMap<>();
        for (int[] row : b.ticks) {
            int T = row[0];
            if (row[1] != round) {
                round = row[1];
                pos = new int[]{1000, 2000, 3000, 2000};
                hp = new int[]{100, 100};
                dir = new int[4];
            }
            for (Object[] in : applied.getOrDefault(T, List.of())) {
                int s = (Short) in[1] - 1, o = 1 - s;
                if (hp[s] <= 0) continue;
                dir[2 * s] = (Short) in[7];
                dir[2 * s + 1] = (Short) in[8];
                if (in[9] != null && hp[o] > 0) {
                    int ax = (Short) in[9], ay = (Short) in[10];
                    boolean hit = ax * ax + ay * ay <= Duel.HIT * Duel.HIT;
                    boolean head = ax * ax + ay * ay <= Duel.HEAD * Duel.HEAD;
                    int[] seen = hist.get((Integer) in[3]), prev = hist.get(T - 1);
                    if (seen == null || prev == null) return "матч " + m + ": выстрел без истории на тике " + T;
                    long dx = seen[3 * o] + ax - prev[3 * o], dy = seen[3 * o + 1] + ay - prev[3 * o + 1];
                    boolean hitNo = dx * dx + dy * dy <= (long) Duel.HIT * Duel.HIT;
                    Object[] sh = shots.remove(((long) (s + 1) << 32) | (Integer) in[2]);
                    if (sh == null || (Integer) sh[3] != T || (Boolean) sh[5] != hit || (Boolean) sh[6] != hitNo
                            || (Short) sh[4] != (T - (Integer) in[3]) * Duel.TICK_MS) {
                        return "матч " + m + ": выстрел " + (s + 1) + "/" + in[2] + " не по правилу";
                    }
                    if (hit) hp[o] = Math.max(0, hp[o] - (head ? Duel.DMG_HEAD : Duel.DMG));
                }
            }
            for (int s = 0; s < 2; s++) {
                if (hp[s] <= 0) continue;
                pos[2 * s] += Duel.SPEED * dir[2 * s];
                pos[2 * s + 1] += Duel.SPEED * dir[2 * s + 1];
            }
            int[] st = {pos[0], pos[1], hp[0], pos[2], pos[3], hp[1]};
            hist.put(T, st);
            if (st[0] != row[2] || st[1] != row[3] || st[2] != row[4] || st[3] != row[5] || st[4] != row[6] || st[5] != row[7]) {
                return "матч " + m + ": состояние на тике " + T + " не совпало с пересчётом";
            }
            if (Duel.hash(T, st[0], st[1], st[2], st[3], st[4], st[5]) != b.hash.get(T)) return "матч " + m + ": сумма на тике " + T;
            for (int v : st) if (v < 0 || v > Duel.ARENA) return "матч " + m + ": вне арены на тике " + T;
        }
        if (!shots.isEmpty()) return "матч " + m + ": выстрелов без команды " + shots.size();
        for (Object[] sn : b.snaps) if (sn[2] != null && (Integer) sn[2] < (Integer) sn[0] * Duel.TICK_MS) return "матч " + m + ": снимок раньше отправки";
        return null;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Stats s = ctx.get(STATS);
        report.expectNone("replay: пересчёт мира по командам — те же позиции, здоровье и сумма; ящик и выстрелы — по правилу; "
                + "снимок не раньше отправки", s.errors(), "записей " + s.matches() + ", тиков " + s.ticks() + ", команд "
                + s.inputs() + " (истекло " + s.expired() + ", повторов " + s.duplicates() + "), снимков " + s.snapshots()
                + " (потеряно " + s.lost() + "), выстрелов " + s.shots());
        report.expect("replay: записи есть, команды истекают и повторяются, снимки теряются", s.matches() > 0 && s.expired() > 0
                && s.duplicates() > 0 && s.lost() > 0, "записей " + s.matches());
    }
}
