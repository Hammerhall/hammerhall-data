package io.hammerhall.data.net.change;

import io.hammerhall.data.net.world.Catalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Действие плана на сервисы во времени: доля 5xx сверху, доля 429, множитель задержки. Отрезок — подъём за
 * {@code ramp} секунд от начала, плато до смягчения, спад за {@code ramp} после. Запросы идут почти по времени, поэтому
 * поиск — двоичный по началу с просмотром назад на самую длинную длительность.
 */
public final class Effects {
    /** Отрезок действия на сервис. */
    record Seg(long start, long mitigated, long ramp, double err, double lat, double thr, int fault) {
        long end() {
            return mitigated + ramp;
        }

        /** Сила в момент: 0..1. */
        double level(long t) {
            if (t < start || t >= end()) return 0;
            if (t < start + ramp) return (t - start + 1) / (double) ramp;
            if (t < mitigated) return 1;
            return (end() - t) / (double) ramp;
        }
    }

    private final List<List<Seg>> draft = new ArrayList<>();
    private long[][] starts;
    private Seg[][] segs;
    private long maxDur;

    Effects() {
        for (int i = 0; i <= Catalog.SERVICES.size(); i++) draft.add(new ArrayList<>());
    }

    void add(int service, long start, long mitigated, long ramp, double err, double lat, double thr, int fault) {
        draft.get(service).add(new Seg(start, mitigated, Math.max(1, ramp), err, lat, thr, fault));
    }

    void freeze() {
        int n = draft.size();
        starts = new long[n][];
        segs = new Seg[n][];
        for (int s = 0; s < n; s++) {
            List<Seg> l = draft.get(s);
            l.sort((a, b) -> Long.compare(a.start(), b.start()));
            segs[s] = l.toArray(new Seg[0]);
            starts[s] = new long[segs[s].length];
            for (int i = 0; i < segs[s].length; i++) {
                starts[s][i] = segs[s][i].start();
                maxDur = Math.max(maxDur, segs[s][i].end() - segs[s][i].start());
            }
        }
    }

    /** Итог в момент: [0] — доля 5xx сверху, [1] — множитель задержки, [2] — доля 429; {@code out} переиспользуется. */
    public void at(int service, long t, double[] out) {
        out[0] = 0;
        out[1] = 1;
        out[2] = 0;
        long[] st = starts[service];
        if (st.length == 0) return;
        int i = Arrays.binarySearch(st, t);
        if (i < 0) i = -i - 2;
        Seg[] ss = segs[service];
        for (int k = i; k >= 0; k--) {
            Seg s = ss[k];
            if (s.start() < t - maxDur) break;
            double lv = s.level(t);
            if (lv <= 0) continue;
            out[0] = 1 - (1 - out[0]) * (1 - s.err() * lv);
            out[1] *= 1 + (s.lat() - 1) * lv;
            out[2] = Math.max(out[2], s.thr() * lv);
        }
    }

    /** Доля 5xx сверху в момент. */
    public double err(int service, long t) {
        double[] o = new double[3];
        at(service, t, o);
        return o[0];
    }

    /** Есть ли у сервиса действие отказа в момент. */
    public boolean active(int service, long t) {
        double[] o = new double[3];
        at(service, t, o);
        return o[0] > 0 || o[1] > 1 || o[2] > 0;
    }
}
