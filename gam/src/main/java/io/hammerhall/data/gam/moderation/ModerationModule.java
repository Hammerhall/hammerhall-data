package io.hammerhall.data.gam.moderation;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.chat.Evidence;
import io.hammerhall.data.gam.chat.Published;
import io.hammerhall.data.gam.chat.Replay;
import io.hammerhall.data.gam.chat.Tsv;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.gam.moderation.ModerationSchema.*;

/**
 * Модуль {@code moderation} (расширение, после {@code chat}): дела модерации поверх выпущенных жалоб и санкций — повтор
 * правила порогов ({@link Replay}), а не выдумка: каждая санкция выпуска закрывает ровно одно дело (по жалобам, античит,
 * платежи), каждая снятая — ещё и дело обжалования; новых санкций нет. Сверху — люди: проактивные дела по строкам,
 * не доставленным фильтром (без санкций), просмотр обжалований, выборочная проверка ≈ 5 % автоматических решений.
 * Плюс проверки чеков платформ по выпущенным покупкам. Потоки — только {@code moderation.*}; вход — таблицы прогона.
 */
public final class ModerationModule implements Module {
    public static final String NAME = "moderation";
    static final Key<Stats> STATS = Key.of("gam.moderation.stats");
    static final int DAY = 86_400;
    static final double SPOT = 0.05;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("chat");
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    /** Счёт для самопроверок. */
    static final class Stats {
        long cases, actions, caseReports, receipts, afterNow, openStale, sanctionCases, sanctionBad, appealCases,
                appealBad, spotChecks, spotFalse, spotBanter, banterCases, receiptBad, doubleGrant, doubleValid, proactive,
                proactiveOpen, pending;
        final long[] byKind = new long[KINDS.length];
        long[] agreeN = new long[2], agreeOk = new long[2];
        final List<Long> weekday = new ArrayList<>(), weekend = new ArrayList<>();
        final List<String> examples = new ArrayList<>();
        long cheatingWhileBanned, replayMismatch;
        int discordantId;

        void example(String s) {
            if (examples.size() < 8) examples.add(s);
        }
    }

    private Published p;
    private Replay rp;
    private Evidence ev;
    private Shop shop;
    private Staff staff;
    private Map<String, List<String>> notes;
    private final Js js = new Js();
    private final Stats st = new Stats();
    private RandomStreams.Stream sReview, sSpot, sAction, sReceipt;
    // жалобы по делу повтора (CSR) и сигналы по игроку (CSR, по моменту)
    private int[] repOff, repList, detOff, detList;
    // строки фильтра по группе (CSR)
    private int[] blkOff, blkList;

    @Override
    public void generate(GenContext ctx) throws IOException {
        Path dir = ctx.config().out();
        p = ctx.get(Published.KEY);
        rp = ctx.get(Replay.KEY);
        ev = ctx.get(Evidence.KEY);
        shop = Shop.read(dir);
        notes = notes();
        long now = p.now;
        sReview = ctx.stream("moderation.review");
        sSpot = ctx.stream("moderation.spot");
        sAction = ctx.stream("moderation.action");
        sReceipt = ctx.stream("moderation.receipt");
        staff = Staff.build(Staff.count(ctx.profile().scale()), ctx.stream("moderation.staff"), ctx.period().from(),
                LocalDate.ofEpochDay(Math.floorDiv(now, DAY)), p.yule);
        st.discordantId = staff.discordant() + 1;
        ctx.planted().add("discordant_moderator", st.discordantId);
        writeModerators(ctx.sink("moderators"));
        ctx.close("moderators");

        index();
        Book b = new Book();
        int[] caseOfSanction = new int[p.sanctions];
        Arrays.fill(caseOfSanction, -1);
        reportCases(b, caseOfSanction);
        anticheat(b, caseOfSanction);
        payments(b, caseOfSanction);
        proactive(b);
        appeals(b, caseOfSanction);
        spotChecks(b);
        long base = Long.MAX_VALUE;
        for (int i = 0; i < b.size(); i++) base = Math.min(base, b.opened.get(i));
        b.assignIds(base);
        st.cheatingWhileBanned = rp.cheatingWhileBanned;
        st.replayMismatch = rp.thresholdWithoutSanction + rp.sanctionWithoutThreshold;
        writeCases(b, ctx.streamSink("moderation_cases"));
        ctx.close("moderation_cases");
        writeCaseReports(b, ctx.streamSink("case_reports"));
        ctx.close("case_reports");
        writeActions(b, ctx.streamSink("moderation_actions"));
        ctx.close("moderation_actions");
        writeReceipts(ctx.streamSink("receipt_checks"));
        ctx.close("receipt_checks");
        ctx.put(STATS, st);
        ctx.log("moderation: дел " + st.cases + " " + Arrays.toString(st.byKind) + ", действий " + st.actions + ", проверок чеков "
                + st.receipts + ", сотрудников " + staff.n + ", выборочных проверок " + st.spotChecks);
    }

    // ---------------------------------------------------------------- справочное

    private static Map<String, List<String>> notes() throws IOException {
        Map<String, List<String>> m = new LinkedHashMap<>();
        try (InputStream in = ModerationModule.class.getResourceAsStream("notes.tsv")) {
            if (in == null) throw new IOException("нет ресурса moderation/notes.tsv");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] f = line.split("\t", -1);
                if (f.length != 2) throw new IOException("notes.tsv: не «ключ<TAB>текст»: " + line);
                for (char c : f[1].toCharArray()) {
                    if (c == '"' || c == '\\' || c == '«' || c == '»') throw new IOException("notes.tsv: недопустимый знак: " + line);
                }
                if (io.hammerhall.data.core.check.PublicNames.isInternal(f[1])) throw new IOException("notes.tsv: внутреннее имя");
                m.computeIfAbsent(f[0], k -> new ArrayList<>()).add(f[1]);
            }
        }
        return m;
    }

    private String note(String key, Rng r) {
        List<String> l = notes.get(key);
        if (l == null) throw new IllegalStateException("нет заметки " + key);
        return r.pick(l);
    }

    /** Жалобы по делу повтора и сигналы по игроку — CSR. */
    private void index() {
        int nc = rp.cases();
        repOff = new int[nc + 1];
        for (int r = 0; r < p.reports; r++) repOff[rp.caseOf[r] + 1]++;
        for (int c = 0; c < nc; c++) repOff[c + 1] += repOff[c];
        repList = new int[p.reports];
        int[] fill = Arrays.copyOf(repOff, nc);
        for (int r = 0; r < p.reports; r++) repList[fill[rp.caseOf[r]]++] = r;
        detOff = new int[p.players + 1];
        for (int d = 0; d < p.detections; d++) detOff[p.dPlayer[d]]++;
        for (int i = 0; i < p.players; i++) detOff[i + 1] += detOff[i];
        detList = new int[p.detections];
        int[] f2 = Arrays.copyOf(detOff, p.players);
        for (int d = 0; d < p.detections; d++) detList[f2[p.dPlayer[d] - 1]++] = d;
        // сигналы игрока — по моменту (id — по моменту, так и есть)
    }

    private void writeModerators(TableSink s) throws IOException {
        for (int i = 0; i < staff.n; i++) {
            s.add(i + 1, staff.code[i], staff.callSign[i], staff.en[i] ? "en" : "ru", SHIFTS[staff.shift[i]], staff.hired[i],
                    staff.left[i]);
        }
    }

    // ---------------------------------------------------------------- дела

    private void reportCases(Book b, int[] caseOfSanction) {
        for (int c = 0; c < rp.cases(); c++) {
            int state = rp.cState.get(c), reason = rp.cReason.get(c), sn = rp.cSanction.get(c);
            long closed = state == Replay.OPEN ? 0 : rp.cClosed.get(c);
            int outcome = state == Replay.ACTIONED ? O_ACTIONED : state == Replay.EXPIRED ? O_EXPIRED : -1;
            int prio = reason == Published.TOXICITY || reason == Published.CHEATING ? 3 : 4;
            int i = b.add(K_REPORTS, rp.cPlayer.get(c), reason, rp.cOpened.get(c), closed, outcome, closed == 0 ? -1 : D_RULE,
                    sn, prio, rp.cCount.get(c), c);
            if (sn >= 0) caseOfSanction[sn] = i;
            boolean banter = false;
            for (int q = repOff[c]; q < repOff[c + 1]; q++) banter |= ev.banter[repList[q]];
            if (banter) {
                b.truth.set(i, V_FALSE);
                st.banterCases++;
            }
        }
    }

    /** Первый сильный сигнал игрока (от 700) не позже {@code upTo}; 0 — нет. */
    private long firstStrong(int player, long upTo) {
        for (int q = detOff[player - 1]; q < detOff[player]; q++) {
            int d = detList[q];
            if (p.dStrength[d] >= 700 && p.dAt[d] <= upTo) return p.dAt[d];
        }
        return 0;
    }

    private void anticheat(Book b, int[] caseOfSanction) {
        boolean[] permBanned = new boolean[p.players];
        for (int s = 0; s < p.sanctions; s++) {
            if (caseOfSanction[s] >= 0) continue;
            int kind = p.sKind[s], reason = p.sReason[s], pl = p.sPlayer[s];
            long t = p.sIssued[s];
            if (kind == Published.PERM_BAN) permBanned[pl - 1] = true;
            if (kind == Published.PERM_BAN && p.sWave[s] >= 0 && (reason == Published.S_CHEATING || reason == Published.S_BOTTING)) {
                long open = firstStrong(pl, t);
                int i = b.add(K_ANTICHEAT, pl, reason == Published.S_BOTTING ? R_BOTTING : Published.CHEATING, open == 0 ? t : open,
                        t, O_ACTIONED, D_ANTICHEAT, s, 2, 0, s);
                caseOfSanction[s] = i;
                b.truth.set(i, V_CORRECT);
            } else if (kind == Published.TEMP_BAN && reason == Published.S_CHEATING) {
                // сильный шум сигнала у честного игрока — блокировка сразу, снята по обжалованию
                int i = b.add(K_ANTICHEAT, pl, Published.CHEATING, t, t, O_ACTIONED, D_ANTICHEAT, s, 2, 0, s);
                caseOfSanction[s] = i;
                b.truth.set(i, V_FALSE);
            }
        }
        // ждут волны на «сейчас»: сильный сигнал без постоянной блокировки
        for (int pl = 1; pl <= p.players; pl++) {
            if (permBanned[pl - 1]) continue;
            long open = firstStrong(pl, p.now);
            if (open == 0) continue;
            b.add(K_ANTICHEAT, pl, Published.CHEATING, open, 0, -1, -1, -1, 2, 0, -1);
            st.pending++;
        }
    }

    private void payments(Book b, int[] caseOfSanction) {
        for (int s = 0; s < p.sanctions; s++) {
            if (caseOfSanction[s] >= 0) continue;
            int kind = p.sKind[s], reason = p.sReason[s], pl = p.sPlayer[s];
            long t = p.sIssued[s];
            if (kind == Published.PAYMENT_LOCK) {
                int i = b.add(K_PAYMENTS, pl, R_CHARGEBACK, t, t, O_ACTIONED, D_PAYMENTS, s, 2, 0, s);
                caseOfSanction[s] = i;
                b.truth.set(i, V_CORRECT);
            } else if (kind == Published.PERM_BAN && reason == Published.S_FRAUD) {
                long open = t;
                for (long[] g : shop.giftsOut.getOrDefault(pl, List.of())) if (g[2] <= t) open = Math.min(open, g[2]);
                int i = b.add(K_PAYMENTS, pl, R_FRAUD, open, t, O_ACTIONED, D_PAYMENTS, s, 2, 0, s);
                caseOfSanction[s] = i;
                b.truth.set(i, V_CORRECT);
            }
        }
    }

    /** Проактивные дела: не доставленные фильтром строки игрока за сутки (UTC) — одно дело. */
    private void proactive(Book b) {
        int n = ev.blockedLines();
        long[] key = new long[n];
        for (int i = 0; i < n; i++) {
            long day = Math.floorDiv(ev.blkAtMs.get(i) / 1000, DAY);
            key[i] = ((long) ev.blkPlayer.get(i) << 40) | ((day & 0xFFFF) << 24) | i;
            if (i >= (1 << 24)) throw new IllegalStateException("строк фильтра больше 2^24");
        }
        Arrays.sort(key);
        Tsv.Ints off = new Tsv.Ints();
        blkList = new int[n];
        long prev = -1;
        for (int q = 0; q < n; q++) {
            int i = (int) (key[q] & 0xFFFFFF);
            blkList[q] = i;
            long g = key[q] >>> 24;
            if (g != prev) off.add(q);
            prev = g;
        }
        off.add(n);
        blkOff = off.toArray();
        // внутри группы — по моменту
        for (int g = 0; g + 1 < blkOff.length; g++) {
            int a = blkOff[g], e = blkOff[g + 1];
            Integer[] idx = new Integer[e - a];
            for (int q = a; q < e; q++) idx[q - a] = blkList[q];
            Arrays.sort(idx, (x, y) -> Long.compare(ev.blkAtMs.get(x), ev.blkAtMs.get(y)) != 0
                    ? Long.compare(ev.blkAtMs.get(x), ev.blkAtMs.get(y)) : Integer.compare(x, y));
            for (int q = a; q < e; q++) blkList[q] = idx[q - a];
        }
        for (int g = 0; g + 1 < blkOff.length; g++) {
            int a = blkOff[g], e = blkOff[g + 1];
            int first = blkList[a], pl = ev.blkPlayer.get(first);
            boolean spam = false, severe = false, violation = false;
            for (int q = a; q < e; q++) {
                int k = ev.blkKind.get(blkList[q]);
                spam |= k == Evidence.K_LINK || k == Evidence.K_PHONE;
                severe |= k == Evidence.K_TOX3 || k == Evidence.K_LINK;
                violation |= Evidence.violation(k);
            }
            long opened = ev.blkAtMs.get(first) / 1000;
            Rng r = sReview.at(pl, opened, 1);
            long assigned = opened + staff.delay(opened, r, 1);
            long decided = assigned + 60 + r.nextInt(540);
            int truth = violation ? 0 : 1;
            int i = b.add(K_PROACTIVE, pl, spam ? R_SPAM : Published.TOXICITY, opened, 0, -1, -1, -1, severe ? 1 : 2, 0, g);
            b.truth.set(i, truth);
            if (assigned < p.now) {
                int m = staff.pick(assigned, !p.isRu(pl), r);
                b.assigned.set(i, assigned);
                b.moderator.set(i, m);
                if (decided < p.now) {
                    int v = staff.verdict(m, truth, 2, r);
                    b.closed.set(i, decided);
                    b.outcome.set(i, v == 0 ? O_REMOVED : O_DISMISSED);
                    b.decider.set(i, D_MODERATOR);
                    agree(m, v == truth);
                    delayStat(opened, assigned - opened);
                }
            }
            st.proactive++;
            if (b.closed.get(i) == 0) st.proactiveOpen++;
        }
    }

    private void agree(int m, boolean ok) {
        int k = m == staff.discordant() ? 1 : 0;
        st.agreeN[k]++;
        if (ok) st.agreeOk[k]++;
    }

    private void delayStat(long ready, long d) {
        List<Long> l = staff.slow(ready) ? st.weekend : st.weekday;
        if (l.size() < 200_000) l.add(d);
    }

    /** Дела обжалования: открыто = обжаловано, закрыто = снято (на «сейчас» не снято — открыто). */
    private void appeals(Book b, int[] caseOfSanction) {
        for (int s = 0; s < p.sanctions; s++) {
            if (p.sAppealed[s] == 0) continue;
            int pl = p.sPlayer[s];
            long opened = p.sAppealed[s], revoked = p.sRevoked[s];
            int reason = switch (p.sReason[s]) {
                case Published.S_CHEATING -> Published.CHEATING;
                case Published.S_TOXICITY -> Published.TOXICITY;
                case Published.S_AFK -> Published.AFK;
                case Published.S_SMURF -> Published.SMURF;
                case Published.S_BOTTING -> R_BOTTING;
                case Published.S_FRAUD -> R_FRAUD;
                default -> R_CHARGEBACK;
            };
            int i = b.add(K_APPEAL, pl, reason, opened, revoked, revoked == 0 ? -1 : O_OVERTURNED, revoked == 0 ? -1 : D_MODERATOR,
                    s, 2, 0, s);
            b.appealOf.set(i, caseOfSanction[s]);
            Rng r = sReview.at(s + 1L, 2);
            long assigned = opened + staff.delay(opened, r, 1);
            if (revoked != 0) assigned = Math.max(opened + 60, Math.min(assigned, revoked - 600));
            if (assigned < p.now && (revoked == 0 || assigned < revoked)) {
                int m = staff.pick(revoked == 0 ? assigned : revoked, !p.isRu(pl), r);
                b.assigned.set(i, assigned);
                b.moderator.set(i, m);
            }
            st.appealCases++;
        }
    }

    /** Выборочная проверка ≈ 5 % автоматических решений (и заложенные перепалки — не меньше трёх). */
    private void spotChecks(Book b) {
        int forced = 0;
        for (int i = 0; i < b.size(); i++) {
            int dec = b.decider.get(i);
            if (b.outcome.get(i) != O_ACTIONED || dec == D_MODERATOR) continue;
            int sn = b.sanction.get(i);
            Rng r = sSpot.at(sn + 1L);
            boolean banter = b.kind.get(i) == K_REPORTS && b.truth.get(i) == V_FALSE;
            boolean lucky = r.chance(SPOT);
            if (!lucky && !(banter && forced < 3)) continue;
            long t = b.closed.get(i) + staff.delay(b.closed.get(i), r, 3);
            if (t >= p.now) continue;
            if (!lucky) forced++;
            int truth = truth(b, i);
            int m = staff.pick(t, !p.isRu(b.player.get(i)), r);
            int v = staff.verdict(m, truth, 3, r);
            agree(m, v == truth);
            b.spot.set(i, t);
            b.spotModerator.set(i, m);
            b.spotVerdict.set(i, v);
            st.spotChecks++;
            if (v == V_FALSE) st.spotFalse++;
            if (banter && v == V_FALSE) st.spotBanter++;
        }
    }

    /** Правда о решении: перепалка и шум сигнала — зря; предупреждение за две и больше грубости уровня 2 — мягко. */
    private int truth(Book b, int i) {
        int t = b.truth.get(i);
        if (t >= 0) return t;
        if (b.kind.get(i) != K_REPORTS) return V_CORRECT;
        int c = b.src.get(i), sn = b.sanction.get(i);
        if (p.sAppealed[sn] != 0) return V_FALSE;
        if (rp.cReason.get(c) == Published.TOXICITY && p.sKind[sn] == Published.WARNING) {
            int two = 0;
            for (int q = repOff[c]; q < repOff[c + 1]; q++) if (ev.evKind[repList[q]] == Evidence.K_TOX2) two++;
            if (two >= 2) return V_LENIENT;
        }
        return V_CORRECT;
    }

    // ---------------------------------------------------------------- запись дел и улик

    private void writeCases(Book b, TableSink s) throws IOException {
        for (int q = 0; q < b.size(); q++) {
            int i = b.byId[q];
            long closed = b.closed.get(i);
            String evd = evidence(b, i);
            int out = b.outcome.get(i), dec = b.decider.get(i), m = b.moderator.get(i), sn = b.sanction.get(i), ap = b.appealOf.get(i);
            if (dec != D_MODERATOR) m = -1;
            s.add(b.id[i], KINDS[b.kind.get(i)], b.player.get(i), REASONS[b.reason.get(i)], b.opened.get(i),
                    closed == 0 ? null : closed, out < 0 ? null : OUTCOMES[out], dec < 0 ? null : DECIDERS[dec],
                    m < 0 ? null : m + 1, sn < 0 ? null : sn + 1L, ap < 0 ? null : b.id[ap], (short) b.priority.get(i),
                    b.reports.get(i), evd);
            st.cases++;
            st.byKind[b.kind.get(i)]++;
            if (b.opened.get(i) >= p.now || closed >= p.now) st.afterNow++;
            if (b.kind.get(i) == K_REPORTS && closed == 0 && rp.cLastAt.get(b.src.get(i)) < p.now - Replay.WINDOW) {
                st.openStale++;
                st.example("дело " + b.id[i] + ": открыто без жалобы за 7 суток");
            }
            if (b.kind.get(i) != K_APPEAL && sn >= 0) {
                st.sanctionCases++;
                if (closed != p.sIssued[sn] || out != O_ACTIONED) {
                    st.sanctionBad++;
                    st.example("дело " + b.id[i] + ": закрыто не в момент санкции " + (sn + 1));
                }
            }
            if (b.kind.get(i) == K_APPEAL) {
                if (b.opened.get(i) != p.sAppealed[sn] || closed != p.sRevoked[sn] || ap < 0) st.appealBad++;
            }
        }
    }

    private String evidence(Book b, int i) {
        js.reset().obj();
        switch (b.kind.get(i)) {
            case K_REPORTS -> reportsEvidence(b, i);
            case K_PROACTIVE -> proactiveEvidence(b.src.get(i));
            case K_APPEAL -> sanctionJson(b.sanction.get(i));
            case K_ANTICHEAT -> signals(b.player.get(i), b.closed.get(i) == 0 ? p.now : b.closed.get(i),
                    b.sanction.get(i) < 0 ? -1 : p.sWave[b.sanction.get(i)], 5);
            default -> paymentsEvidence(b, i);
        }
        return js.endObj().done();
    }

    private void reportsEvidence(Book b, int i) {
        int c = b.src.get(i), reason = rp.cReason.get(c);
        int a = repOff[c], e = repOff[c + 1];
        js.str("reason", Published.REASONS[reason]).num("reports_total", e - a).arr("reports");
        for (int q = Math.max(a, e - 3); q < e; q++) {
            int r = repList[q];
            js.obj().num("report_id", r + 1L).num("match_id", p.repMatch[r]).num("reporter_id", p.repReporter[r])
                    .num("reported_at", p.repAt[r]).str("mode", Published.MODES[ev.mode[r]])
                    .str("match_score", ev.s1[r] + ":" + ev.s2[r]).num("target_team", ev.targetTeam[r])
                    .str("target_result", Published.RESULTS[ev.targetResult[r]]).bool("same_team", ev.sameTeam[r])
                    .bool("friends", ev.friends[r]).bool("same_clan", ev.sameClan[r]);
            switch (reason) {
                case Published.TOXICITY -> {
                    js.num("loss_streak", ev.streak[r]).obj("line").num("seq", ev.evSeq[r])
                            .str("channel", Evidence.CHANNELS[ev.evChannel[r]]).num("at", ev.evAtMs[r] / 1000)
                            .num("ms", ev.evAtMs[r] % 1000).str("text", ev.evText[r]).str("filter", Evidence.FILTERS[ev.evFilter[r]])
                            .numOrNull("score", ev.evScore[r]).endObj();
                }
                case Published.AFK -> js.numOrNull("left_minute", ev.leftMinute[r]);
                case Published.CHEATING -> js.num("kills", ev.kills[r]).num("deaths", ev.deaths[r]).num("accuracy", ev.accuracy[r])
                        .num("headshots", ev.headshots[r]);
                case Published.GRIEFING -> js.num("deaths", ev.deaths[r]).num("damage", ev.damage[r]);
                default -> js.num("kills", ev.kills[r]).num("deaths", ev.deaths[r]).num("matches_before", ev.matchesBefore[r])
                        .num("account_age_days", Math.max(0, (p.repAt[r] - p.created[b.player.get(i) - 1]) / DAY));
            }
            js.endObj();
        }
        js.endArr();
        if (reason == Published.CHEATING) {
            long to = b.closed.get(i) == 0 ? p.now : b.closed.get(i);
            js.arr("signals");
            int pl = b.player.get(i), shown = 0;
            for (int q = detOff[pl - 1]; q < detOff[pl] && shown < 3; q++) {
                int d = detList[q];
                if (p.dAt[d] < b.opened.get(i) - Replay.WINDOW || p.dAt[d] > to) continue;
                signal(d);
                shown++;
            }
            js.endArr();
        }
    }

    private void signal(int d) {
        js.obj().num("detection_id", d + 1L).numOrNull("match_id", p.dMatch[d] == 0 ? -1 : p.dMatch[d])
                .str("signal", Published.SIGNALS[p.dSignal[d]]).num("strength", p.dStrength[d]).num("at", p.dAt[d]).endObj();
    }

    private void signals(int pl, long to, int wave, int max) {
        js.numOrNull("wave", wave);
        int total = 0;
        for (int q = detOff[pl - 1]; q < detOff[pl]; q++) if (p.dAt[detList[q]] <= to) total++;
        js.num("signals_total", total).arr("signals");
        int shown = 0;
        // последние до решения
        for (int q = detOff[pl] - 1; q >= detOff[pl - 1] && shown < max; q--) {
            int d = detList[q];
            if (p.dAt[d] > to) continue;
            signal(d);
            shown++;
        }
        js.endArr();
    }

    private void proactiveEvidence(int g) {
        int a = blkOff[g], e = blkOff[g + 1];
        js.num("lines_total", e - a).arr("lines");
        for (int q = a; q < Math.min(e, a + 3); q++) {
            int x = blkList[q];
            long ms = ev.blkAtMs.get(x);
            js.obj();
            if (ev.blkMatch.get(x) != 0) {
                js.str("source", "match").num("match_id", ev.blkMatch.get(x)).num("seq", ev.blkSeq.get(x))
                        .str("channel", Evidence.CHANNELS[ev.blkChannel.get(x)]);
            } else {
                js.str("source", "clan").num("clan_message_id", ev.blkClanMsg.get(x));
            }
            js.num("at", ms / 1000).num("ms", ms % 1000).str("text", ev.blkText.get(x)).numOrNull("score", ev.blkScore.get(x)).endObj();
        }
        js.endArr();
    }

    private void sanctionJson(int s) {
        js.num("sanction_id", s + 1L).str("kind", Published.SANCTION_KINDS[p.sKind[s]])
                .str("reason", Published.SANCTION_REASONS[p.sReason[s]]).num("issued_at", p.sIssued[s])
                .numOrNull("until", p.sUntil[s] == 0 ? -1 : p.sUntil[s]).num("appealed_at", p.sAppealed[s]);
    }

    private void purchase(int k) {
        js.obj().num("purchase_id", k + 1L).str("number", shop.number[k]).str("status", Shop.STATUSES[shop.status[k]])
                .str("amount", shop.amount[k]).str("currency", shop.currency[k]).str("method", shop.method[k])
                .num("created_at", shop.created[k]).numOrNull("refunded_at", shop.refunded[k] == 0 ? -1 : shop.refunded[k]).endObj();
    }

    private void paymentsEvidence(Book b, int i) {
        int pl = b.player.get(i), sn = b.sanction.get(i);
        long t = p.sIssued[sn];
        if (b.reason.get(i) == R_CHARGEBACK) {
            long bal = 0;
            List<Integer> ks = new ArrayList<>();
            for (long[] c : shop.chargebacks.getOrDefault(pl, List.of())) {
                if (c[1] <= t) {
                    ks.add((int) c[0]);
                    if (c[1] == t) bal = c[2];
                }
            }
            js.num("runes_balance", bal).arr("purchases");
            for (int k : ks) purchase(k);
            js.endArr();
        } else {
            int failed = 0;
            List<Integer> ok = new ArrayList<>();
            for (int k : shop.byPlayer.getOrDefault(pl, List.of())) {
                if (shop.created[k] > t) continue;
                if (shop.status[k] == Shop.FAILED) failed++;
                else ok.add(k);
            }
            js.num("failed_payments", failed).arr("purchases");
            for (int k : ok) purchase(k);
            js.endArr().arr("gifts");
            for (long[] g : shop.giftsOut.getOrDefault(pl, List.of())) {
                if (g[2] <= t) js.obj().num("to_player_id", g[0]).num("runes", g[1]).num("at", g[2]).endObj();
            }
            js.endArr();
        }
    }

    private void writeCaseReports(Book b, TableSink s) throws IOException {
        long[] caseId = new long[rp.cases()];
        for (int i = 0; i < b.size(); i++) if (b.kind.get(i) == K_REPORTS) caseId[b.src.get(i)] = b.id[i];
        for (int r = 0; r < p.reports; r++) {
            s.add(r + 1L, caseId[rp.caseOf[r]], rp.pos[r], rp.counted[r]);
            st.caseReports++;
        }
    }

    // ---------------------------------------------------------------- журнал

    private final Tsv.Longs aAt = new Tsv.Longs();
    private final Tsv.Ints aAction = new Tsv.Ints(), aActor = new Tsv.Ints(), aMod = new Tsv.Ints(), aVerdict = new Tsv.Ints();
    private final Tsv.Longs aReport = new Tsv.Longs(), aSanction = new Tsv.Longs();
    private final List<String> aNote = new ArrayList<>();

    private void act(long at, int action, int actor, int mod, long report, long sanction, int verdict, String note) {
        aAt.add(at);
        aAction.add(action);
        aActor.add(actor);
        aMod.add(mod);
        aReport.add(report);
        aSanction.add(sanction);
        aVerdict.add(verdict);
        aNote.add(note);
    }

    private void writeActions(Book b, TableSink s) throws IOException {
        int[] appealCase = new int[p.sanctions];
        Arrays.fill(appealCase, -1);
        for (int i = 0; i < b.size(); i++) if (b.kind.get(i) == K_APPEAL) appealCase[b.sanction.get(i)] = i;
        Integer[] order = new Integer[0];
        for (int q = 0; q < b.size(); q++) {
            int i = b.byId[q];
            aAt.clear();
            aAction.clear();
            aActor.clear();
            aMod.clear();
            aReport.clear();
            aSanction.clear();
            aVerdict.clear();
            aNote.clear();
            Rng r = sAction.at(b.id[i]);
            actions(b, i, r, appealCase);
            int n = aAt.size();
            if (order.length < n) order = new Integer[Math.max(n, order.length * 2)];
            for (int k = 0; k < n; k++) order[k] = k;
            Arrays.sort(order, 0, n, (x, y) -> aAt.get(x) != aAt.get(y) ? Long.compare(aAt.get(x), aAt.get(y)) : Integer.compare(x, y));
            int seq = 0;
            for (int k = 0; k < n; k++) {
                int x = order[k];
                long at = aAt.get(x);
                if (at >= p.now) continue;
                if (++seq > Short.MAX_VALUE) throw new IllegalStateException("действий в деле " + b.id[i] + " больше 32767");
                int mod = aMod.get(x), v = aVerdict.get(x);
                long rep = aReport.get(x), sn = aSanction.get(x);
                s.add(b.id[i], (short) seq, at, ACTIONS[aAction.get(x)], ACTORS[aActor.get(x)], mod < 0 ? null : mod + 1,
                        rep < 0 ? null : rep, sn < 0 ? null : sn, v < 0 ? null : VERDICTS[v], aNote.get(x));
                st.actions++;
            }
        }
    }

    private void actions(Book b, int i, Rng r, int[] appealCase) {
        int kind = b.kind.get(i), sn = b.sanction.get(i), mod = b.moderator.get(i);
        long opened = b.opened.get(i), closed = b.closed.get(i);
        switch (kind) {
            case K_REPORTS -> {
                int c = b.src.get(i);
                act(opened, A_OPENED, ACT_RULE, -1, -1, -1, -1, note("opened.reports", r));
                for (int q = repOff[c]; q < repOff[c + 1]; q++) {
                    int rep = repList[q];
                    act(p.repAt[rep], A_REPORT, ACT_RULE, -1, rep + 1L, -1, -1, null);
                }
                long banned = rp.cBannedAt.get(c);
                if (banned != 0) act(banned, A_THRESHOLD, ACT_RULE, -1, -1, -1, -1, note("threshold.banned", r));
                if (b.outcome.get(i) == O_ACTIONED) {
                    act(closed, A_THRESHOLD, ACT_RULE, -1, -1, -1, -1, note("threshold.reports", r));
                    act(closed, A_SANCTION, ACT_RULE, -1, -1, sn + 1L, -1, note("sanction." + Published.SANCTION_KINDS[p.sKind[sn]], r));
                } else if (b.outcome.get(i) == O_EXPIRED) {
                    act(closed, A_EXPIRED, ACT_RULE, -1, -1, -1, -1, note("expired.reports", r));
                }
            }
            case K_PROACTIVE -> {
                act(opened, A_OPENED, ACT_RULE, -1, -1, -1, -1, note("opened.proactive", r));
                if (b.assigned.get(i) != 0) act(b.assigned.get(i), A_ASSIGNED, ACT_MODERATOR, mod, -1, -1, -1, note("assigned.any", r));
                if (closed != 0) {
                    boolean removed = b.outcome.get(i) == O_REMOVED;
                    act(closed, removed ? A_REMOVED : A_DISMISSED, ACT_MODERATOR, mod, -1, -1, -1,
                            note(removed ? "removed." + removedKey(b.src.get(i)) : "dismissed." + dismissedKey(b.src.get(i)), r));
                }
            }
            case K_APPEAL -> {
                act(opened, A_OPENED, ACT_PLAYER, -1, -1, -1, -1, note("opened.appeal", r));
                if (b.assigned.get(i) != 0) act(b.assigned.get(i), A_ASSIGNED, ACT_MODERATOR, mod, -1, -1, -1, note("assigned.any", r));
                if (closed != 0) {
                    act(closed - 60 - r.nextInt(240), A_REVIEWED, ACT_MODERATOR, mod, -1, -1, -1, note("reviewed.appeal", r));
                    act(closed, A_OVERTURNED, ACT_MODERATOR, mod, -1, sn + 1L, -1, note("overturned.any", r));
                }
            }
            default -> {
                int actor = kind == K_ANTICHEAT ? ACT_ANTICHEAT : ACT_PAYMENTS;
                act(opened, A_OPENED, actor, -1, -1, -1, -1, note(kind == K_ANTICHEAT ? "opened.anticheat" : "opened.payments", r));
                if (b.outcome.get(i) == O_ACTIONED) {
                    act(closed, A_SANCTION, actor, -1, -1, sn + 1L, -1, note("sanction." + Published.SANCTION_KINDS[p.sKind[sn]], r));
                }
            }
        }
        if (b.spot.get(i) != 0) {
            int v = b.spotVerdict.get(i);
            act(b.spot.get(i), A_SPOT, ACT_MODERATOR, b.spotModerator.get(i), -1, -1, v, note("spot." + VERDICTS[v], r));
        }
        if (kind != K_APPEAL && sn >= 0 && p.sAppealed[sn] != 0) {
            act(p.sAppealed[sn], A_APPEAL, ACT_PLAYER, -1, -1, -1, -1, note("appeal.any", r));
            int ac = appealCase[sn];
            if (p.sRevoked[sn] != 0) {
                act(p.sRevoked[sn], A_OVERTURNED, ACT_MODERATOR, ac < 0 ? -1 : b.moderator.get(ac), -1, sn + 1L, -1,
                        note("overturned.any", r));
            }
        }
    }

    private String removedKey(int g) {
        boolean link = false, phone = false, threat = false, disc = false;
        for (int q = blkOff[g]; q < blkOff[g + 1]; q++) {
            int x = blkList[q], k = ev.blkKind.get(x);
            link |= k == Evidence.K_LINK;
            phone |= k == Evidence.K_PHONE;
            threat |= ev.blkText.get(x).contains("[угроза]");
            disc |= ev.blkText.get(x).contains("[дискриминация]");
        }
        return link ? "link" : phone ? "phone" : threat ? "threat" : disc ? "discrimination" : "tox";
    }

    private String dismissedKey(int g) {
        for (int q = blkOff[g]; q < blkOff[g + 1]; q++) if (ev.blkKind.get(blkList[q]) == Evidence.K_TRIGGER) return "trigger";
        return "other";
    }

    // ---------------------------------------------------------------- чеки платформ

    private void writeReceipts(TableSink s) throws IOException {
        Tsv.Longs at = new Tsv.Longs();
        Tsv.Ints pur = new Tsv.Ints(), res = new Tsv.Ints();
        for (int k = 0; k < shop.n; k++) {
            if (shop.receipt[k] == null) continue;
            Rng r = sReceipt.at(k + 1L);
            if (shop.status[k] == Shop.FAILED) {
                at.add(shop.completed[k]);
                pur.add(k);
                res.add(2);
                continue;
            }
            at.add(shop.completed[k]);
            pur.add(k);
            res.add(0);
            if (shop.grants[k] >= 2) {
                at.add(shop.secondGrant[k]);
                pur.add(k);
                res.add(0);
                st.doubleGrant++;
            } else if (r.chance(0.07)) {
                long t = shop.completed[k] + 2 + r.nextInt(39);
                if (t < p.now) {
                    at.add(t);
                    pur.add(k);
                    res.add(1);
                }
            }
        }
        int n = at.size();
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, (x, y) -> at.get(x) != at.get(y) ? Long.compare(at.get(x), at.get(y))
                : pur.get(x) != pur.get(y) ? Integer.compare(pur.get(x), pur.get(y)) : Integer.compare(x, y));
        int[] valid = new int[shop.n];
        for (int q = 0; q < n; q++) {
            int i = idx[q], k = pur.get(i), result = res.get(i);
            long t = at.get(i);
            Rng r = sReceipt.at(k + 1L, q);
            String json = response(k, result, t, r);
            s.add(q + 1L, k + 1L, shop.receipt[k], t, RECEIPT_RESULTS[result], json);
            st.receipts++;
            if (result == 0) valid[k]++;
            if (t < shop.created[k] || t >= p.now) st.receiptBad++;
        }
        for (int k = 0; k < shop.n; k++) {
            if (valid[k] == 2) st.doubleValid++;
            if (valid[k] > 2 || (valid[k] == 2) != (shop.grants[k] >= 2 && shop.receipt[k] != null)) st.receiptBad++;
        }
    }

    /** Ответ платформы: у консоли — snake_case и секунды, у телефона — camelCase и миллисекунды. */
    private String response(int k, int result, long t, Rng r) {
        String receipt = shop.receipt[k];
        boolean mobile = receipt.startsWith("MB-");
        js.reset().obj();
        String tx = Long.toHexString(sReceipt.at(k + 1L, -1).nextLong() | Long.MIN_VALUE);
        if (mobile) {
            js.str("receiptId", receipt).str("productId", shop.product(k, true)).num("purchaseTimeMillis", shop.created[k] * 1000 + 137 * (k % 7))
                    .str("orderId", "VGM." + tx.substring(0, 12)).num("purchaseState", result == 2 ? 1 : 0)
                    .num("consumptionState", result == 1 ? 1 : 0).bool("acknowledged", result != 2);
            if (result == 2) js.str("error", "PAYMENT_DECLINED");
        } else {
            js.str("receipt", receipt).str("status", result == 0 ? "ok" : result == 1 ? "already_consumed" : "invalid_receipt")
                    .str("product", shop.product(k, false)).num("quantity", 1).num("purchased_at", shop.created[k])
                    .str("transaction_id", tx).bool("consumed", result != 2);
            if (result == 2) js.str("error", "payment_declined");
        }
        return js.endObj().done();
    }

    // ---------------------------------------------------------------- самопроверки

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Stats s = ctx.get(STATS);
        Published pp = ctx.get(Published.KEY);
        Replay r = ctx.get(Replay.KEY);
        report.expect("moderation: повтор порогов по выпущенным жалобам = санкции выпуска", s.replayMismatch == 0,
                "несовпадений " + s.replayMismatch + (r.examples.isEmpty() ? "" : " " + r.examples) + "; порог cheating у "
                        + "заблокированного (без санкции) — " + s.cheatingWhileBanned);
        report.expect("moderation: каждая жалоба — ровно в одном деле", s.caseReports == pp.reports,
                "строк " + s.caseReports + " из " + pp.reports);
        report.expectNone("moderation: каждая санкция — ровно одно дело с её sanction_id, закрыто в момент выдачи",
                s.sanctionBad + Math.abs(s.sanctionCases - pp.sanctions), s.examples, "санкций " + pp.sanctions);
        long appealed = 0;
        for (int k = 0; k < pp.sanctions; k++) if (pp.sAppealed[k] != 0) appealed++;
        report.expectNone("moderation: у каждой обжалованной — дело appeal: открыто = обжалована, закрыто = снята",
                s.appealBad + Math.abs(s.appealCases - appealed), s.examples, "обжалований " + appealed);
        report.expectNone("moderation: ничего после «сейчас»", s.afterNow, s.examples, "");
        report.expectNone("moderation: открытые на «сейчас» дела по жалобам — с жалобой за последние 7 суток", s.openStale,
                s.examples, "");
        report.expectNone("moderation: чеки — двойное начисление ⇔ два valid, момент — после создания и до «сейчас»",
                s.receiptBad, s.examples, "чеков, погашенных дважды, " + s.doubleValid + " из " + s.doubleGrant);
        String kinds = "";
        for (int k = 0; k < KINDS.length; k++) kinds += (k == 0 ? "" : ", ") + KINDS[k] + " " + s.byKind[k];
        report.ok("moderation: дела по видам", kinds + "; проактивных открыто на «сейчас» " + s.proactiveOpen
                + ", ждут волны " + s.pending);
        double a0 = s.agreeN[0] == 0 ? 0 : (double) s.agreeOk[0] / s.agreeN[0], a1 = s.agreeN[1] == 0 ? 0 : (double) s.agreeOk[1] / s.agreeN[1];
        report.ok("moderation: заложено — перепалки, сотрудник вразрез, очередь в выходные",
                String.format(java.util.Locale.ROOT, "перепалок %d (проверено и признано зря %d); выборочных проверок %d, «зря» %d; "
                                + "согласие с правдой %.2f (%d) против %.2f у сотрудника %d (%d); первый просмотр — медиана %.1f ч в будни, "
                                + "%.1f ч в выходные и после «Йоля»", s.banterCases, s.spotBanter, s.spotChecks, s.spotFalse, a0,
                        s.agreeN[0], a1, s.discordantId, s.agreeN[1], median(s.weekday) / 3600.0, median(s.weekend) / 3600.0));
    }

    static double median(List<Long> l) {
        if (l.isEmpty()) return 0;
        long[] a = l.stream().mapToLong(Long::longValue).toArray();
        Arrays.sort(a);
        return a[a.length / 2];
    }

    @Override
    public List<Aggregate> aggregates() {
        List<Aggregate> a = new ArrayList<>();
        for (String k : KINDS) a.add(Aggregate.countEq("moderation_cases", "kind", k));
        for (String o : OUTCOMES) a.add(Aggregate.countEq("moderation_cases", "outcome", o));
        a.add(Aggregate.nulls("moderation_cases", "sanction_id"));
        a.add(Aggregate.sum("moderation_cases", "reports"));
        a.add(Aggregate.countEq("case_reports", "counted", "t"));
        for (String x : ACTIONS) a.add(Aggregate.countEq("moderation_actions", "action", x));
        for (String v : VERDICTS) a.add(Aggregate.countEq("moderation_actions", "verdict", v));
        for (String x : RECEIPT_RESULTS) a.add(Aggregate.countEq("receipt_checks", "result", x));
        a.add(Aggregate.distinct("moderation_actions", "moderator_id"));
        return a;
    }
}
