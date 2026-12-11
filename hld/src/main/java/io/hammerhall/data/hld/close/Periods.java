package io.hammerhall.data.hld.close;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.model.Group;

import java.time.LocalDate;
import java.time.YearMonth;

/**
 * График закрытия периодов: юрлицо × месяц — мягкое закрытие (только регламентные операции) и жёсткое (дата запрета
 * изменения); быстрое закрытие: 2025 — день 8–9, 2027 — день 4–5, декабрь — на три дня позже. Переоткрытия — у
 * заложенных поздних проводок.
 */
public final class Periods {
    public static final Key<Periods> KEY = Key.of("hld.periods");
    static final long NOW = 1_819_756_800L;

    public final long[][] soft = new long[13][Journal.MONTHS], hard = new long[13][Journal.MONTHS], reopen = new long[13][Journal.MONTHS],
            reclose = new long[13][Journal.MONTHS];
    private final GenContext ctx;

    private Periods(GenContext ctx) {
        this.ctx = ctx;
    }

    public static Periods build(GenContext ctx) {
        Periods p = new Periods(ctx);
        RandomStreams.Stream st = ctx.stream("close.periods");
        for (Group.Entity e : Group.ENTITIES) {
            for (int m = 1; m < Journal.MONTHS; m++) {
                YearMonth ym = Journal.ym(m);
                Rng r = st.at(e.id(), m);
                double progress = Math.min(1, (m - 1) / 21.0);
                int hardDay = (int) Math.round(8.5 - 4 * progress + r.nextDouble() - 0.5) + (ym.getMonthValue() == 12 ? 3 : 0);
                int softDay = Math.max(2, hardDay - 2);
                long soft = p.workdayAt(m, softDay, 9 + e.id() % 4), hard = p.workdayAt(m, hardDay, 18);
                p.soft[e.id()][m] = soft < NOW ? soft : 0;
                p.hard[e.id()][m] = hard < NOW ? hard : 0;
            }
        }
        return p;
    }

    /** Момент n-го рабочего дня после конца месяца m. */
    public long workdayAt(int m, int n, int hour) {
        LocalDate x = Journal.ym(m).atEndOfMonth();
        while (n > 0) {
            x = x.plusDays(1);
            if (ctx.calendar().isWorking(x)) n--;
        }
        return Journal.at(x, hour, 0);
    }

    /** Последний момент для обычного документа месяца: до мягкого закрытия (нет графика — как есть; после «сейчас» документ не проводится). */
    public long cap(int entity, LocalDate docDate, long posted) {
        int m = Journal.month(docDate);
        long s = soft[entity][m];
        if (s == 0) return posted;
        return Math.min(posted, s - 3600);
    }

    /** Последний момент для регламентной операции закрытия: до жёсткого закрытия. */
    public long capRoutine(int entity, LocalDate docDate, long posted) {
        int m = Journal.month(docDate);
        long h = hard[entity][m];
        if (h == 0) return posted;
        return Math.min(posted, h - 7200);
    }

    /** Статус периода документа в момент t. */
    public String status(int entity, LocalDate docDate, long t) {
        int m = Journal.month(docDate);
        if (reopen[entity][m] != 0 && t >= reopen[entity][m] && t < reclose[entity][m]) return "open";
        if (hard[entity][m] != 0 && t >= hard[entity][m]) return "closed";
        if (soft[entity][m] != 0 && t >= soft[entity][m]) return "soft_closed";
        return "open";
    }
}
