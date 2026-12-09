package io.hammerhall.data.sup.center;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.time.RuCalendar;
import io.hammerhall.data.sup.world.World;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Модуль {@code center}: справочники центра — бренды, площадки, очереди, темы, политики SLA, календари рабочих часов
 * (производственный календарь России, {@link RuCalendar}), макросы и статьи базы знаний. Одни во всех профилях.
 */
public final class CenterModule implements Module {
    public static final Key<Center> KEY = Key.of("sup.center");

    /** Справочники для следующих модулей. */
    public record Center(Catalog catalog, Kb kb, Calendars calendars, int[] siteCity) {
    }

    private static final RuCalendar RU = new RuCalendar();

    /** Рабочий день производственного календаря России. */
    public static boolean workingDay(LocalDate d) {
        return RU.isWorking(d);
    }

    @Override
    public String name() {
        return "center";
    }

    @Override
    public List<String> tables() {
        return List.of("brands", "sites", "queues", "categories", "sla_policies", "calendars", "macros", "kb_articles");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Catalog cat = new Catalog();
        Kb kb = new Kb(cat, ctx.config().seed());
        Calendars cal = new Calendars(ctx.calendar(), ctx.period().from(), ctx.period().to());
        World w = World.load(ctx.config());
        int[] siteCity = new int[cat.sites.size() + 1];
        for (Catalog.Site s : cat.sites) {
            if (s.cityName() == null) continue;
            World.City best = null;
            for (World.City c : w.cities.values()) {
                if (c.country().equals("RUS") && s.cityName().equals(c.nameRu()) && (best == null || c.population() > best.population())) best = c;
            }
            siteCity[s.id()] = best == null ? 0 : (int) best.id();
        }
        ctx.put(KEY, new Center(cat, kb, cal, siteCity));

        TableSink t = ctx.sink("brands");
        for (Catalog.Brand b : cat.brands) {
            t.add(b.code(), b.name(), b.partner() ? "partner" : "brand", b.domain(), b.supportEmail(), b.dataset(), b.since(), b.secondLine());
        }
        ctx.close("brands");
        t = ctx.sink("sites");
        for (Catalog.Site s : cat.sites) {
            t.add((short) s.id(), s.code(), s.name(), siteCity[s.id()] == 0 ? null : (long) siteCity[s.id()], s.zone(), s.lines());
        }
        ctx.close("sites");
        t = ctx.sink("queues");
        for (Catalog.Queue q : cat.queues) {
            t.add((short) q.id(), q.code(), cat.brands.get(q.brand()).code(), (short) q.line(), q.channel(), q.language(), q.skill(), q.calendar());
        }
        ctx.close("queues");
        t = ctx.sink("categories");
        for (Catalog.Category c : cat.categories) {
            t.add((short) c.id(), cat.brands.get(c.brand()).code(), c.parent() < 0 ? null : (short) c.parent(),
                    c.code(), c.nameRu(), c.nameEn(), Catalog.PRIO[c.priority()], c.queue() < 0 ? null : (short) c.queue());
        }
        ctx.close("categories");
        t = ctx.sink("sla_policies");
        for (Catalog.SlaPolicy p : cat.sla) {
            t.add((short) p.id(), cat.brands.get(p.brand()).code(), p.appliesTo(), Catalog.PRIO[p.priority()],
                    io.hammerhall.data.sup.SupSchema.METRICS[p.metric()], p.targetMin(), p.calendar(), p.pauses(), p.from(), p.to());
        }
        ctx.close("sla_policies");
        t = ctx.sink("calendars");
        for (Calendars.Day d : cal.days()) {
            t.add(d.calendar(), d.day(), d.working(), d.working() ? (short) d.opens() : null, d.working() ? (short) d.closes() : null,
                    d.zone(), d.holiday());
        }
        ctx.close("calendars");
        t = ctx.sink("macros");
        for (Kb.Macro m : kb.macros) {
            t.add((short) m.id(), cat.brands.get(m.brand()).code(), (short) m.category(), m.title(), m.body(), m.language(),
                    (short) m.version(), m.from(), m.to());
        }
        ctx.close("macros");
        t = ctx.sink("kb_articles");
        for (Kb.Article a : kb.articles) {
            t.add(a.id(), (short) a.version(), cat.brands.get(a.brand()).code(), (short) a.category(), a.language(), a.title(),
                    a.body(), a.from(), a.to());
        }
        ctx.close("kb_articles");
        ctx.log("центр: брендов " + cat.brands.size() + ", очередей " + cat.queues.size() + ", тем " + cat.categories.size()
                + ", политик SLA " + cat.sla.size() + ", статей " + kb.articlesByCategory.values().stream().mapToInt(List::size).sum()
                + " (версий " + kb.articles.size() + "), макросов " + kb.macros.size());
        io.hammerhall.data.sup.Mem.log(ctx, "center");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Center c = ctx.get(KEY);
        List<String> bad = new ArrayList<>();
        for (Catalog.Category cat : c.catalog().categories) {
            if (cat.parent() >= 0 && cat.queue() < 0) bad.add(cat.code() + ": нет очереди");
        }
        for (Kb.Article a : c.kb().articles) {
            if (a.to() != null && !a.to().isAfter(a.from())) bad.add("статья " + a.id() + "." + a.version() + ": пустой срок");
        }
        report.expectNone("справочники центра: темы с очередью, сроки версий статей", bad, "темы и статьи в порядке");
        report.expect("устаревшая статья биржи заложена", c.kb().staleArticle > 0, "статья " + c.kb().staleArticle);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("calendars", "working", "t"), Aggregate.distinct("kb_articles", "article_id"));
    }

    /** Календари рабочих часов по дням. */
    public static final class Calendars {
        public record Day(String calendar, LocalDate day, boolean working, int opens, int closes, String zone, String holiday) {
        }

        private final List<Day> days = new ArrayList<>();
        private final RuCalendar ru;

        Calendars(RuCalendar ru, LocalDate from, LocalDate to) {
            this.ru = ru;
            String[][] defs = {{Catalog.CAL_L2, "480", "1320", "Europe/Moscow"}, {Catalog.CAL_LEGAL, "540", "1080", "Europe/Moscow"},
                    {Catalog.CAL_NSK, "480", "1320", "Asia/Novosibirsk"}};
            for (String[] d : defs) {
                for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                    boolean w = ru.isWorking(day);
                    days.add(new Day(d[0], day, w, Integer.parseInt(d[1]), Integer.parseInt(d[2]), d[3],
                            ru.isHoliday(day) ? RuCalendar.holidayName(day) : null));
                }
            }
        }

        public List<Day> days() {
            return days;
        }

        public boolean working(LocalDate d) {
            return ru.isWorking(d);
        }
    }
}
