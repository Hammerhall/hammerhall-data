package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;

/**
 * Запись событий и отсчётов сессии с доставкой, как в жизни: {@code at} — по часам устройства (у части телевизоров часы
 * убежали — свой сдвиг), {@code received_at} — приход на сервер через задержку сети. Телефон без сети шлёт пачкой:
 * офлайн-просмотр — всё после конца через минуты–часы, обрыв на сотовой сети — накопленное за обрыв при возвращении.
 * Отсчёт изредка приходит дважды (повтор отправки — копия с тем же номером позже). Пришедшее не раньше среза ещё не
 * пришло — в выпуск не попадает. Отсчёты — каждые {@link PlayerModule#HEARTBEAT_MS} мс игры, остановок и рекламы
 * (на паузе — нет): позиция, ступень, оценка канала, буфер, остановки и потерянные кадры с прошлого отсчёта.
 */
final class Emitter {
    private final PlayerModule m;
    private final TableSink es, hs;
    long heartbeats, late, copies, stallMs, playMs;
    boolean offline, gap;
    private long offlineAt, g0, g1;

    Emitter(PlayerModule m, TableSink es, TableSink hs) {
        this.m = m;
        this.es = es;
        this.hs = hs;
    }

    private long received(long t, Rng del, int net) {
        long r = t + (long) Math.min(30_000, del.logNormal(net == 1 ? 350 : 140, 0.6));
        if (offline) r = Math.max(r, offlineAt + del.nextInt(5_000));
        else if (gap && t >= g0 && t < g1) r = Math.max(r, g1 + 1_000 + del.nextInt(3_000));
        return r;
    }

    void emit(int id, int d, Timeline tl, int net, Rng del, Rng hb) throws IOException {
        long cutoff = m.cutoffMs;
        long skew = m.dSkew[d];
        int kind = m.p.dKind[d];
        boolean mobile = kind == Published.PHONE || kind == Published.TABLET;
        offline = mobile && del.chance(PlayerModule.OFFLINE);
        gap = !offline && mobile && net == 1 && del.chance(PlayerModule.GAP);
        long endT = tl.ended ? tl.endMs : cutoff;
        if (offline) offlineAt = endT + (long) Math.max(120_000, Math.min(12 * 3_600_000.0, del.logNormal(25 * 60_000.0, 1.0)));
        if (gap) {
            long first = tl.firstFrame >= 0 ? tl.firstFrame : tl.eT[0];
            g0 = first + (long) (del.nextDouble() * Math.max(1, endT - first));
            g1 = g0 + (long) Math.max(60_000, Math.min(900_000, del.logNormal(150_000, 0.6)));
        }
        for (int i = 0; i < tl.ne; i++) {
            long t = tl.eT[i];
            long r = received(t, del, net);
            if (r >= cutoff) continue;
            long c = t + skew;
            es.add(id, (short) (i + 1), PlayerSchema.EVENTS[tl.eKind[i]], Math.floorDiv(c, 1000), (short) Math.floorMod(c, 1000),
                    r / 1000, tl.ePos[i], tl.eRend[i] >= 0 ? tl.eRend[i] + 1 : null,
                    tl.eVal[i] == Timeline.NULL ? null : tl.eVal[i], tl.eErr[i] >= 0 ? PlayerSchema.ERRORS[tl.eErr[i]] : null);
        }
        if (hb == null || tl.firstFrame < 0) return;
        stallMs += tl.stallMs;
        playMs += tl.playMs;
        int target = kind == Published.TV || kind == Published.BOX ? 45_000 : 30_000;
        long active = 0, next = PlayerModule.HEARTBEAT_MS, stallDone = 0, stallPrev = 0, refill = tl.firstFrame;
        long expectPos = Long.MIN_VALUE;
        int seq = 0, lastBw = -1, lastRend = -1;
        double copyP = net == 1 ? PlayerModule.COPY_CELLULAR : PlayerModule.COPY;
        for (int s = 0; s < tl.ns; s++) {
            byte ty = tl.sType[s];
            if (ty == Timeline.S_PAUSE) continue;
            long from = tl.sFrom[s], to = tl.sTo[s], len = to - from;
            if (ty == Timeline.S_PLAY) {
                if (expectPos != Long.MIN_VALUE && tl.sPos[s] != expectPos) refill = from;
                expectPos = tl.sPos[s] + len;
            }
            while (active + len >= next) {
                long t = from + (next - active);
                long stallCum = stallDone + (ty == Timeline.S_STALL ? t - from : 0);
                int stallSince = (int) (stallCum - stallPrev);
                stallPrev = stallCum;
                long pos = ty == Timeline.S_PLAY ? tl.sPos[s] + (t - from) : tl.sPos[s];
                int rend = tl.sRend[s];
                // оценка канала: держится, пока не сменилась ступень, иногда уточняется
                int bw = (int) Math.round(tl.sBw[s] * hb.uniform(0.94, 1.06) / 100) * 100;
                if (lastBw > 0 && rend == lastRend && ty == Timeline.S_PLAY && hb.chance(0.65)) bw = lastBw;
                lastBw = bw;
                lastRend = rend;
                int buffer;
                if (ty == Timeline.S_STALL) {
                    buffer = hb.nextInt(5) * 100;
                } else {
                    long fill = 1_500 + (long) (0.9 * (t - refill));
                    buffer = fill >= target ? (hb.chance(0.7) ? target : target - 100 * hb.between(1, 5)) : (int) (fill / 100 * 100);
                    if (tl.sBw[s] < Renditions.KBPS[rend] * 1.2) buffer = buffer / 200 * 100;
                }
                double lambda = 0.04 + (Renditions.QUALITY[rend] == 3 ? 0.5 : 0) + (kind == Published.TV ? 0.15 : 0)
                        + (stallSince > 0 ? 2 : 0);
                int dropped = hb.poisson(lambda);
                seq++;
                long c = t + skew;
                long at = Math.floorDiv(c, 1000);
                short ms = (short) Math.floorMod(c, 1000);
                int ps = (int) (pos / 1000);
                long r = received(t, del, net);
                if (r < cutoff) {
                    hs.add(id, seq, at, ms, r / 1000, ps, rend + 1, bw, buffer, stallSince, dropped);
                    heartbeats++;
                    if (r - t > 60_000) late++;
                    if (hb.chance(copyP)) {
                        long r2 = r + hb.between(3_000, 45_000);
                        if (r2 < cutoff) {
                            hs.add(id, seq, at, ms, r2 / 1000, ps, rend + 1, bw, buffer, stallSince, dropped);
                            heartbeats++;
                            copies++;
                        }
                    }
                } else {
                    hb.chance(copyP);
                }
                next += PlayerModule.HEARTBEAT_MS;
            }
            active += len;
            if (ty == Timeline.S_STALL) {
                stallDone += len;
                refill = to;
            }
        }
    }
}
