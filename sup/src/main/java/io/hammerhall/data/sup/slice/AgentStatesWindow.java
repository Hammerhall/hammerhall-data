package io.hammerhall.data.sup.slice;

import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.time.Period;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Состояния операторов — окном профиля {@code small} (решение среза: «состояния операторов — как {@code small}»), как
 * {@code ContactModule.states}: остаются все состояния отработанной смены ({@code shifts.status = worked}), если смена
 * задела 14 суток до «сейчас» или неделю 09–15.11.2026 — границы по Москве; решает смена, а не момент строки (смена
 * на краю окна — целиком). Смена состояния — та смена оператора, в которой оно началось
 * ({@code actual_start ≤ started_at < actual_end}).
 */
public final class AgentStatesWindow implements SliceRule {
    public static final String NAME = "AgentStatesWindow";
    /** Неделя-образец профиля {@code small}: с понедельника 09.11.2026 (по Москве), 7 суток. */
    public static final LocalDate WEEK = LocalDate.of(2026, 11, 9);
    /** Последние сутки до «сейчас» (по Москве, от полуночи). */
    public static final int RECENT_DAYS = 14;

    private int agent, started;
    /** По оператору: начала, концы и «в окне» отработанных смен — по началу. */
    private final Map<Long, long[]> starts = new HashMap<>(), ends = new HashMap<>();
    private final Map<Long, boolean[]> keeps = new HashMap<>();

    /** Отрезки окна [с, по) в секундах при «сейчас» {@code now}: 14 суток и неделя. */
    public static long[] bounds(Instant now) {
        LocalDate nowDay = Period.localDate(now.getEpochSecond(), Period.MOSCOW);
        long w1 = Period.epochOf(nowDay.minusDays(RECENT_DAYS).atStartOfDay(), Period.MOSCOW);
        long w2 = Period.epochOf(WEEK.atStartOfDay(), Period.MOSCOW);
        return new long[]{w1, now.getEpochSecond(), w2, w2 + 7 * 86_400L};
    }

    /** Смена [s, e) в окне: задела хоть один отрезок. */
    public static boolean inWindow(long s, long e, long[] b) {
        for (int i = 0; i < b.length; i += 2) if (e > b[i] && s < b[i + 1]) return true;
        return false;
    }

    @Override
    public void bind(RuleContext ctx) {
        agent = ctx.col("agent_id");
        started = ctx.col("started_at");
        Map<String, String> who = ctx.lookup("shifts", "id", "agent_id"), from = ctx.lookup("shifts", "id", "actual_start"),
                to = ctx.lookup("shifts", "id", "actual_end"), status = ctx.lookup("shifts", "id", "status");
        long[] b = bounds(ctx.now());
        Map<Long, List<long[]>> byAgent = new HashMap<>();
        for (Map.Entry<String, String> e : status.entrySet()) {
            if (!"worked".equals(e.getValue())) continue;
            String s = from.get(e.getKey()), t = to.get(e.getKey());
            if (s == null || s.isEmpty() || t == null || t.isEmpty()) continue;
            long a = Long.parseLong(who.get(e.getKey())), si = Long.parseLong(s), ti = Long.parseLong(t);
            byAgent.computeIfAbsent(a, k -> new ArrayList<>()).add(new long[]{si, ti, inWindow(si, ti, b) ? 1 : 0});
        }
        starts.clear();
        ends.clear();
        keeps.clear();
        for (Map.Entry<Long, List<long[]>> e : byAgent.entrySet()) {
            List<long[]> l = e.getValue();
            l.sort((x, y) -> Long.compare(x[0], y[0]));
            long[] s = new long[l.size()], t = new long[l.size()];
            boolean[] k = new boolean[l.size()];
            for (int i = 0; i < l.size(); i++) {
                s[i] = l.get(i)[0];
                t[i] = l.get(i)[1];
                k[i] = l.get(i)[2] == 1;
            }
            starts.put(e.getKey(), s);
            ends.put(e.getKey(), t);
            keeps.put(e.getKey(), k);
        }
    }

    @Override
    public boolean keep(Row row) {
        long a = row.asLong(agent), t = row.asLong(started);
        long[] s = starts.get(a);
        if (s == null) return false;
        int i = Arrays.binarySearch(s, t);
        if (i < 0) i = -i - 2;
        if (i < 0 || t >= ends.get(a)[i]) return false;
        return keeps.get(a)[i];
    }
}
