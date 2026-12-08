package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.random.Rng;

import java.util.Arrays;

/**
 * Ход одной сессии плеера по настоящему времени (мс): события и отрезки (игра, остановка, реклама, пауза), из которых
 * потом строятся отсчёты. Сессия просмотра ({@link #play}): запрос → первый кадр (старт — логнормальный, у ТВ и на
 * сотовой дольше) → у бесплатного — реклама перед фильмом → игра {@code watched_min·60 ± 25 с} с паузами, перемотками,
 * пропуском заставки серии, остановками на подгрузку, сменами качества (подъём к верхней ступени в первые секунды,
 * провалы канала — вниз и обратно), рекламными паузами раз в 12–18 мин у бесплатного → конец. Позиция: досмотренный —
 * конец ≥ 90 % хронометража (не хватает — перемотка вперёд; длинный просмотр — пересмотр с начала перемоткой назад),
 * недосмотренный — < 90 %. Всё вместе укладывается до следующей сессии устройства (сначала урезаются паузы, затем
 * реклама, остановки, игра — до {@code watched_min·60 − 30 с}). Идущая на срез — обрезается срезом, без конца.
 * Неудачная сессия ({@link #attempt}): запрос → ошибка старта или уход до первого кадра.
 */
final class Timeline {
    // события
    static final byte REQUEST = 0, FIRST_FRAME = 1, PAUSE = 2, RESUME = 3, SEEK = 4, SKIP_INTRO = 5, STALL_START = 6,
            STALL_END = 7, QUALITY = 8, AD_START = 9, AD_END = 10, ERROR = 11, STILL_WATCHING = 12, NEXT_EPISODE = 13, END = 14;
    // отрезки
    static final byte S_PLAY = 0, S_STALL = 1, S_AD = 2, S_PAUSE = 3;
    // концы
    static final byte R_COMPLETED = 0, R_CREDITS = 1, R_NEXT = 2, R_STILL = 3, R_EXIT = 4, R_ERROR = 5;
    // ошибки
    static final byte E_EDGE = 0, E_HTTP = 1, E_DRM = 2, E_DECODER_INIT = 3, E_DECODER = 4, E_NETWORK = 5;
    static final long NULL = Long.MIN_VALUE;
    static final byte P_NONE = 0, P_ANSWERED = 1, P_UNANSWERED = 2;

    /** Вход сессии просмотра. */
    static final class In {
        long t0, deadline, cutoff;
        int watched, runtimeMs, startPos;
        boolean completed, transit, series, free;
        int platform, kind, network;
        int top;
        double startupFactor = 1, stallFactor = 1, bandwidth;
        double fatalError;
        byte fatalCode = E_NETWORK;
        boolean decoderBug;
        long outageAt = -1;
        byte prompt = P_NONE;
        boolean nextEpisode;
    }

    // ---------------------------------------------------------------- результат
    int ne;
    byte[] eKind = new byte[64];
    long[] eT = new long[64];
    int[] ePos = new int[64];
    byte[] eRend = new byte[64];
    long[] eVal = new long[64];
    byte[] eErr = new byte[64];

    int ns;
    byte[] sType = new byte[64];
    long[] sFrom = new long[64], sTo = new long[64];
    int[] sPos = new int[64];
    byte[] sRend = new byte[64];
    float[] sBw = new float[64];

    boolean ended;
    long endMs;
    int startupMs, startPos, endPos;
    long playMs, pauseMs, adMs, stallMs;
    int stalls, switches;
    double kbitMs;
    int topRend;
    byte endReason, errCode;
    long lastInteraction;
    double bandwidth;
    int[] ladder;
    long firstFrame;
    private int startIdx;

    private void reset() {
        ne = ns = 0;
        ended = false;
        playMs = pauseMs = adMs = stallMs = 0;
        stalls = switches = 0;
        kbitMs = 0;
        topRend = -1;
        endReason = errCode = -1;
        lastInteraction = -1;
        startupMs = -1;
        firstFrame = -1;
    }

    private void event(byte kind, long t, long pos, int rend, long val, int err) {
        if (ne == eKind.length) {
            int n = ne * 2;
            eKind = Arrays.copyOf(eKind, n);
            eT = Arrays.copyOf(eT, n);
            ePos = Arrays.copyOf(ePos, n);
            eRend = Arrays.copyOf(eRend, n);
            eVal = Arrays.copyOf(eVal, n);
            eErr = Arrays.copyOf(eErr, n);
        }
        eKind[ne] = kind;
        eT[ne] = t;
        ePos[ne] = (int) (pos / 1000);
        eRend[ne] = (byte) rend;
        eVal[ne] = val;
        eErr[ne] = (byte) err;
        ne++;
    }

    private void segment(byte type, long from, long to, long pos, int rend, double bw) {
        if (to <= from) return;
        if (ns == sType.length) {
            int n = ns * 2;
            sType = Arrays.copyOf(sType, n);
            sFrom = Arrays.copyOf(sFrom, n);
            sTo = Arrays.copyOf(sTo, n);
            sPos = Arrays.copyOf(sPos, n);
            sRend = Arrays.copyOf(sRend, n);
            sBw = Arrays.copyOf(sBw, n);
        }
        sType[ns] = type;
        sFrom[ns] = from;
        sTo[ns] = to;
        sPos[ns] = (int) pos;
        sRend[ns] = (byte) rend;
        sBw[ns] = (float) bw;
        ns++;
    }

    // ---------------------------------------------------------------- модель

    /** Медиана старта по платформе, мс (android, ios, android_tv, box, tvos, tizen, webos, web). */
    static final int[] STARTUP_MS = {1450, 1150, 2000, 1650, 1350, 2300, 2400, 1350};
    /** Остановок в минуту игры по сети (wifi, cellular, ethernet). */
    static final double[] STALL_RATE = {0.021, 0.13, 0.0065};
    /** Провалов канала в минуту по сети. */
    static final double[] DIP_RATE = {0.012, 0.07, 0.004};
    /** Пауз в минуту игры. */
    static final double PAUSE_RATE = 1 / 38.0;
    /** Перемоток в минуту игры. */
    static final double SEEK_RATE = 1 / 55.0;
    static final double P_SKIP_INTRO = 0.55;
    static final long MIN = 60_000L;

    /** Уход и ошибка до первого кадра и сессия, которая не сыграла: запрос → через {@code waitMs} ошибка или уход. */
    void attempt(long t0, long waitMs, int startPos, byte code, long cutoff) {
        reset();
        this.startPos = startPos;
        endPos = startPos;
        event(REQUEST, t0, startPos, -1, NULL, -1);
        long t = t0 + waitMs;
        if (t >= cutoff) {
            endMs = cutoff;
            return;
        }
        if (code >= 0) {
            event(ERROR, t, startPos, -1, NULL, code);
            errCode = code;
            endReason = R_ERROR;
        } else {
            endReason = R_EXIT;
        }
        event(END, t, startPos, -1, NULL, -1);
        ended = true;
        endMs = t;
    }

    // элементы по времени игры τ: вид, τ, длительность или значение
    private static final byte I_PAUSE = 0, I_STALL = 1, I_AD = 2, I_JUMP = 3, I_SKIP = 4, I_RUNG = 5, I_ERROR = 6;
    private int ni;
    private byte[] iKind = new byte[64];
    private long[] iTau = new long[64], iA = new long[64];

    private void item(byte kind, long tau, long a) {
        if (ni == iKind.length) {
            int n = ni * 2;
            iKind = Arrays.copyOf(iKind, n);
            iTau = Arrays.copyOf(iTau, n);
            iA = Arrays.copyOf(iA, n);
        }
        iKind[ni] = kind;
        iTau[ni] = tau;
        iA[ni] = a;
        ni++;
    }

    private void drop(int k) {
        ni--;
        for (int i = k; i < ni; i++) {
            iKind[i] = iKind[i + 1];
            iTau[i] = iTau[i + 1];
            iA[i] = iA[i + 1];
        }
    }

    private long sum(byte kind) {
        long s = 0;
        for (int i = 0; i < ni; i++) if (iKind[i] == kind) s += iA[i];
        return s;
    }

    // провалы канала: τ от, τ до, доля
    private int nd;
    private long[] dFrom = new long[16], dTo = new long[16];
    private double[] dF = new double[16];

    private double dipAt(long tau) {
        double f = 1;
        for (int i = 0; i < nd; i++) if (tau >= dFrom[i] && tau < dTo[i]) f = Math.min(f, dF[i]);
        return f;
    }

    /** Сессия просмотра. */
    void play(In in, Rng r) {
        reset();
        ni = 0;
        nd = 0;
        ladder = Renditions.ladder(in.top);
        bandwidth = in.bandwidth;
        long R = in.runtimeMs;
        startPos = in.startPos;
        // старт
        double med = STARTUP_MS[in.platform] * in.startupFactor * (in.network == 1 ? 1.5 : in.network == 2 ? 0.9 : 1.0)
                * (in.startPos > 0 ? 1.1 : 1.0);
        startupMs = (int) Math.max(250, Math.min(in.transit ? 8000 : 30000, r.logNormal(med, 0.45)));
        // игра
        long target = in.watched * MIN + (long) r.between(-25_000, 25_000);
        long lo = Math.max(1000, in.watched * MIN - 30_000), hi = in.watched * MIN + 30_000;
        long P = Math.max(lo, Math.min(hi, target));
        // рост к верхней ступени
        int topIdx = ladder.length - 1;
        startIdx = 0;
        while (startIdx + 1 < ladder.length && Renditions.KBPS[ladder[startIdx + 1]] <= (in.network == 1 ? 800 : 1200)) startIdx++;
        if (in.transit && in.watched <= 1) startIdx = topIdx;
        int midIdx = Math.max(startIdx, (startIdx + topIdx + 1) / 2);
        long climb1 = Math.min(r.between(2000, 5000), P / 5), climb2 = Math.min(r.between(6000, 15000), P / 2);
        if (midIdx > startIdx && midIdx < topIdx) item(I_RUNG, climb1, midIdx);
        if (topIdx > startIdx) item(I_RUNG, Math.max(climb1 + 1, climb2), topIdx);
        double playMin = P / 60_000.0;
        // реклама
        if (in.free) {
            long pre = in.transit ? r.between(5_000, 10_000) : r.between(15_000, 30_000);
            item(I_AD, 0, pre);
            if (!in.transit) {
                long tau = r.between(12, 18) * MIN;
                while (tau < P - MIN) {
                    item(I_AD, tau, 15_000L * r.between(2, 6));
                    tau += r.between(12, 18) * MIN;
                }
            }
        }
        // паузы
        if (!in.transit) {
            int n = r.poisson(playMin * PAUSE_RATE * (in.kind == Published.TV ? 1.2 : 1.0));
            for (int i = 0; i < n && P > 20_000; i++) {
                long tau = 10_000 + (long) (r.nextDouble() * (P - 15_000));
                long d = (long) Math.max(3_000, Math.min(25 * MIN, r.logNormal(60_000, 1.2)));
                item(I_PAUSE, tau, d);
            }
        }
        // провалы канала и остановки
        double sess = r.logNormal(0.75, 0.9);
        int nDip = r.poisson(playMin * DIP_RATE[in.network] * (0.5 + sess));
        for (int i = 0; i < nDip && nd < dF.length && P > 30_000; i++) {
            long tau = climb2 + 5_000 + (long) (r.nextDouble() * Math.max(1, P - climb2 - 10_000));
            long len = (long) Math.max(15_000, Math.min(6 * MIN, r.logNormal(45_000, 0.7)));
            double f = r.uniform(in.network == 1 ? 0.08 : 0.15, 0.6);
            dFrom[nd] = tau;
            dTo[nd] = tau + len;
            dF[nd] = f;
            nd++;
            int to = 0;
            while (to + 1 < ladder.length && Renditions.KBPS[ladder[to + 1]] <= 0.8 * bandwidth * f) to++;
            if (to < topIdx) {
                item(I_RUNG, tau + r.between(2000, 6000), to);
                item(I_RUNG, tau + len + r.between(4000, 15000), topIdx);
                if (topIdx - to >= 2 && f < 0.3 && r.chance(0.5)) {
                    item(I_STALL, tau + r.between(1000, 3000), (long) Math.max(300, Math.min(45_000, r.logNormal(2500, 0.8))));
                }
            }
        }
        double rate = STALL_RATE[in.network] * sess * in.stallFactor * (in.kind == Published.TV ? 1.3 : 1.0);
        int nStall = r.poisson(playMin * rate);
        for (int i = 0; i < nStall; i++) {
            long tau = 5_000 + (long) (r.nextDouble() * Math.max(1, P - 5_000));
            long d = (long) Math.max(300, Math.min(60_000, r.logNormal(4000, 1.1)));
            item(I_STALL, tau, d);
            if (tau > climb2 && topIdx > 0 && r.chance(0.4)) {
                item(I_RUNG, tau + 1000, Math.max(0, topIdx - 1));
                item(I_RUNG, tau + r.between(20_000, 60_000), topIdx);
            }
        }
        if (in.outageAt >= 0) {
            long tau = in.outageAt - in.t0 - startupMs;
            if (tau > 0 && tau < P) {
                item(I_STALL, tau, r.between(8_000, 25_000));
                item(I_RUNG, tau + 1000, Math.max(0, topIdx - 2));
                item(I_RUNG, tau + r.between(60_000, 180_000), topIdx);
            }
        }
        if (in.decoderBug && P > 20_000 && r.chance(0.6)) {
            long tau = 10_000 + (long) (r.nextDouble() * (P - 15_000));
            item(I_ERROR, tau, E_DECODER);
            item(I_STALL, tau, r.between(1500, 5000));
        }
        // позиции: перемотки, заставка, пересмотр
        long S = in.startPos;
        if (in.series && S < 20_000 && !in.transit && r.chance(P_SKIP_INTRO) && R > 10 * MIN) {
            long introAt = r.between(20_000, 90_000), introLen = r.between(45_000, 80_000);
            long tau = introAt - S + r.between(1500, 5000);
            if (tau > 0 && tau < P) item(I_SKIP, tau, introLen);
        }
        int nSeek = r.poisson(playMin * SEEK_RATE * (in.kind == Published.TV || in.kind == Published.BOX ? 1.3 : 1.0));
        for (int i = 0; i < nSeek && P > 40_000; i++) {
            long tau = 20_000 + (long) (r.nextDouble() * (P - 30_000));
            double x = r.nextDouble();
            item(I_JUMP, tau, x < 0.55 ? -10_000 : x < 0.8 ? 10_000 : 30_000);
        }
        boolean longView = in.completed && P > R - S + MIN;
        if (!in.transit) {
            long L = in.completed ? R : R * 9 / 10 - 1000;
            // лишние вперёд — прочь, затем начало раньше
            long E = S + P + jumps();
            for (int i = ni - 1; i >= 0 && E > L; i--) {
                if ((iKind[i] == I_JUMP && iA[i] > 0) || iKind[i] == I_SKIP) {
                    E -= iA[i];
                    drop(i);
                }
            }
            if (E > L && S > 0) {
                long cut = Math.min(S, E - L + (in.completed ? r.between(0, 20_000) : r.between(5_000, 60_000)));
                S -= cut;
                E -= cut;
            }
            if (longView || E > L) {
                for (int i = ni - 1; i >= 0; i--) if (iKind[i] == I_JUMP || iKind[i] == I_SKIP) drop(i);
                rewatch(S, P, R, in.completed, r);
            } else if (in.completed && E < R * 9 / 10) {
                long need = R * 9 / 10 - E + (long) (r.nextDouble() * Math.max(0, Math.min(R / 20, R - (R * 9 / 10))));
                long tau = P / 5 + (long) (r.nextDouble() * (P * 3 / 5));
                item(I_JUMP, tau, need);
            }
        } else if (S + P + jumps() > R) {
            for (int i = ni - 1; i >= 0; i--) if (iKind[i] == I_JUMP || iKind[i] == I_SKIP) drop(i);
            if (S + P > R) S = Math.max(0, R - P - MIN);
            if (S + P > R) rewatch(S, P, R, false, r);
        }
        startPos = (int) S;
        // запас до дедлайна
        long promptIdle = in.prompt == P_UNANSWERED ? 60_000 : in.prompt == P_ANSWERED ? r.between(2000, 8000) : 0;
        if (in.transit) {
            // идущая на срез: остановки — не больше 8 с, чтобы игра до среза была в пределах watched_min·60 ± 30 с
            long left = 8000;
            for (int i = 0; i < ni; i++) {
                if (iKind[i] != I_STALL) continue;
                iA[i] = Math.min(iA[i], left);
                left -= iA[i];
            }
            for (int i = ni - 1; i >= 0; i--) if (iKind[i] == I_STALL && iA[i] <= 0) drop(i);
        } else {
            long max = in.deadline - in.t0 - 1000;
            long over = startupMs + sum(I_AD) + P + sum(I_PAUSE) + sum(I_STALL) + promptIdle - max;
            for (int pass = 0; pass < 3 && over > 0; pass++) {
                byte kind = pass == 0 ? I_PAUSE : pass == 1 ? I_AD : I_STALL;
                for (int i = ni - 1; i >= 0 && over > 0; i--) {
                    if (iKind[i] != kind) continue;
                    long cut = Math.min(iA[i], over);
                    if (kind == I_STALL) cut = Math.min(cut, Math.max(0, iA[i] - 300));
                    iA[i] -= cut;
                    over -= cut;
                    if (iA[i] <= 0) drop(i);
                }
            }
            if (over > 0 && promptIdle > 10_000) {
                long cut = Math.min(over, promptIdle - 10_000);
                promptIdle -= cut;
                over -= cut;
            }
            if (over > 0) {
                long cut = Math.min(over, P - lo);
                P -= cut;
                over -= cut;
                for (int i = ni - 1; i >= 0; i--) if (iTau[i] > P) drop(i);
            }
        }
        sortItems();
        walk(in, r, P, R, promptIdle);
    }

    private long jumps() {
        long s = 0;
        for (int i = 0; i < ni; i++) if (iKind[i] == I_JUMP || iKind[i] == I_SKIP) s += iA[i];
        return s;
    }

    /** Пересмотр: куски игры с перемоткой к началу между ними; последний кончается у конца (досмотренный) или раньше. */
    private void rewatch(long S, long P, long R, boolean completed, Rng r) {
        long E = completed ? R - (long) (r.nextDouble() * R * 0.07) : Math.min(R, Math.max(1000, R * 9 / 10 - r.between(60_000, 600_000)));
        E = Math.max(1000, Math.min(E, P));
        long rest = P - E, tau = 0, pos = S;
        if (rest <= 0) return;
        long len = Math.min(rest, R - S);
        tau += len;
        rest -= len;
        pos += len;
        item(I_JUMP, tau, -pos);
        while (rest > 0) {
            long piece = Math.min(rest, R - 1000);
            tau += piece;
            rest -= piece;
            item(I_JUMP, tau, -piece);
        }
    }

    private void sortItems() {
        Integer[] o = new Integer[ni];
        for (int i = 0; i < ni; i++) o[i] = i;
        Arrays.sort(o, (a, b) -> iTau[a] != iTau[b] ? Long.compare(iTau[a], iTau[b]) : Integer.compare(order(iKind[a]), order(iKind[b])));
        byte[] k = new byte[ni];
        long[] t = new long[ni], a = new long[ni];
        for (int i = 0; i < ni; i++) {
            k[i] = iKind[o[i]];
            t[i] = iTau[o[i]];
            a[i] = iA[o[i]];
        }
        System.arraycopy(k, 0, iKind, 0, ni);
        System.arraycopy(t, 0, iTau, 0, ni);
        System.arraycopy(a, 0, iA, 0, ni);
    }

    private static int order(byte kind) {
        return switch (kind) {
            case I_AD -> 0;
            case I_ERROR -> 1;
            case I_STALL -> 2;
            case I_RUNG -> 3;
            case I_JUMP, I_SKIP -> 4;
            default -> 5;
        };
    }

    /** Обход по времени игры: события и отрезки по настоящему времени, итоги. */
    private void walk(In in, Rng r, long P, long R, long promptIdle) {
        long t = in.t0;
        long pos = startPos;
        int rend = ladder[startIdx];
        event(REQUEST, t, pos, -1, NULL, -1);
        t += startupMs;
        firstFrame = t;
        event(FIRST_FRAME, t, pos, rend, startupMs, -1);
        topRend = rend;
        long tau = 0;
        long cut = in.transit ? in.cutoff : Long.MAX_VALUE;
        for (int i = 0; i <= ni && t < cut; i++) {
            long at = i < ni ? Math.min(iTau[i], P) : P;
            if (at > tau) {
                long len = at - tau;
                long until = Math.min(t + len, cut);
                long done = until - t;
                segment(S_PLAY, t, until, pos, rend, bandwidth * dipAt(tau));
                playMs += done;
                kbitMs += (double) Renditions.KBPS[rend] * done;
                if (Renditions.KBPS[rend] > Renditions.KBPS[topRend]) topRend = rend;
                pos = Math.min(R, pos + done);
                t = until;
                tau += done;
                if (t >= cut) break;
            }
            if (i == ni) break;
            if (iTau[i] > P) continue;
            long a = iA[i];
            switch (iKind[i]) {
                case I_PAUSE -> {
                    event(PAUSE, t, pos, rend, NULL, -1);
                    lastInteraction = t;
                    long until = Math.min(t + a, cut);
                    segment(S_PAUSE, t, until, pos, rend, 0);
                    pauseMs += until - t;
                    t = until;
                    if (t < cut) event(RESUME, t, pos, rend, a, -1);
                }
                case I_STALL -> {
                    event(STALL_START, t, pos, rend, NULL, -1);
                    long until = Math.min(t + a, cut);
                    segment(S_STALL, t, until, pos, rend, bandwidth * 0.1);
                    stallMs += until - t;
                    stalls++;
                    t = until;
                    if (t < cut) event(STALL_END, t, pos, rend, a, -1);
                }
                case I_AD -> {
                    event(AD_START, t, pos, rend, (a + 999) / 1000, -1);
                    long until = Math.min(t + a, cut);
                    segment(S_AD, t, until, pos, rend, bandwidth);
                    adMs += until - t;
                    t = until;
                    if (t < cut) event(AD_END, t, pos, rend, NULL, -1);
                }
                case I_JUMP, I_SKIP -> {
                    long to = Math.max(0, Math.min(R, pos + a));
                    event(iKind[i] == I_SKIP ? SKIP_INTRO : SEEK, t, pos, rend, to / 1000, -1);
                    lastInteraction = t;
                    pos = to;
                }
                case I_RUNG -> {
                    int k = (int) Math.max(0, Math.min(ladder.length - 1, a));
                    if (ladder[k] != rend) {
                        event(QUALITY, t, pos, ladder[k], rend + 1, -1);
                        rend = ladder[k];
                        switches++;
                    }
                }
                case I_ERROR -> event(ERROR, t, pos, rend, NULL, (int) a);
                default -> throw new IllegalStateException("элемент " + iKind[i]);
            }
        }
        if (in.transit || t >= cut) {
            // идёт на срез: остаток до среза — пауза (зритель отошёл)
            if (t < in.cutoff && in.transit) {
                event(PAUSE, t, pos, rend, NULL, -1);
                segment(S_PAUSE, t, in.cutoff, pos, rend, 0);
                pauseMs += in.cutoff - t;
            }
            endPos = (int) pos;
            endMs = in.cutoff;
            ended = false;
            return;
        }
        endPos = (int) pos;
        boolean done = endPos >= R * 9 / 10;
        if (in.completed && in.prompt != P_NONE) {
            long wait = promptIdle;
            event(STILL_WATCHING, t, pos, rend, in.prompt == P_ANSWERED ? wait : NULL, -1);
            segment(S_PAUSE, t, t + wait, pos, rend, 0);
            pauseMs += wait;
            t += wait;
            if (in.prompt == P_ANSWERED) {
                event(NEXT_EPISODE, t, pos, rend, NULL, -1);
                endReason = R_NEXT;
            } else {
                endReason = R_STILL;
            }
        } else if (in.completed && in.nextEpisode) {
            event(NEXT_EPISODE, t, pos, rend, NULL, -1);
            endReason = R_NEXT;
        } else if (in.completed) {
            endReason = done && endPos >= R - 20_000 ? R_COMPLETED : R_CREDITS;
        } else if (r.chance(in.fatalError)) {
            event(ERROR, t, pos, rend, NULL, in.fatalCode);
            errCode = in.fatalCode;
            endReason = R_ERROR;
        } else {
            endReason = R_EXIT;
        }
        event(END, t, pos, rend, NULL, -1);
        ended = true;
        endMs = t;
    }
}
