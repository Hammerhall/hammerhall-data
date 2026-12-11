package io.hammerhall.data.hld.budget;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.people.Staff;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * Бюджеты: версии (бюджет года, прогнозы 3+9, 6+6, 9+3), строки юрлицо × ЦФО × статья БДР × месяц. Бюджет составлен до
 * года — от факта с ростом и шумом; IV квартал — перерасход против бюджета; чем позже прогноз, тем ближе к факту; у
 * части ЦФО — перерасход без пересмотра (заложено).
 */
public final class BudgetModule implements Module {
    /** Утверждения версий для журнала согласований: версия, утвердил, когда. */
    public static final Key<List<long[]>> APPROVALS = Key.of("hld.budget_approvals");
    static final long NOW = 1_819_756_800L;

    @Override
    public String name() {
        return "budget";
    }

    @Override
    public List<String> requires() {
        return List.of("close");
    }

    @Override
    public List<String> tables() {
        return List.of("budget_versions", "budget_lines");
    }

    private record Version(int id, int year, String kind, String name, int actualMonths, LocalDate approved) {
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Journal j = ctx.get(Journal.KEY);
        Staff staff = ctx.get(Staff.KEY);
        List<Version> vs = List.of(
                new Version(1, 2025, "budget", "Бюджет 2025 (IV квартал в окне)", 0, LocalDate.of(2024, 12, 20)),
                new Version(2, 2026, "budget", "Бюджет 2026", 0, LocalDate.of(2025, 12, 19)),
                new Version(3, 2026, "forecast_3_9", "Прогноз 2026: 3 + 9", 3, LocalDate.of(2026, 4, 17)),
                new Version(4, 2026, "forecast_6_6", "Прогноз 2026: 6 + 6", 6, LocalDate.of(2026, 7, 17)),
                new Version(5, 2026, "forecast_9_3", "Прогноз 2026: 9 + 3", 9, LocalDate.of(2026, 10, 16)),
                new Version(6, 2027, "budget", "Бюджет 2027", 0, LocalDate.of(2026, 12, 18)),
                new Version(7, 2027, "forecast_3_9", "Прогноз 2027: 3 + 9", 3, LocalDate.of(2027, 4, 16)),
                new Version(8, 2027, "forecast_6_6", "Прогноз 2027: 6 + 6", 6, LocalDate.of(2027, 7, 16)),
                new Version(9, 2027, "forecast_9_3", "Прогноз 2027: 9 + 3 (проект)", 9, null));
        TableSink v = ctx.sink("budget_versions");
        List<long[]> approvals = new ArrayList<>();
        for (Version x : vs) {
            Staff.Emp who = x.approved() == null ? null : staff.who(Group.BILSKIRNIR, "cfo", x.approved(), x.id());
            Long at = x.approved() == null ? null : Journal.at(x.approved(), 17, 30);
            v.add((short) x.id(), (short) x.year(), x.kind(), x.name(), x.approved() == null ? "draft" : "approved", who == null ? null : who.id, at);
            if (who != null) approvals.add(new long[]{x.id(), who.id, at});
        }
        v.close();
        ctx.put(APPROVALS, approvals);
        RandomStreams.Stream rs = ctx.stream("budget.lines");
        RandomStreams.Stream over = ctx.stream("planted.budget_overrun");
        TableSink bl = ctx.sink("budget_lines");
        for (Version x : vs) {
            for (Group.Entity e : Group.ENTITIES) {
                int ou = staff.dept(e.id(), "root");
                for (Items.Item it : Items.all()) {
                    if (!it.kind().startsWith("bdr")) continue;
                    boolean income = it.kind().equals("bdr_income");
                    boolean overrun = !income && over.unit(e.id() * 1000L + it.id()) < 0.03;
                    for (int mo = 1; mo <= 12; mo++) {
                        YearMonth ym = YearMonth.of(x.year(), mo);
                        if (ym.isBefore(Journal.FIRST.plusMonths(1)) || ym.isAfter(YearMonth.of(2027, 12))) continue;
                        // факт месяца, а для будущих — тот же месяц прошлого года с ростом
                        long actual = actual(j, e.id(), it.id(), ym);
                        if (actual == 0) continue;
                        Rng r = rs.at(x.id() * 100_000L + e.id() * 1000L + it.id(), mo);
                        double noise;
                        if (mo <= x.actualMonths()) noise = 0;
                        else if (x.kind().equals("budget")) noise = (r.nextDouble() - 0.5) * 0.2 + (mo >= 10 && !income ? -0.1 : 0);
                        else noise = (r.nextDouble() - 0.5) * (x.actualMonths() >= 9 ? 0.04 : 0.1);
                        if (overrun && x.kind().equals("budget")) noise -= 0.15;
                        long plan = Math.round(Math.abs(actual) * (1 + noise) / 1000.0) * 1000;
                        bl.add((short) x.id(), (short) e.id(), ou, (short) it.id(), ym.atDay(1), plan);
                    }
                }
            }
        }
        bl.close();
    }

    /** Факт статьи за месяц (доходы — кредит, расходы — дебет); после «сейчас» — тот же месяц год назад × 1,08. */
    static long actual(Journal j, int entity, int item, YearMonth ym) {
        if (ym.isAfter(YearMonth.of(2027, 7))) {
            YearMonth prev = ym.minusYears(1);
            return Math.round(actual(j, entity, item, prev) * 1.08);
        }
        if (ym.isBefore(YearMonth.of(2025, 10))) return 0;
        return j.item(entity, item, Journal.month(ym.atDay(1)));
    }
}
