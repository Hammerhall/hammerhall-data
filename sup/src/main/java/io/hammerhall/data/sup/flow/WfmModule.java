package io.hammerhall.data.sup.flow;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.CenterModule;
import io.hammerhall.data.sup.people.People;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Модуль {@code wfm}: операторы, навыки и смены ({@link Staff}) — одни во всех профилях (очередь моделируется на всех
 * людях). Ключ оператора стабилен: id — по моменту найма, табельный номер {@code FS-…}, компания {@code fensalir}.
 */
public final class WfmModule implements Module {
    public static final Key<Staff> KEY = Key.of("sup.staff");

    @Override
    public String name() {
        return "wfm";
    }

    @Override
    public List<String> requires() {
        return List.of("people");
    }

    @Override
    public List<String> tables() {
        return List.of("agents", "agent_skills", "shifts");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Catalog cat = ctx.get(CenterModule.KEY).catalog();
        People pe = ctx.get(People.KEY);
        Staff s = new Staff(pe, cat, ctx.config().seed(), ctx.period().from(), ctx.period().to(), ctx.period().nowEpoch());
        ctx.put(KEY, s);
        TableSink t = ctx.streamSink("agents");
        for (Staff.Agent a : s.agents) {
            t.add(a.id(), a.tab(), "fensalir", a.display(), a.role(), (short) a.site(), (short) Math.min(2, a.line()), a.languages(),
                    a.hired(), a.left());
        }
        ctx.close("agents");
        t = ctx.streamSink("agent_skills");
        for (Staff.Agent a : s.agents) {
            if (a.team() < 0) continue;
            Staff.Team team = s.teams.get(a.team());
            List<Object[]> rows = new ArrayList<>();
            int top = a.role().equals("agent") ? 2 : 3;
            for (int q : team.queues()) {
                LocalDate trained = a.hired().plusDays(30);
                if (a.hired().isBefore(ctx.period().from().minusDays(30))) {
                    rows.add(new Object[]{(short) q, a.hired(), (short) top, null});
                } else {
                    rows.add(new Object[]{(short) q, a.hired(), (short) 1, trained});
                    rows.add(new Object[]{(short) q, trained, (short) top, null});
                }
            }
            if (team.live() && team.brand() >= 0 && team.line() == 1 && !team.en()) {
                String b = cat.brands.get(team.brand()).code();
                rows.add(new Object[]{(short) cat.queue(b + "_email").id(), a.hired().plusDays(90), (short) 1, null});
            }
            rows.sort((x, y) -> {
                int c = Short.compare((short) x[0], (short) y[0]);
                return c != 0 ? c : ((LocalDate) x[1]).compareTo((LocalDate) y[1]);
            });
            for (Object[] r : rows) {
                LocalDate to = (LocalDate) r[3];
                if (a.left() != null && (to == null || to.isAfter(a.left()))) to = a.left();
                if (to != null && !to.isAfter((LocalDate) r[1])) continue;
                t.add(a.id(), r[0], r[1], r[2], to);
            }
        }
        ctx.close("agent_skills");
        t = ctx.streamSink("shifts");
        for (Staff.Shift sh : s.shifts) {
            t.add(sh.id(), sh.agent(), sh.plannedStart(), sh.plannedEnd(), sh.actualStart() == 0 ? null : sh.actualStart(),
                    sh.actualEnd() == 0 ? null : sh.actualEnd(), (short) sh.breakMin(), sh.status());
        }
        ctx.close("shifts");
        ctx.log("штат: операторов " + s.agents.size() + ", групп " + s.teams.size() + ", смен " + s.shifts.size());
        io.hammerhall.data.sup.Mem.log(ctx, "wfm");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Staff s = ctx.get(KEY);
        List<String> bad = new ArrayList<>();
        long now = ctx.period().nowEpoch();
        for (Staff.Shift sh : s.shifts) {
            if (sh.plannedEnd() <= sh.plannedStart()) bad.add("смена " + sh.id() + ": конец не позже начала");
            if (sh.status().equals("planned") != (sh.plannedStart() >= now)) bad.add("смена " + sh.id() + ": план и «сейчас»");
            if (sh.actualStart() > now || sh.actualEnd() > now) bad.add("смена " + sh.id() + ": факт после «сейчас»");
            if (bad.size() > 20) break;
        }
        report.expectNone("смены: план до «сейчас» — факт, после — только план", bad, "смен " + s.shifts.size());
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("shifts", "status", "no_show"), Aggregate.countEq("agents", "role", "steward"));
    }
}
