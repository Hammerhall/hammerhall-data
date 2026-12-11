package io.hammerhall.data.gam.chat;

import io.hammerhall.data.core.gen.Key;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.gam.chat.Published.AFK;
import static io.hammerhall.data.gam.chat.Published.CHEATING;
import static io.hammerhall.data.gam.chat.Published.DAY;
import static io.hammerhall.data.gam.chat.Published.SMURF;
import static io.hammerhall.data.gam.chat.Published.TOXICITY;

/**
 * Повтор правила порогов по выпущенным жалобам — дела модерации «по жалобам» (игрок × причина). Правило игры: у
 * игрока по причине помнятся моменты пяти последних жалоб; жалоба в пределах 7 суток от текущей — в счёт; на пороге (3 у
 * toxicity и afk, 4 у smurf, 5 у cheating — если игрок не заблокирован) — санкция, счёт обнуляется. Дело открывается
 * первой жалобой, закрывается санкцией на пороге или истекает через 7 суток без жалоб; открытое на «сейчас» — с жалобой
 * за последние 7 суток. Санкция на пороге берётся из выпуска ({@code sanctions}: тот же игрок, причина и момент) — повтор
 * сверяется с ней, а не придумывает новых; несовпадения считаются и проверяются самопроверкой.
 */
public final class Replay {
    public static final Key<Replay> KEY = Key.of("gam.chat.replay");
    public static final long WINDOW = 7L * DAY;
    /** Порог по причине жалобы; 0 — не наказывается (griefing). */
    public static final int[] THRESHOLD = {5, 3, 3, 0, 4};
    public static final int OPEN = 0, ACTIONED = 1, EXPIRED = 2;

    // по жалобе (номер = id − 1)
    public final int[] caseOf, pos;
    public final boolean[] counted;
    // дела по жалобам
    public final Tsv.Ints cPlayer = new Tsv.Ints(), cReason = new Tsv.Ints(), cFirst = new Tsv.Ints(), cLast = new Tsv.Ints(),
            cCount = new Tsv.Ints(), cSanction = new Tsv.Ints(), cState = new Tsv.Ints();
    /** Открыто, последняя жалоба, закрыто (0 — открыто на «сейчас»), порог у заблокированного (cheating; 0 — нет). */
    public final Tsv.Longs cOpened = new Tsv.Longs(), cLastAt = new Tsv.Longs(), cClosed = new Tsv.Longs(),
            cBannedAt = new Tsv.Longs();
    /** Дело, закрытое санкцией (по номеру санкции); −1 — санкция не по жалобам. */
    public final int[] caseOfSanction;
    /** Несовпадения повтора с выпуском: порог есть, санкции нет (кроме cheating у заблокированного) и наоборот. */
    public long thresholdWithoutSanction, sanctionWithoutThreshold, cheatingWhileBanned;
    public final List<String> examples = new ArrayList<>();

    public Replay(Published p) {
        int n = p.reports;
        caseOf = new int[n];
        pos = new int[n];
        counted = new boolean[n];
        caseOfSanction = new int[p.sanctions];
        Arrays.fill(caseOfSanction, -1);
        // санкции на пороге: (игрок, причина жалобы, момент) → номер
        Map<Long, Integer> atThreshold = new HashMap<>();
        for (int s = 0; s < p.sanctions; s++) {
            int r = thresholdReason(p.sKind[s], p.sReason[s], p.sWave[s]);
            if (r >= 0) atThreshold.put(key(p.sPlayer[s], r, p.sIssued[s]), s);
        }
        Map<Long, long[]> ring = new HashMap<>();
        Map<Long, int[]> ringRep = new HashMap<>();
        Map<Long, Integer> open = new HashMap<>();
        for (int k = 0; k < n; k++) {
            int player = p.repTarget[k], reason = p.repReason[k];
            long t = p.repAt[k];
            long rk = ((long) player << 3) | reason;
            Integer cs = open.get(rk);
            if (cs != null && t - cLastAt.get(cs) >= WINDOW) {
                close(cs, EXPIRED, cLastAt.get(cs) + WINDOW);
                open.remove(rk);
                cs = null;
            }
            if (cs == null) {
                cs = cPlayer.size();
                cPlayer.add(player);
                cReason.add(reason);
                cFirst.add(k);
                cLast.add(k);
                cCount.add(0);
                cSanction.add(-1);
                cState.add(OPEN);
                cOpened.add(t);
                cLastAt.add(t);
                cClosed.add(0);
                cBannedAt.add(0);
                open.put(rk, cs);
            }
            caseOf[k] = cs;
            cCount.a[cs]++;
            pos[k] = cCount.a[cs];
            cLast.a[cs] = k;
            cLastAt.a[cs] = Math.max(cLastAt.a[cs], t);
            // счёт — как у игры: пять последних моментов, в пределах 7 суток от текущей
            long[] a = ring.computeIfAbsent(rk, x -> new long[5]);
            int[] ar = ringRep.computeIfAbsent(rk, x -> new int[5]);
            System.arraycopy(a, 0, a, 1, 4);
            System.arraycopy(ar, 0, ar, 1, 4);
            a[0] = t;
            ar[0] = k;
            int c = 0;
            for (long x : a) if (x != 0 && t - x < WINDOW) c++;
            int th = THRESHOLD[reason];
            Integer s = atThreshold.get(key(player, reason, t));
            if (s != null && caseOfSanction[s] >= 0) s = null;
            if (th > 0 && c >= th && s != null) {
                for (int q = 0; q < 5; q++) if (a[q] != 0 && t - a[q] < WINDOW) counted[ar[q]] = true;
                cSanction.a[cs] = s;
                caseOfSanction[s] = cs;
                close(cs, ACTIONED, t);
                open.remove(rk);
                ring.remove(rk);
                ringRep.remove(rk);
            } else if (th > 0 && c >= th) {
                if (reason == CHEATING) {
                    cheatingWhileBanned++;
                    if (cBannedAt.a[cs] == 0) cBannedAt.a[cs] = t;
                } else {
                    thresholdWithoutSanction++;
                    if (examples.size() < 5) examples.add("жалоба " + (k + 1) + ": порог без санкции");
                }
            } else if (s != null) {
                sanctionWithoutThreshold++;
                if (examples.size() < 5) examples.add("санкция " + (s + 1) + ": без порога (счёт " + c + ")");
            }
        }
        for (int cs : open.values()) {
            long end = cLastAt.get(cs) + WINDOW;
            if (end < p.now) close(cs, EXPIRED, end);
        }
    }

    private void close(int cs, int state, long at) {
        cState.a[cs] = state;
        cClosed.a[cs] = at;
    }

    public int cases() {
        return cPlayer.size();
    }

    private static long key(int player, int reason, long t) {
        return ((t * 4_000_003L + player) << 3) ^ reason;
    }

    /** Причина жалобы, чья санкция на пороге — эта ({@code kind}, {@code reason} санкции); −1 — не по жалобам. */
    static int thresholdReason(int kind, int reason, int wave) {
        if (wave >= 0) return -1;
        return switch (reason) {
            case Published.S_TOXICITY -> kind == Published.WARNING || kind == Published.CHAT_MUTE ? TOXICITY : -1;
            case Published.S_AFK -> kind == Published.RANKED_BAN ? AFK : -1;
            case Published.S_SMURF -> kind == Published.WARNING ? SMURF : -1;
            case Published.S_CHEATING -> kind == Published.TEMP_BAN ? CHEATING : -1;
            default -> -1;
        };
    }
}
