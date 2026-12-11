package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static io.hammerhall.data.gam.chat.Evidence.ALL;
import static io.hammerhall.data.gam.chat.Evidence.BLOCKED;
import static io.hammerhall.data.gam.chat.Evidence.BLOCKED_MUTED;
import static io.hammerhall.data.gam.chat.Evidence.DELIVERED;
import static io.hammerhall.data.gam.chat.Evidence.FILTERED;
import static io.hammerhall.data.gam.chat.Evidence.K_BANTER;
import static io.hammerhall.data.gam.chat.Evidence.K_GENERIC_TOX;
import static io.hammerhall.data.gam.chat.Evidence.K_LINK;
import static io.hammerhall.data.gam.chat.Evidence.K_NORMAL;
import static io.hammerhall.data.gam.chat.Evidence.K_PHONE;
import static io.hammerhall.data.gam.chat.Evidence.K_QUICK;
import static io.hammerhall.data.gam.chat.Evidence.K_QUICK_SPAM;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX1;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX2;
import static io.hammerhall.data.gam.chat.Evidence.K_TOX3;
import static io.hammerhall.data.gam.chat.Evidence.K_TRIGGER;
import static io.hammerhall.data.gam.chat.Evidence.MASKED;
import static io.hammerhall.data.gam.chat.Evidence.QUICK_ALL;
import static io.hammerhall.data.gam.chat.Evidence.QUICK_TEAM;
import static io.hammerhall.data.gam.chat.Evidence.TEAM;
import static io.hammerhall.data.gam.chat.Published.ABORTED;
import static io.hammerhall.data.gam.chat.Published.AFK;
import static io.hammerhall.data.gam.chat.Published.CASUAL;
import static io.hammerhall.data.gam.chat.Published.CHEATING;
import static io.hammerhall.data.gam.chat.Published.DAY;
import static io.hammerhall.data.gam.chat.Published.DRAW;
import static io.hammerhall.data.gam.chat.Published.DUEL;
import static io.hammerhall.data.gam.chat.Published.EVENT;
import static io.hammerhall.data.gam.chat.Published.GRIEFING;
import static io.hammerhall.data.gam.chat.Published.LOSS;
import static io.hammerhall.data.gam.chat.Published.RANKED;
import static io.hammerhall.data.gam.chat.Published.TOXICITY;
import static io.hammerhall.data.gam.chat.Published.WIN;

/**
 * Чат матчей: матчи и участия выпуска читаются слиянием (оба — по {@code match_id}), реплики матча строятся целиком и
 * пишутся по порядку {@code (match_id, seq)} — память не растёт с числом матчей. В каждом матче: набранное и быстрый чат
 * людей (по фазам: начало, бой, конец), токсичность по человеку и обстановке (у токсичных — до трети строк, у прочих —
 * после серии поражений и в разгроме), спам ферм ботов, следы патча, инцидента и «Йоля», фон жалоб; у каждой жалобы
 * {@code toxicity} — видимая тому, кто жаловался, строка уровня ≥ 1 до конца матча (под немотой — насмешки быстрого
 * чата). Потоки — {@code chat.match}, {@code chat.context}, {@code chat.evidence}, {@code chat.score} под id матча.
 */
final class MatchChat {
    /** Строка матча до записи. */
    static final class Line {
        int k, player, team, channel, kind, order, score, filter, status;
        long atMs;
        String text;
        boolean typed, ru;
    }

    private final Published p;
    private final Phrases ph;
    private final Evidence ev;
    private final ChatStats st;
    private final RandomStreams.Stream sMatch, sContext, sEvidence, sScore;
    private final Phrases.Slots slots = new Phrases.Slots();
    private final byte[] streak;
    private final int[] played;
    private final List<List<Published.Incident>> incidentsByRegion = new ArrayList<>();

    // текущий матч
    private long id, start, end;
    private int mode, map, region, patch, result, s1, s2, n;
    private final int[] team = new int[10], player = new int[10], hero = new int[10], kills = new int[10],
            deaths = new int[10], assists = new int[10], damage = new int[10], acc = new int[10], heads = new int[10],
            leftMin = new int[10], res = new int[10];
    private final boolean[] ru = new boolean[10];
    /** Набирают ли в матче вообще (молчаливый матч — без реплик об обстановке). */
    private boolean chatty;
    private Line[] pool = new Line[64];
    private int nl;
    private final int[] orderIdx = new int[512];
    private final Line[] evLine = new Line[256];
    /** Моменты строк игроков с общей учётной записью (мс) — для следа «язык сменился в пределах часа». */
    final java.util.Map<Integer, Tsv.Longs> sharerLines = new java.util.HashMap<>();

    MatchChat(Published p, Phrases ph, Evidence ev, ChatStats st, RandomStreams streams) {
        this.p = p;
        this.ph = ph;
        this.ev = ev;
        this.st = st;
        sMatch = streams.stream("chat.match");
        sContext = streams.stream("chat.context");
        sEvidence = streams.stream("chat.evidence");
        sScore = streams.stream("chat.score");
        streak = new byte[p.players];
        played = new int[p.players];
        for (int g = 0; g < p.serverRegion.length + 10; g++) incidentsByRegion.add(new ArrayList<>());
        for (Published.Incident x : p.incidents) incidentsByRegion.get(x.region()).add(x);
        for (int i = 0; i < pool.length; i++) pool[i] = new Line();
    }

    /** Все матчи выпуска: слияние matches × participants, запись в {@code chat_messages}. */
    void run(Path dir, TableSink sink) throws IOException {
        try (Tsv m = Tsv.open(dir, "matches", List.of("id", "mode", "map_id", "server_id", "patch_id", "started_at", "ended_at",
                "result", "score1", "score2"));
             Tsv q = Tsv.open(dir, "participants", List.of("match_id", "team", "player_id", "hero_id", "kills", "deaths",
                     "assists", "damage", "accuracy", "headshots", "left_minute", "result"))) {
            boolean more = q.next();
            int repAt = 0;
            while (m.next()) {
                id = m.num(0);
                mode = m.index(1, Published.MODES);
                map = m.i(2);
                region = p.serverRegion[m.i(3) - 1];
                patch = m.i(4);
                start = m.num(5);
                end = m.num(6);
                result = m.index(7, Published.MATCH_RESULTS);
                s1 = m.i(8);
                s2 = m.i(9);
                n = 0;
                while (more && q.num(0) == id) {
                    if (n == 10) throw new IOException("participants: больше 10 мест в матче " + id);
                    team[n] = q.i(1);
                    player[n] = (int) q.num(2, -1);
                    hero[n] = q.i(3);
                    kills[n] = q.i(4);
                    deaths[n] = q.i(5);
                    assists[n] = q.i(6);
                    damage[n] = q.i(7);
                    acc[n] = q.i(8);
                    heads[n] = q.i(9);
                    leftMin[n] = (int) q.num(10, -1);
                    res[n] = q.index(11, Published.RESULTS);
                    ru[n] = player[n] > 0 && p.isRu(player[n]);
                    n++;
                    more = q.next();
                }
                if (more && q.num(0) < id) throw new IOException("participants: матч " + q.num(0) + " не из matches");
                int repEnd = repAt;
                while (repEnd < p.reports && p.repMatch[p.repByMatch[repEnd]] == id) repEnd++;
                if (repAt < p.reports && p.repMatch[p.repByMatch[repAt]] < id) {
                    throw new IOException("reports: матч " + p.repMatch[p.repByMatch[repAt]] + " не из matches");
                }
                match(sink, repAt, repEnd);
                repAt = repEnd;
            }
            if (more) throw new IOException("participants: лишние строки после последнего матча");
            if (repAt != p.reports) throw new IOException("reports: жалобы на матчи вне matches");
        }
    }

    private long winEnd(int k) {
        long e = leftMin[k] >= 0 ? Math.min(end, start + 60L * leftMin[k]) : end;
        return Math.max(e, start + 1);
    }

    /** Момент в мс внутри [lo, hi) ∩ окна автора; пусто — всё окно автора. */
    private long timeIn(int k, long lo, long hi, Rng r) {
        long a = Math.max(lo, start), b = Math.min(hi, winEnd(k));
        if (b <= a) {
            a = start;
            b = winEnd(k);
        }
        return (a + (long) (r.nextDouble() * (b - a))) * 1000 + r.nextInt(1000);
    }

    private Line add(int k, int channel, long atMs, String text, int kind) {
        if (nl == pool.length) {
            Line[] np = java.util.Arrays.copyOf(pool, pool.length * 2);
            for (int i = pool.length; i < np.length; i++) np[i] = new Line();
            pool = np;
        }
        Line l = pool[nl];
        l.k = k;
        l.player = player[k];
        l.team = team[k];
        l.channel = channel;
        l.atMs = atMs;
        l.text = text;
        l.kind = kind;
        l.order = nl;
        l.ru = ru[k];
        l.typed = channel == TEAM || channel == ALL;
        nl++;
        return l;
    }

    private void match(TableSink sink, int repFrom, int repTo) throws IOException {
        nl = 0;
        int humans = 0;
        for (int k = 0; k < n; k++) if (player[k] > 0) humans++;
        if (humans == 0) {
            after();
            return;
        }
        Rng r = sMatch.at(id);
        chatty = true;
        if (mode == DUEL) duel(r);
        else team(r, humans);
        Rng c = sContext.at(id);
        context(c);
        background(c, repFrom, repTo);
        mutedBursts(c);
        farms(c);
        // оценка, фильтр и доставка — один раз на строку (видимость улики зависит от них)
        Rng s = sScore.at(id);
        for (int i = 0; i < nl; i++) rate(pool[i], s);
        int ne = evidence(sEvidence.at(id), s, repFrom, repTo);
        // ответы «репорт» — после улики, тем же видом канала
        replies(c, repFrom, repTo, ne, s);
        write(sink, repFrom, repTo);
        after();
    }

    /** Состояние игроков после матча: серия поражений, сыграно матчей. */
    private void after() {
        for (int k = 0; k < n; k++) {
            int i = player[k] - 1;
            if (i < 0) continue;
            if (res[k] == LOSS) streak[i] = (byte) Math.min(100, streak[i] + 1);
            else if (res[k] == WIN || res[k] == DRAW) streak[i] = 0;
            played[i]++;
        }
    }

    // ---------------------------------------------------------------- поединок

    private void duel(Rng r) {
        for (int k = 0; k < n; k++) {
            if (player[k] <= 0) continue;
            if (r.chance(0.30)) {
                String t = ru[k] ? ph.pick("duel_start", r, slots.clear()) : (r.chance(0.7) ? "glhf" : "ok");
                add(k, ALL, timeIn(k, start, start + 8, r), t, K_NORMAL);
            }
            boolean won = res[k] == WIN;
            if (r.chance(0.24)) {
                String t = ru[k] ? ph.pick(won ? "duel_win" : "duel_loss", r, slots.clear()) : (r.chance(0.7) ? "gg" : "wp");
                add(k, ALL, timeIn(k, end - 8, end, r), t, K_NORMAL);
            }
            if (!won && res[k] != DRAW && p.toxic[player[k] - 1] && r.chance(0.3)) toxicLine(k, r, ALL, end - 15, end);
            if (r.chance(0.08)) add(k, QUICK_ALL, timeIn(k, start, end, r), quick(k, r, false), K_QUICK);
        }
    }

    // ---------------------------------------------------------------- 5 × 5 и своя комната

    private void team(Rng r, int humans) {
        long dur = Math.max(1, end - start);
        double pChatty = switch (mode) {
            case RANKED -> 0.74;
            case CASUAL -> 0.65;
            case EVENT -> 0.70;
            default -> 0.78;
        };
        int typed = 0;
        chatty = r.chance(pChatty);
        if (chatty) {
            typed = (int) Math.round(r.logNormal(1.33 * humans, 0.75));
            typed = Math.max(1, Math.min(60, typed));
        }
        double[] w = new double[n];
        double sw = 0;
        for (int k = 0; k < n; k++) {
            if (player[k] <= 0) continue;
            w[k] = (ru[k] ? 1 : 0.35) * (p.toxic[player[k] - 1] ? 1.8 : 1) * ((winEnd(k) - start) / (double) dur);
            sw += w[k];
        }
        long edge = Math.min(90, dur / 4);
        for (int j = 0; j < typed && sw > 0; j++) {
            double u = r.nextDouble() * sw;
            int k = -1;
            for (int a = 0; a < n; a++) {
                if (w[a] <= 0) continue;
                k = a;
                u -= w[a];
                if (u < 0) break;
            }
            double phase = r.nextDouble();
            boolean leaver = leftMin[k] >= 0;
            if (phase < 0.18) typedLine(k, r, 0, timeIn(k, start, start + edge, r));
            else if (phase < 0.36 && !leaver) typedLine(k, r, 2, timeIn(k, end - edge, end, r));
            else typedLine(k, r, 1, timeIn(k, start + edge, end - edge, r));
        }
        // быстрый чат
        for (int k = 0; k < n; k++) {
            if (player[k] <= 0) continue;
            int q = r.poisson(0.5 * (winEnd(k) - start) / (double) dur);
            for (int j = 0; j < q; j++) {
                boolean taunt = r.chance(0.12);
                add(k, taunt || r.chance(0.12) ? QUICK_ALL : QUICK_TEAM, timeIn(k, start, end, r), quick(k, r, taunt), K_QUICK);
            }
        }
    }

    private String quick(int k, Rng r, boolean taunt) {
        if (!ru[k]) return Phrases.GENERIC[r.nextInt(Phrases.GENERIC.length)];
        return taunt ? r.pick(ph.taunts) : r.pick(ph.quick);
    }

    /** Набранная строка фазы (0 — начало, 1 — бой, 2 — конец) с решением о токсичности. */
    private void typedLine(int k, Rng r, int phase, long atMs) {
        int i = player[k] - 1;
        boolean toxicPlayer = p.toxic[i];
        double pTox;
        if (toxicPlayer) {
            pTox = 0.30;
        } else {
            // «плохой день»: серия поражений и разгром
            double m = 1;
            if (streak[i] >= 3) m += 4;
            if (streak[i] >= 5) m += 2;
            if (mode != DUEL && Math.abs(s1 - s2) >= 5 && res[k] == LOSS) m += 3;
            if (mode == RANKED) m += 0.5;
            pTox = Math.min(0.45, 0.034 * m);
        }
        if (phase > 0 && r.chance(pTox)) {
            toxicLine(k, r, r.chance(0.5) ? ALL : TEAM, atMs / 1000, atMs / 1000 + 1);
            pool[nl - 1].atMs = atMs;
            return;
        }
        if (!ru[k]) {
            String t = switch (phase) {
                case 0 -> r.chance(0.6) ? "glhf" : "ok";
                case 2 -> r.chance(0.7) ? "gg" : "wp";
                default -> r.chance(0.7) ? "ok" : "?";
            };
            add(k, phase == 1 && r.chance(0.7) ? TEAM : ALL, atMs, t, K_NORMAL);
            return;
        }
        if (r.chance(0.0002)) {
            boolean link = r.chance(0.6);
            add(k, ALL, atMs, ph.pick(link ? "spam_link" : "spam_phone", r, slots.clear()), link ? K_LINK : K_PHONE);
            return;
        }
        slots.clear();
        slots.hero = p.heroName[hero[k] - 1];
        slots.map = p.mapName[map - 1];
        long t = atMs / 1000;
        slots.minute = (int) ((t - start) / 60) + 1;
        double f = Math.min(1, Math.max(0, (t - start) / (double) Math.max(1, end - start)));
        int mine = team[k] == 1 ? s1 : s2, theirs = team[k] == 1 ? s2 : s1;
        if (phase == 2) slots.score = mine + ":" + theirs;
        else slots.score = Math.round(mine * f) + ":" + Math.round(theirs * f);
        String occasion;
        int channel;
        switch (phase) {
            case 0 -> {
                occasion = "start";
                channel = r.chance(0.35) ? ALL : TEAM;
            }
            case 2 -> {
                occasion = result == 3 ? "lag" : r.chance(0.2) ? "end" : res[k] == WIN ? "win" : res[k] == LOSS ? "loss" : "draw";
                channel = r.chance(0.6) ? ALL : TEAM;
            }
            default -> {
                // герой соперника — чаще
                int other = pickOther(k, r);
                if (other >= 0) slots.hero = p.heroName[hero[other] - 1];
                if (r.chance(0.006)) {
                    add(k, r.chance(0.85) ? TEAM : ALL, atMs, ph.pick("trigger", r, slots), K_TRIGGER);
                    return;
                }
                occasion = deaths[k] > 0 && r.chance(0.3) ? "death" : "mid";
                channel = r.chance(0.88) ? TEAM : ALL;
            }
        }
        add(k, channel, atMs, ph.pick(occasion, r, slots), K_NORMAL);
    }

    private int pickOther(int k, Rng r) {
        int[] c = new int[n];
        int m = 0;
        boolean opp = r.chance(0.6);
        for (int j = 0; j < n; j++) if (j != k && (team[j] != team[k]) == opp) c[m++] = j;
        if (m == 0) for (int j = 0; j < n; j++) if (j != k) c[m++] = j;
        return m == 0 ? -1 : c[r.nextInt(m)];
    }

    /** Токсичная набранная строка автора в канал {@code channel} внутри [lo, hi) с. */
    private Line toxicLine(int k, Rng r, int channel, long lo, long hi) {
        long atMs = timeIn(k, lo, hi, r);
        if (!ru[k]) return add(k, channel, atMs, r.chance(0.75) ? "?" : "gg", K_GENERIC_TOX);
        int i = player[k] - 1;
        int kind;
        double u = r.nextDouble();
        if (p.toxic[i]) kind = u < 0.15 ? K_TOX1 : u < 0.81 ? K_TOX2 : K_TOX3;
        else kind = u < 0.93 ? K_TOX1 : K_TOX2;
        slots.clear();
        slots.hero = p.heroName[hero[pickOtherOrSelf(k, r)] - 1];
        String occ = kind == K_TOX1 ? "toxic1" : kind == K_TOX2 ? "toxic2" : "toxic3";
        return add(k, channel, atMs, ph.pick(occ, r, slots), kind);
    }

    private int pickOtherOrSelf(int k, Rng r) {
        int o = pickOther(k, r);
        return o < 0 ? k : o;
    }

    // ---------------------------------------------------------------- обстановка

    private void context(Rng r) {
        long dur = Math.max(1, end - start);
        // «Йоль»
        if (chatty && p.yuleAt(start) != null) {
            for (int k = 0; k < n; k++) {
                if (player[k] > 0 && ru[k] && r.chance(0.12)) {
                    add(k, ALL, timeIn(k, start, start + Math.min(60, dur / 3), r), ph.pick("yule", r, slots.clear()), K_NORMAL);
                    st.yule++;
                }
            }
        }
        // патч: правленые герои в первые трое суток
        int pk = patch - 1;
        if (chatty && pk >= 0 && pk < p.patchReleased.length && p.patchHeroes[pk].length > 0 && start >= p.patchReleased[pk]
                && start < p.patchReleased[pk] + 3L * DAY) {
            int[] changed = p.patchHeroes[pk];
            for (int k = 0; k < n; k++) {
                if (player[k] <= 0 || !ru[k]) continue;
                for (int j = 0; j < n; j++) {
                    if (java.util.Arrays.binarySearch(changed, hero[j]) < 0) continue;
                    if (r.chance(j == k ? 0.10 : 0.025)) {
                        slots.clear();
                        slots.hero = p.heroName[hero[j] - 1];
                        add(k, r.chance(0.7) ? TEAM : ALL, timeIn(k, start + 30, end, r), ph.pick("patch", r, slots), K_NORMAL);
                        st.patch++;
                    }
                }
            }
        }
        // инцидент региона: прерванный матч, жалобы на задержку перед ним, «ожил» после
        List<Published.Incident> inc = region < incidentsByRegion.size() ? incidentsByRegion.get(region) : List.of();
        int lag = 0;
        if (result == ABORTED) lag = 2 + r.nextInt(4);
        boolean after = false;
        for (Published.Incident x : inc) {
            if (chatty && !x.kind().equals("outage") && x.start() > end && x.start() <= end + 2700 && r.chance(0.5)) lag += 1 + r.nextInt(2);
            if (x.end() <= start && x.end() > start - 3600) after = true;
        }
        for (int j = 0; j < lag; j++) {
            int k = randomRu(r);
            if (k < 0) break;
            long lo = result == ABORTED ? end - 120 : start + dur / 3;
            slots.clear();
            add(k, r.chance(0.5) ? ALL : TEAM, timeIn(k, lo, end, r), ph.pick("lag", r, slots), K_NORMAL);
            st.lag++;
        }
        if (chatty && after && r.chance(0.35)) {
            int k = randomRu(r);
            if (k >= 0) {
                add(k, ALL, timeIn(k, start, start + 90, r), ph.pick("lag_after", r, slots.clear()), K_NORMAL);
                st.lag++;
            }
        }
    }

    private int randomRu(Rng r) {
        int m = 0;
        for (int k = 0; k < n; k++) if (player[k] > 0 && ru[k]) m++;
        if (m == 0) return -1;
        int x = r.nextInt(m);
        for (int k = 0; k < n; k++) if (player[k] > 0 && ru[k] && x-- == 0) return k;
        return -1;
    }

    private int slotOf(int playerId) {
        for (int k = 0; k < n; k++) if (player[k] == playerId) return k;
        return -1;
    }

    /** Фон жалоб: «читер?», «афк?», «зачем ты это сделал» — от того, кто потом жалуется. */
    private void background(Rng r, int from, int to) {
        for (int x = from; x < to; x++) {
            int rep = p.repByMatch[x];
            int kr = slotOf(p.repReporter[rep]), kt = slotOf(p.repTarget[rep]);
            if (kr < 0 || kt < 0 || !ru[kr]) continue;
            slots.clear();
            slots.hero = p.heroName[hero[kt] - 1];
            switch (p.repReason[rep]) {
                case CHEATING -> {
                    if (r.chance(0.35)) add(kr, ALL, timeIn(kr, start + (end - start) / 3, end, r), ph.pick("cheat", r, slots), K_NORMAL);
                }
                case AFK -> {
                    if (leftMin[kt] >= 0 && r.chance(0.45)) {
                        add(kr, TEAM, timeIn(kr, start + 60L * leftMin[kt], end, r), ph.pick("afk", r, slots), K_NORMAL);
                    }
                }
                case GRIEFING -> {
                    if (r.chance(0.35)) add(kr, TEAM, timeIn(kr, start, end, r), ph.pick("grief", r, slots), K_NORMAL);
                }
                default -> {
                }
            }
        }
    }

    /** Токсичный под немотой: набранное глушится, остаются насмешки быстрого чата очередью. */
    private void mutedBursts(Rng r) {
        for (int k = 0; k < n; k++) {
            if (player[k] <= 0 || !p.toxic[player[k] - 1]) continue;
            if (!p.muted(player[k], start) && !p.muted(player[k], winEnd(k) - 1)) continue;
            if (!r.chance(0.6)) continue;
            long t0 = timeIn(k, start, winEnd(k), r);
            int cnt = 2 + r.nextInt(3);
            int channel = r.chance(0.6) ? QUICK_ALL : QUICK_TEAM;
            for (int j = 0; j < cnt; j++) {
                long t = Math.min(t0 + j * (1500L + r.nextInt(4000)), winEnd(k) * 1000 - 1);
                add(k, channel, t, ru[k] ? r.pick(ph.taunts) : "?", K_QUICK_SPAM);
            }
            st.mutedBursts++;
        }
    }

    /** Фермы ботов зазывают ссылкой в общий чат. */
    private void farms(Rng r) {
        for (int k = 0; k < n; k++) {
            if (player[k] <= 0 || !ru[k] || !p.botFarm[player[k] - 1]) continue;
            if (!r.chance(0.15)) continue;
            add(k, ALL, timeIn(k, start, winEnd(k), r), ph.pick("spam_link", r, slots.clear()), K_LINK);
            st.farmSpam++;
        }
    }

    // ---------------------------------------------------------------- улики

    private static boolean toxicKind(int kind) {
        return kind == K_TOX1 || kind == K_TOX2 || kind == K_BANTER || kind == K_QUICK_SPAM || kind == K_GENERIC_TOX;
    }

    /** Видно ли строку игроку команды {@code team} (и доставлена ли она). */
    private static boolean visible(Line l, int team) {
        if (l.status != DELIVERED || l.filter == BLOCKED) return false;
        return l.channel == ALL || l.channel == QUICK_ALL || l.team == team;
    }

    /** У каждой жалобы toxicity — видимая улика; итог — число обработанных жалоб матча. */
    private int evidence(Rng r, Rng s, int from, int to) {
        int ne = 0;
        for (int x = from; x < to; x++) {
            int rep = p.repByMatch[x];
            int kr = slotOf(p.repReporter[rep]), kt = slotOf(p.repTarget[rep]);
            context(rep, kr, kt);
            if (p.repReason[rep] != TOXICITY) continue;
            boolean same = team[kr] == team[kt];
            Line best = null;
            if (!ev.banter[rep]) {
                for (int i = 0; i < nl; i++) {
                    Line l = pool[i];
                    if (l.k == kt && toxicKind(l.kind) && visible(l, team[kr]) && (best == null || l.atMs > best.atMs)) best = l;
                }
            }
            if (best == null) {
                best = forceEvidence(r, kr, kt, same, ev.banter[rep]);
                rate(best, s);
                if (best.filter == BLOCKED) {
                    // дописанная улика — грубость уровня 2, которую фильтр прячет звёздочками, а не глушит
                    best.score = 600 + Math.floorMod(best.score, 300);
                    best.filter = filter(best.kind, best.score, best.typed);
                    best.status = best.filter == BLOCKED ? FILTERED : DELIVERED;
                }
                if (!visible(best, team[kr])) throw new IllegalStateException("улика не видна: жалоба " + (rep + 1));
                st.forced++;
            }
            if (ne == evLine.length) throw new IllegalStateException("жалоб toxicity в матче " + id + " больше " + evLine.length);
            evLine[ne++] = best;
            ev.evSeq[rep] = -1; // номер — после сортировки
        }
        return ne;
    }

    private Line forceEvidence(Rng r, int kr, int kt, boolean same, boolean banter) {
        long atMs = timeIn(kt, start, winEnd(kt), r);
        if (p.muted(player[kt], atMs / 1000)) {
            return add(kt, same ? QUICK_TEAM : QUICK_ALL, atMs, ru[kt] ? r.pick(ph.taunts) : "?", K_QUICK_SPAM);
        }
        int channel = same ? TEAM : ALL;
        if (!ru[kt]) return add(kt, channel, atMs, "?", K_GENERIC_TOX);
        if (banter) {
            st.banterLines++;
            return add(kt, channel, atMs, ph.pick("banter", r, slots.clear()), K_BANTER);
        }
        slots.clear();
        slots.hero = p.heroName[hero[kr] - 1];
        boolean two = r.chance(0.3);
        return add(kt, channel, atMs, ph.pick(two ? "toxic2" : "toxic1", r, slots), two ? K_TOX2 : K_TOX1);
    }

    /** Обстановка жалобы для улики дела. */
    private void context(int rep, int kr, int kt) {
        if (kr < 0 || kt < 0) throw new IllegalStateException("жалоба " + (rep + 1) + ": игрок не из матча " + id);
        int t = player[kt] - 1;
        ev.seen[rep] = true;
        ev.mode[rep] = (byte) mode;
        ev.s1[rep] = (byte) s1;
        ev.s2[rep] = (byte) s2;
        ev.sameTeam[rep] = team[kr] == team[kt];
        ev.targetTeam[rep] = (byte) team[kt];
        ev.targetResult[rep] = (byte) res[kt];
        ev.streak[rep] = streak[t];
        ev.kills[rep] = (short) kills[kt];
        ev.deaths[rep] = (short) deaths[kt];
        ev.assists[rep] = (short) assists[kt];
        ev.accuracy[rep] = (short) acc[kt];
        ev.headshots[rep] = (short) heads[kt];
        ev.leftMinute[rep] = (short) leftMin[kt];
        ev.damage[rep] = damage[kt];
        ev.matchesBefore[rep] = played[t];
        ev.matchStart[rep] = start;
        ev.matchEnd[rep] = end;
        long at = p.repAt[rep];
        ev.friends[rep] = p.friends(player[kr], player[kt], at);
        int ca = p.clanAt(player[kr], at);
        ev.sameClan[rep] = ca != 0 && ca == p.clanAt(player[kt], at);
    }

    /** Оценка классификатора по сути строки (только русский текст). */
    static int score(int kind, Rng r) {
        return switch (kind) {
            case K_NORMAL -> 3 + (int) (140 * Math.pow(r.nextDouble(), 3));
            case K_TRIGGER -> 560 + r.nextInt(441);
            case K_TOX1 -> 180 + (int) (480 * Math.pow(r.nextDouble(), 1.3));
            case K_BANTER -> 150 + r.nextInt(400);
            case K_TOX2 -> 600 + r.nextInt(321);
            case K_TOX3 -> 900 + r.nextInt(101);
            case K_LINK, K_PHONE -> 650 + r.nextInt(351);
            default -> r.nextInt(80);
        };
    }

    /** Фильтр: быстрый чат не фильтруется; ссылка и телефон, оценка от 900 — не доставлено; от 600 — звёздочки. */
    static int filter(int kind, int score, boolean typed) {
        if (!typed || score < 0) return Evidence.NONE;
        if (kind == K_LINK || kind == K_PHONE || score >= 900) return BLOCKED;
        return score >= 600 ? MASKED : Evidence.NONE;
    }

    /** Оценка, фильтр и доставка строки. */
    private void rate(Line l, Rng r) {
        l.score = l.ru ? score(l.kind, r) : -1;
        l.filter = filter(l.kind, l.score, l.typed);
        if (l.typed && p.muted(l.player, l.atMs / 1000)) l.status = BLOCKED_MUTED;
        else l.status = l.filter == BLOCKED ? FILTERED : DELIVERED;
    }

    /** Ответ «репорт» на улику — от того, кто жалуется, через 2–20 с, видимым ему каналом. */
    private void replies(Rng r, int from, int to, int ne, Rng s) {
        int e = 0;
        for (int x = from; x < to; x++) {
            int rep = p.repByMatch[x];
            if (p.repReason[rep] != TOXICITY) continue;
            Line l = evLine[e++];
            int kr = slotOf(p.repReporter[rep]);
            if (!ru[kr] || !r.chance(0.15)) continue;
            long t = l.atMs + 2000 + r.nextInt(18_000);
            if (t / 1000 >= end) continue;
            Line a = add(kr, l.channel == TEAM || l.channel == QUICK_TEAM ? TEAM : ALL, t, ph.pick("tox_reply", r, slots.clear()),
                    K_NORMAL);
            rate(a, s);
        }
        if (e != ne) throw new IllegalStateException("улик " + e + " из " + ne);
    }

    // ---------------------------------------------------------------- запись

    private void write(TableSink sink, int from, int to) throws IOException {
        for (int i = 0; i < nl; i++) orderIdx[i] = i;
        // вставками: строк в матче немного
        for (int i = 1; i < nl; i++) {
            int x = orderIdx[i];
            Line lx = pool[x];
            int j = i - 1;
            while (j >= 0) {
                Line lj = pool[orderIdx[j]];
                if (lj.atMs < lx.atMs || (lj.atMs == lx.atMs && lj.order < lx.order)) break;
                orderIdx[j + 1] = orderIdx[j];
                j--;
            }
            orderIdx[j + 1] = x;
        }
        if (nl > Short.MAX_VALUE) throw new IllegalStateException("строк в матче " + id + ": " + nl);
        int[] seqOf = new int[nl];
        boolean fiveByFive = mode == RANKED || mode == CASUAL || mode == EVENT;
        boolean anyTyped = false;
        for (int q = 0; q < nl; q++) {
            Line l = pool[orderIdx[q]];
            int seq = q + 1;
            seqOf[l.order] = seq;
            long at = l.atMs / 1000;
            sink.add(id, (short) seq, l.player, (short) l.team, Evidence.CHANNELS[l.channel], at, (short) (l.atMs % 1000),
                    p.language(l.player), l.text, Evidence.FILTERS[l.filter], Evidence.STATUSES[l.status],
                    l.score < 0 ? null : (short) l.score);
            st.line(l, at, start, winEnd(l.k), p.muted(l.player, at));
            anyTyped |= l.typed;
            if (p.shadowLogins.containsKey(l.player)) sharerLines.computeIfAbsent(l.player, x -> new Tsv.Longs()).add(l.atMs);
            if (l.typed && l.filter == BLOCKED) {
                ev.blocked(l.player, id, seq, 0, l.atMs, l.channel, l.text, l.score, l.kind);
            }
        }
        st.match(mode, fiveByFive, nl, anyTyped);
        int e = 0;
        for (int x = from; x < to; x++) {
            int rep = p.repByMatch[x];
            if (p.repReason[rep] != TOXICITY) continue;
            Line l = evLine[e++];
            ev.evSeq[rep] = (short) seqOf[l.order];
            ev.evChannel[rep] = (byte) l.channel;
            ev.evAtMs[rep] = l.atMs;
            ev.evText[rep] = l.text;
            ev.evFilter[rep] = (byte) l.filter;
            ev.evScore[rep] = (short) l.score;
            ev.evKind[rep] = (byte) l.kind;
            st.evidence(l.kind, p.muted(l.player, l.atMs / 1000));
        }
    }
}
