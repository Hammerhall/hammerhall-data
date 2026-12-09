package io.hammerhall.data.sup.text;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sup.causes.Ev;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.center.Kb;
import io.hammerhall.data.sup.desk.DeskModule;
import io.hammerhall.data.sup.desk.Life;
import io.hammerhall.data.sup.flow.Staff;
import io.hammerhall.data.sup.world.Persons;
import io.hammerhall.data.sup.world.Recs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Модуль {@code text}: сообщения заявок ({@link Texts}) — по скелету жизни заявки ({@link Life}): клиент, оператор
 * (макрос с полями и правкой), бот, система; заметки к звонку — речь-в-текст. Язык игры — английский у тех, чей язык
 * не русский.
 */
public final class TextModule implements Module {
    static final Pattern LONG_DIGITS = Pattern.compile("\\d{10,}");

    @Override
    public String name() {
        return "text";
    }

    @Override
    public List<String> requires() {
        return List.of("desk");
    }

    @Override
    public List<String> tables() {
        return List.of("messages");
    }

    long badDigits;
    final List<String> badExamples = new ArrayList<>();

    @Override
    public void generate(GenContext ctx) throws IOException {
        Life.Ctx lc = ctx.get(DeskModule.KEY);
        Plan p = lc.pe.plan;
        Persons ps = lc.pe.persons;
        Recs r = lc.pe.world.recs;
        double scale = ctx.profile().scale();
        RandomStreams.Stream st = new RandomStreams(ctx.config().seed()).stream("sup.text.messages");
        Map<Integer, Kb.Macro> macros = new HashMap<>();
        for (Kb.Macro m : lc.kb.macros) macros.put(m.id(), m);
        Map<Integer, String> articleTitle = new HashMap<>();
        for (Kb.Article a : lc.kb.articles) articleTitle.putIfAbsent(a.category(), a.title());
        TableSink t = ctx.streamSink("messages");
        long rows = 0, chars = 0;
        for (int x = 0; x < lc.tk.n; x++) {
            int w = lc.tk.intentOf[x];
            int i = w >= 0 ? w : -w - 1;
            if (!DeskModule.inProfile(p, ps, i, x, scale)) continue;
            Life l = Life.of(lc, x);
            Ev e = p.ev[i] >= 0 ? lc.pe.world.events.get(p.ev[i]) : null;
            int person = p.person[i];
            String name = person < 0 ? null : ps.names.get(ps.first[person]);
            boolean en = p.rec[i] >= 0 && r.en[p.rec[i]] == 1 && l.brand == 3;
            short seq = 0;
            for (Life.M m : l.msg) {
                Rng g = st.at(x, seq + 1);
                String agent = null;
                if (m.agent() > 0) {
                    Staff.Agent a = lc.staff.agents.get(m.agent() - 1);
                    agent = a.display();
                }
                Map<String, String> s = Texts.slots(lc.cat, l, e == null ? null : e.key, e == null ? 0 : e.amount,
                        e == null ? 0 : e.at, name, agent, articleTitle.get(l.trueCategory), g);
                String body;
                Integer macro = null;
                if (m.macro() > 0 && macros.containsKey(m.macro())) {
                    Kb.Macro mc = macros.get(m.macro());
                    Map<String, String> f = new HashMap<>(s);
                    f.put("имя", name == null ? "" : name);
                    f.put("номер", s.get("ref"));
                    f.put("сумма", s.get("sum"));
                    f.put("срок", s.get("deadline"));
                    f.put("статья", s.get("article"));
                    f.put("решение", Texts.message("solution", s, en, false, g));
                    body = Grammar.expand(mc.body(), f, g);
                    if (g.chance(0.3)) body = body + " " + Texts.message("note", s, en, false, g);
                    macro = mc.id();
                } else {
                    boolean inj = m.kind().equals("first") && p.has(i, Plan.F_INJECTION);
                    body = Texts.message(m.kind(), s, en, inj, g);
                }
                body = body.replace('\t', ' ').replace('\n', ' ').replace('\\', '/');
                check(body, e == null ? null : e.key);
                int att = m.author().equals("customer") && g.chance(0.12) ? 1 + g.nextInt(3) : 0;
                t.add((long) x + 1, ++seq, m.at(), m.author(), m.agent() == 0 ? null : m.agent(), m.pub(),
                        Plan.CHANNELS[l.channel], body, macro == null ? null : (short) (int) macro, (short) att);
                rows++;
                chars += body.length();
            }
        }
        ctx.close("messages");
        ctx.log("сообщений " + rows + ", в среднем знаков " + (rows == 0 ? 0 : chars / rows));
        io.hammerhall.data.sup.Mem.log(ctx, "text");
    }

    private void check(String body, String key) {
        Matcher mt = LONG_DIGITS.matcher(body);
        while (mt.find()) {
            String d = mt.group();
            if (key != null && key.replaceAll("\\D", "").contains(d)) continue;
            badDigits++;
            if (badExamples.size() < 5) badExamples.add(body);
        }
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        report.expectNone("тексты: нет 10+ цифр подряд вне ключей (телефонов и номеров карт нет)", badDigits, badExamples, "в порядке");
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("messages", "author", "bot"), Aggregate.countEq("messages", "public", "f"));
    }
}
