package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.random.RandomStreams;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Модуль {@code chat} (расширение выпуска, идёт после прежних): чат матчей и кланов поверх уже записанных таблиц
 * прогона ({@code matches}, {@code participants}, {@code reports}, {@code sanctions}, {@code sessions}, кланы, игроки) —
 * читает их из папки выпуска, модели прежних модулей не трогает, потоки — только {@code chat.*}. Кладёт в мир для
 * {@code moderation}: прочитанное ({@link Published}), повтор порогов ({@link Replay}) и улики ({@link Evidence}).
 */
public final class ChatModule implements Module {
    public static final String NAME = "chat";
    static final Key<ChatStats> STATS = Key.of("gam.chat.stats");
    /** Доля автоматических немот — дружеская перепалка (заложено). */
    static final double BANTER = 0.03;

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
        return ChatSchema.TABLES;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Path dir = ctx.config().out();
        Published p = Published.read(dir, ctx.period().startEpoch(), ctx.period().nowEpoch());
        ctx.log("chat: прочитано — игроков " + p.players + ", жалоб " + p.reports + ", санкций " + p.sanctions + ", сигналов "
                + p.detections + ", языков " + p.languages.size());
        Replay rp = new Replay(p);
        Phrases ph = Phrases.load();
        Evidence ev = new Evidence(p.reports);
        int banter = plantBanter(ctx, p, rp, ev);
        ChatStats st = new ChatStats();
        MatchChat mc = new MatchChat(p, ph, ev, st, ctx.streams());
        mc.run(dir, ctx.streamSink("chat_messages"));
        ctx.close("chat_messages");
        ctx.log("chat: строк матчей " + st.lines + " (набранных " + st.typed + ", быстрых " + st.quick + "), улик " + st.evidence
                + " (дописано " + st.forced + "), не доставлено фильтром " + st.blocked + ", под немотой " + st.muted
                + ", шаблонов " + ph.templates() + ", перепалок заложено " + banter);
        ClanChat cc = new ClanChat(p, ph, ev, st, ctx.streams(), mc.sharerLines);
        cc.run(dir, ctx.streamSink("clan_messages"));
        ctx.close("clan_messages");
        ctx.log("chat: сообщений кланов " + st.clanLines + " в " + st.clanSessions + " сессиях; второй человек — " + st.clanShadow);
        ctx.put(Published.KEY, p);
        ctx.put(Replay.KEY, rp);
        ctx.put(Evidence.KEY, ev);
        ctx.put(STATS, st);
    }

    /**
     * Заложено: ≈ 3 % автоматических немот — дружеская перепалка (у жалоб дела улика — шутливая строка); не меньше трёх,
     * если немот хватает. Код {@code friendly_mute} — номер санкции.
     */
    static int plantBanter(GenContext ctx, Published p, Replay rp, Evidence ev) {
        RandomStreams.Stream s = ctx.stream("chat.banter");
        boolean[] chosen = new boolean[rp.cases()];
        List<Integer> mutes = new ArrayList<>();
        int n = 0;
        for (int c = 0; c < rp.cases(); c++) {
            int sn = rp.cSanction.get(c);
            if (sn < 0 || p.sKind[sn] != Published.CHAT_MUTE) continue;
            mutes.add(c);
            if (s.unit(sn + 1L) < BANTER) {
                chosen[c] = true;
                n++;
            }
        }
        for (int i = 0; i < mutes.size() && n < 3; i++) {
            if (!chosen[mutes.get(i)]) {
                chosen[mutes.get(i)] = true;
                n++;
            }
        }
        for (int r = 0; r < p.reports; r++) if (chosen[rp.caseOf[r]] && p.repReason[r] == Published.TOXICITY) ev.banter[r] = true;
        for (int c : mutes) if (chosen[c]) ctx.planted().add("friendly_mute", rp.cSanction.get(c) + 1L);
        return n;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        ChatStats st = ctx.get(STATS);
        Published p = ctx.get(Published.KEY);
        Evidence ev = ctx.get(Evidence.KEY);
        long tox = 0, seen = 0;
        for (int r = 0; r < p.reports; r++) {
            if (p.repReason[r] == Published.TOXICITY) tox++;
            if (ev.seen[r]) seen++;
        }
        st.report(report, ctx.profile().code().equals("full"), tox, seen, p.reports);
    }

    @Override
    public List<Aggregate> aggregates() {
        List<Aggregate> a = new ArrayList<>();
        for (String c : Evidence.CHANNELS) a.add(Aggregate.countEq("chat_messages", "channel", c));
        for (String f : Evidence.FILTERS) a.add(Aggregate.countEq("chat_messages", "filter", f));
        for (String s : Evidence.STATUSES) a.add(Aggregate.countEq("chat_messages", "status", s));
        a.add(Aggregate.countEq("chat_messages", "language", "ru"));
        a.add(Aggregate.sum("chat_messages", "score"));
        a.add(Aggregate.min("chat_messages", "at"));
        a.add(Aggregate.max("chat_messages", "at"));
        for (String f : Evidence.FILTERS) a.add(Aggregate.countEq("clan_messages", "filter", f));
        for (String s : Evidence.STATUSES) a.add(Aggregate.countEq("clan_messages", "status", s));
        a.add(Aggregate.countEq("clan_messages", "language", "ru"));
        a.add(Aggregate.sum("clan_messages", "score"));
        a.add(Aggregate.distinct("clan_messages", "clan_id"));
        return a;
    }
}
