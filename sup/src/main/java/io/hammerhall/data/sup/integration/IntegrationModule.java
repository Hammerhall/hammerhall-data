package io.hammerhall.data.sup.integration;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sup.causes.Ev;
import io.hammerhall.data.sup.causes.Kinds;
import io.hammerhall.data.sup.causes.Plan;
import io.hammerhall.data.sup.desk.DeskModule;
import io.hammerhall.data.sup.desk.Life;
import io.hammerhall.data.sup.world.Persons;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Модуль {@code integration}: события соседей, ставшие заявками (ключ дедупликации; приложенные к открытой заявке;
 * повтор события — вторая заявка, заложено), и исходящие уведомления (подтверждение, ответ, опрос CSAT,
 * напоминание, закрытие; попытки и отказы доставки).
 */
public final class IntegrationModule implements Module {
    @Override
    public String name() {
        return "integration";
    }

    @Override
    public List<String> requires() {
        return List.of("desk");
    }

    @Override
    public List<String> tables() {
        return List.of("inbound_events", "outbox");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Life.Ctx lc = ctx.get(DeskModule.KEY);
        Plan p = lc.pe.plan;
        Persons ps = lc.pe.persons;
        double scale = ctx.profile().scale();
        long now = lc.now;
        RandomStreams.Stream st = new RandomStreams(ctx.config().seed()).stream("sup.integration");
        // входящие события: заявка по событию, приложенное, повтор (дедупликация сработала — duplicate; нет — вторая заявка).
        // В памяти — только (момент, обращение · вид): строки пересчитываются при записи (внешняя сортировка).
        TableSink t = ctx.streamSink("inbound_events");
        try (io.hammerhall.data.sup.io.PairSort in = new io.hammerhall.data.sup.io.PairSort(1 << 22)) {
            for (int i = 0; i < p.n; i++) {
                List<Object[]> rows = inbound(lc, st, i, scale, now);
                for (int k = 0; k < rows.size(); k++) in.add((long) rows.get(k)[0], (long) i << 2 | k);
            }
            long[] id = {0};
            in.drain((at, code) -> {
                int i = (int) (code >>> 2);
                Object[] o = inbound(lc, st, i, scale, now).get((int) (code & 3));
                t.add(++id[0], o[1], o[2], o[3], o[4], o[5], o[0], o[6], o[7], o[8]);
            });
        }
        ctx.close("inbound_events");
        for (int i = 0; i < p.n; i++) if (lc.tk.dupId[i] > 0 && !inbound(lc, st, i, scale, now).isEmpty()) ctx.planted().add("duplicate_event", lc.tk.dupId[i]);
        // исходящие: по моментам жизни заявки — (момент, заявка · вид · канал), внешняя сортировка
        io.hammerhall.data.sup.io.PairSort out = new io.hammerhall.data.sup.io.PairSort(1 << 22);
        for (int x = 0; x < lc.tk.n; x++) {
            int w = lc.tk.intentOf[x];
            int i = w >= 0 ? w : -w - 1;
            if (!DeskModule.inProfile(p, ps, i, x, scale) || p.has(i, Plan.F_SPAM)) continue;
            Life l = Life.of(lc, x);
            int ch = l.channel == 2 || l.channel == 5 ? 0 : l.channel == 3 ? 1 : 2;
            for (Life.M m : l.msg) {
                int kind = m.kind().equals("ack") ? 0 : m.author().equals("agent") && m.pub() ? (m.kind().equals("solution") ? 4 : 1) : -1;
                if (kind < 0) continue;
                out.add(m.at(), (long) x << 8 | kind << 4 | ch);
            }
            Rng g = st.at(x, 3);
            if (l.solved > 0 && g.chance(0.25) && l.solved + 3600 < now) out.add(l.solved + 3600, (long) x << 8 | 2 << 4 | ch);
            if ("pending".equals(l.status) && g.chance(0.5)) {
                long rem = now - 3600 * (1 + g.nextInt(40));
                if (rem > l.created) out.add(rem, (long) x << 8 | 3 << 4 | ch);
            }
        }
        String[] kinds = {"ack", "reply", "csat", "reminder", "closure"};
        String[] chans = {"email", "push", "chat"};
        TableSink o = ctx.streamSink("outbox");
        long[] oid = {0};
        out.drain((at, code) -> {
            long[] m = {at, (code >>> 8) + 1, (code >>> 4) & 15, code & 15, code >>> 8};
            Rng g = st.at(m[4], m[0]);
            int attempts = 1;
            String status = "sent";
            Long sent = m[0] + 1 + g.nextInt(20);
            if (g.chance(0.015)) {
                attempts = 2 + g.nextInt(3);
                sent = g.chance(0.6) ? m[0] + 300L * attempts : null;
                status = sent == null ? "failed" : "sent";
            }
            if (sent != null && sent >= now) {
                sent = null;
                status = "pending";
            }
            o.add(++oid[0], m[1], kinds[(int) m[2]], chans[(int) m[3]], m[0], sent, (short) attempts, status);
        });
        out.close();
        ctx.close("outbox");
        io.hammerhall.data.sup.Mem.log(ctx, "integration");
    }

    /** Входящие строки обращения {@code i} (основная и повтор): момент, набор, таблица, ключ, дедупликация, событие, обработано, исход, заявка. */
    private static List<Object[]> inbound(Life.Ctx lc, RandomStreams.Stream st, int i, double scale, long now) {
        Plan p = lc.pe.plan;
        if (p.ev[i] < 0 || Kinds.get(p.kind[i]).id() == Kinds.NET_PROBLEM) return List.of();
        int person = p.person[i];
        if (person < 0 || !lc.pe.persons.selected(person, scale)) return List.of();
        Ev e = lc.pe.world.events.get(p.ev[i]);
        Rng g = st.at(i);
        long recv = e.at + 2 + g.nextInt(120);
        String dedup = e.dataset() + "|" + e.table() + "|" + e.key + "|" + Kinds.get(p.kind[i]).code();
        long tid;
        String outcome;
        if (p.attach[i] >= 0) {
            tid = lc.tk.id[p.attach[i]];
            outcome = "attached";
        } else {
            tid = lc.tk.id[i];
            outcome = "ticket";
        }
        if (recv >= now) return List.of();
        List<Object[]> in = new ArrayList<>(2);
        long proc = recv + 1 + g.nextInt(30);
        in.add(new Object[]{recv, e.dataset(), e.table(), e.key, dedup, e.at, proc < now ? proc : null, tid == 0 ? "attached" : outcome,
                tid == 0 ? null : tid});
        if (lc.tk.dupId[i] > 0) {
            long r2 = lc.tk.dupAt[i] - 1;
            in.add(new Object[]{r2, e.dataset(), e.table(), e.key, dedup, e.at, r2 + 1 < now ? r2 + 1 : null, "ticket", (long) lc.tk.dupId[i]});
        } else if (g.chance(0.01)) {
            long r2 = recv + 30 + g.nextInt(600);
            if (r2 < now) in.add(new Object[]{r2, e.dataset(), e.table(), e.key, dedup, e.at, r2 + 1 < now ? r2 + 1 : null, "duplicate", null});
        }
        return in;
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("inbound_events", "outcome", "duplicate"), Aggregate.countEq("outbox", "status", "failed"));
    }
}
