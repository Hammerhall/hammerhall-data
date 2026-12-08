package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Версии на устройствах ({@code device_apps}). Устройство попадает под раскатку версии в свой момент (корзина устройства
 * — доля раскатки), затем ставит её с задержкой: телефоны и планшеты — медиана ≈ 3 суток (каждый пятый обновляется
 * сам по себе, раз в несколько недель), Android TV — ≈ 1,5 суток, tvOS — ≈ 5 суток, телевизоры Tizen и webOS — ≈ 3
 * недели, прошивка приставки — ночью после попадания под раскатку. Ставится самая новая из пришедших; отозванная
 * после отзыва не ставится; заплатка у стоящей битой — быстрее. Новое устройство ставит последнюю доступную версию в
 * момент первого появления; устройство старше таблицы версий — первая строка — установка первой версии платформы.
 * Установки — только пока устройство живо ({@code first_seen_at … last_seen_at}). Сайт — без установок: версия сессии —
 * последняя выпущенная, строка — в начале первой сессии на новой версии ({@link #web}).
 */
final class Installs {
    static final long DAY = 86_400_000L;
    /** Медиана задержки установки по платформе, суток (сам по себе — {@link #MANUAL_DAYS}). */
    static final double[] MEDIAN_DAYS = {2.5, 2.5, 1.5, 0, 5, 21, 21, 0};
    static final double[] SIGMA = {0.8, 0.8, 0.7, 0, 0.7, 0.8, 0.8, 0};
    static final double MANUAL = 0.2, MANUAL_DAYS = 24, MANUAL_SIGMA = 0.8;

    final List<Versions.V> versions;
    /** Версии платформы (индексы в {@link #versions}) по выпуску. */
    final int[][] byPlatform;
    // устройство → установки: [off[d], off[d+1]) — момент (мс) и версия (индекс)
    int[] off;
    long[] at;
    int[] ver;

    Installs(List<Versions.V> versions) {
        this.versions = versions;
        List<List<Integer>> l = new ArrayList<>();
        for (int p = 0; p < PlayerSchema.PLATFORMS.length; p++) l.add(new ArrayList<>());
        for (int i = 0; i < versions.size(); i++) l.get(versions.get(i).platform()).add(i);
        byPlatform = new int[l.size()][];
        for (int p = 0; p < l.size(); p++) byPlatform[p] = l.get(p).stream().mapToInt(Integer::intValue).toArray();
    }

    /** Корзина раскатки: момент, с которого версия доступна устройству с долей {@code u}. */
    static long eligible(Versions.V v, double u) {
        if (v.rollout() <= v.released()) return v.released();
        double f = u <= v.firstShare() ? 0 : (u - v.firstShare()) / (1 - v.firstShare());
        return v.released() + (long) (f * (v.rollout() - v.released()));
    }

    /**
     * Истории всех устройств, кроме сайта (у него — {@link #web}): {@code cutoff} — срез (мс); установки — до
     * min(последнее появление, срез).
     */
    void build(Published p, RandomStreams rs, long cutoffMs, long[][] webRows) {
        RandomStreams.Stream dev = rs.stream("player.installs.device"), del = rs.stream("player.installs.delay");
        List<long[]> rows = new ArrayList<>();
        off = new int[p.nd + 1];
        long[] buf = new long[256];
        int[] vb = new int[256];
        for (int d = 0; d < p.nd; d++) {
            off[d] = rows.size();
            int pl = p.dPlatform[d];
            if (pl == Versions.WEB) {
                if (webRows[d] != null) for (int i = 0; i < webRows[d].length; i += 2) rows.add(new long[]{webRows[d][i], webRows[d][i + 1]});
                continue;
            }
            int[] vs = byPlatform[pl];
            if (vs.length == 0) continue;
            long first = p.dFirst[d] * 1000L, last = Math.min(p.dLast[d] * 1000L, cutoffMs - 1);
            Versions.V v0 = versions.get(vs[0]);
            if (last < v0.released()) continue;
            Rng r = dev.at(d + 1);
            double u = r.nextDouble();
            boolean manual = (pl == Versions.ANDROID || pl == Versions.IOS) && r.chance(MANUAL);
            int n = 0;
            int cur = -1;
            long curAt;
            if (first >= v0.released()) {
                // новое устройство: последняя доступная в момент появления
                for (int k : vs) {
                    Versions.V v = versions.get(k);
                    if (v.released() <= first && eligible(v, u) <= first && !v.withdrawnAt(first)) cur = k;
                }
                if (cur < 0) cur = vs[0];
                curAt = (Math.max(first, versions.get(cur).released()) + 999) / 1000 * 1000;
            } else {
                cur = vs[0];
                curAt = Math.min(eligible(v0, u) + delay(del.at(d + 1, cur + 1), pl, manual, eligible(v0, u), false),
                        v0.released() + 60 * DAY) / 1000 * 1000;
            }
            if (curAt > last) continue;
            buf[n] = curAt;
            vb[n++] = cur;
            // кандидаты: момент установки каждой следующей версии
            int from = Arrays.binarySearch(vs, cur);
            int m = vs.length - from - 1;
            long[] when = new long[m];
            for (int j = 0; j < m; j++) {
                int k = vs[from + 1 + j];
                Versions.V v = versions.get(k);
                long e = eligible(v, u);
                boolean fix = v.patch() > 0;
                long t = (e + delay(del.at(d + 1, k + 1), pl, manual, e, fix)) / 1000 * 1000;
                when[j] = t >= v.withdrawn() ? Long.MAX_VALUE : t;
            }
            Integer[] ord = new Integer[m];
            for (int j = 0; j < m; j++) ord[j] = j;
            Arrays.sort(ord, (a, b) -> when[a] != when[b] ? Long.compare(when[a], when[b]) : Integer.compare(a, b));
            for (int j : ord) {
                long t = when[j];
                if (t == Long.MAX_VALUE || t > last) break;
                int k = vs[from + 1 + j];
                if (k <= cur || t / 1000 <= curAt / 1000) continue;
                // стоит отозванная — заплатка приходит быстрее (уже учтено задержкой заплатки)
                cur = k;
                curAt = t;
                if (n == buf.length) {
                    buf = Arrays.copyOf(buf, n * 2);
                    vb = Arrays.copyOf(vb, n * 2);
                }
                buf[n] = t;
                vb[n++] = k;
            }
            for (int i = 0; i < n; i++) rows.add(new long[]{buf[i], vb[i]});
        }
        off[p.nd] = rows.size();
        at = new long[rows.size()];
        ver = new int[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            at[i] = rows.get(i)[0];
            ver[i] = (int) rows.get(i)[1];
        }
    }

    /** Задержка установки после попадания под раскатку, мс. */
    static long delay(Rng r, int pl, boolean manual, long eligible, boolean fix) {
        if (pl == Versions.BOX) {
            // ночью по Москве: 03:00–05:00 первой ночи после раскатки, иногда приставка выключена — следующей
            ZonedDateTime z = Instant.ofEpochMilli(eligible).atZone(io.hammerhall.data.core.time.Period.MOSCOW);
            LocalDate night = z.toLocalTime().isBefore(LocalTime.of(3, 0)) ? z.toLocalDate() : z.toLocalDate().plusDays(1);
            while (r.chance(0.15)) night = night.plusDays(1);
            long t = Versions.msk(night, LocalTime.of(3, 0)) + r.nextInt(2 * 3600) * 1000L;
            return t - eligible;
        }
        double med = manual ? MANUAL_DAYS : MEDIAN_DAYS[pl];
        double sig = manual ? MANUAL_SIGMA : SIGMA[pl];
        if (fix) med = Math.max(0.5, med * 0.3);
        return 60_000L + (long) (r.logNormal(med, sig) * DAY);
    }

    /** Версия на устройстве (индекс) в момент {@code t} (мс): последняя установка не позже; нет — {@code -1}. */
    int versionAt(int d, long t) {
        int lo = off[d], hi = off[d + 1] - 1, best = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (at[mid] <= t) {
                best = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return best < 0 ? -1 : ver[best];
    }

    /** Версия сайта в момент {@code t} (мс): последняя выпущенная и не отозванная. */
    int web(long t) {
        int best = -1;
        for (int k : byPlatform[Versions.WEB]) {
            Versions.V v = versions.get(k);
            if (v.released() <= t && !v.withdrawnAt(t)) best = k;
        }
        if (best < 0) best = byPlatform[Versions.WEB][0];
        return best;
    }
}
