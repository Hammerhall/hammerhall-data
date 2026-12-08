package io.hammerhall.data.net.video;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Places;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Сводка точек CDN по часам — все просмотры входов (одна во всех профилях): потоки по минутам, отдача видео по битрейту
 * качества, файлы «Кременъ» на точках в России, фон прочих клиентов провайдера («шумный сосед» — в отдельные вечера),
 * доля из кэша (премьера — почти вся из кэша), заливка премьер в окно наполнения ночью накануне.
 */
final class PopMetrics {
    private PopMetrics() {
    }

    static void write(GenContext ctx, World w, Plan plan, List<long[]> noisy, Map<Long, Long> prem) throws IOException {
        Clock clock = w.clock;
        NetInputs.Loaded in = w.in;
        RandomStreams.Stream st = ctx.stream("video.pop");
        int[] viewPop = new int[in.views];
        for (int i = 0; i < in.views; i++) viewPop[i] = w.pop(VideoModule.cityOf(in, i), in.viewStart[i]).id();
        // премьеры по дням (по Москве): заливка в ночь накануне, 02–05 ч
        Map<LocalDate, Integer> fillNights = new java.util.TreeMap<>();
        for (long rel : prem.values()) fillNights.merge(Clock.mskDate(rel).minusDays(1), 1, Integer::sum);
        // доля заказов «Кременъ» по точкам России — для файлов магазина
        double[] storeShare = new double[w.sites.size() + 1];
        double totalOrders = 0;
        for (int i = 0; i < in.orders; i += 7) {
            long c = w.customerCity(in.ordCustomer[i]);
            if (c == 0) continue;
            storeShare[w.popRu(c, in.ordAt[i]).id()]++;
            totalOrders++;
        }
        TableSink sink = ctx.streamSink("pop_metrics");
        int minutes = clock.minutes;
        int[] streams = new int[minutes + 1];
        long[] kbps = new long[minutes + 1];
        for (Places.Site p : w.pops) {
            java.util.Arrays.fill(streams, 0);
            java.util.Arrays.fill(kbps, 0);
            int[] starts = new int[clock.hours + 1];
            for (int i = 0; i < in.views; i++) {
                if (viewPop[i] != p.id()) continue;
                int m0 = clock.minute(in.viewStart[i]);
                int m1 = Math.min(minutes, clock.minute(in.viewStart[i] + 60L * Math.max(1, in.viewMin[i])));
                if (m0 < 0 || m0 >= minutes) continue;
                long b = VideoModule.LADDER[in.viewQuality[i]] * 85L / 100;
                streams[m0]++;
                streams[m1]--;
                kbps[m0] += b;
                kbps[m1] -= b;
                starts[m0 / 60]++;
            }
            for (int m = 1; m <= minutes; m++) {
                streams[m] += streams[m - 1];
                kbps[m] += kbps[m - 1];
            }
            double share = totalOrders == 0 ? 0 : storeShare[p.id()] / totalOrders;
            Rng base = st.at(p.id());
            double otherBase = 0.22 + 0.3 * base.nextDouble();
            long open = Clock.utc(p.opened());
            for (int h = 0; h < clock.hours; h++) {
                long t = clock.hourStart(h);
                if (t < open) continue;
                Rng r = st.at(p.id(), h);
                long segs = 0, peakKbps = 0, sumKbps = 0;
                int peakStreams = 0;
                for (int m = h * 60; m < h * 60 + 60 && m < minutes; m++) {
                    segs += streams[m] * 10L;
                    sumKbps += kbps[m];
                    peakKbps = Math.max(peakKbps, kbps[m]);
                    peakStreams = Math.max(peakStreams, streams[m]);
                }
                double video = sumKbps / 60.0 / 1e6, videoPeak = peakKbps / 1e6;
                double stat = p.country().equals("RUS") ? 1.6 * share * plan.load.of(Catalog.KREMEN, h) : 0;
                int mh = Clock.mskHour(t + 1800);
                double other = otherBase + 0.12 * StrictMath.sin(2 * StrictMath.PI * (mh - 3) / 24.0) + 0.03 * r.gaussian();
                boolean nz = VideoModule.in(noisy, p.id(), t + 1800);
                if (nz) other = 0.78 + 0.06 * r.nextDouble();
                other = Math.max(0.05, Math.min(0.9, other));
                double total = (video + stat) / (1 - other);
                double peak = (videoPeak + stat * 1.2) / (1 - other) * (1 + 0.04 * r.nextDouble());
                long staticReq = (long) (stat * 1e9 / 8 / 40_000 * 3600);
                long requests = (long) ((segs + staticReq + starts[h] * 9L) / (1 - other));
                boolean premiere = false;
                for (long rel : prem.values()) if (t >= rel && t < rel + 2 * 86_400L) premiere = true;
                double svHit = premiere ? 0.975 : 0.93 + 0.02 * r.gaussian();
                if (nz) svHit -= 0.13;
                if (!p.country().equals("RUS")) svHit -= 0.04;
                double hit = (svHit * (video + stat) + 0.9 * (total - video - stat)) / Math.max(1e-9, total);
                double fill = 0;
                Integer eps = fillNights.get(Clock.mskDate(t));
                if (eps != null && mh >= 2 && mh < 5) fill = eps * 9.4 / 3 * (0.9 + 0.2 * r.nextDouble());
                sink.add(p.id(), t, requests, dec(total, 3), dec(Math.max(peak, total), 3), dec(Math.max(0, Math.min(1, hit)), 4),
                        dec(fill, 1), peakStreams, dec(other, 4));
            }
        }
        ctx.close("pop_metrics");
    }

    static BigDecimal dec(double v, int scale) {
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }
}
