package io.hammerhall.data.sup.desk;

import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.center.Catalog;
import io.hammerhall.data.sup.center.CenterModule;

import java.time.LocalDate;
import java.time.ZoneId;

/** Рабочее время календаря: сдвиг на N рабочих минут и рабочих минут между моментами (круглосуточно — просто минуты). */
public final class Biz {
    private Biz() {
    }

    static int[] hours(String cal) {
        return switch (cal) {
            case Catalog.CAL_LEGAL -> new int[]{540, 1080};
            default -> new int[]{480, 1320};
        };
    }

    static ZoneId zone(String cal) {
        return Catalog.CAL_NSK.equals(cal) ? ZoneId.of("Asia/Novosibirsk") : Period.MOSCOW;
    }

    /** Момент через {@code minutes} рабочих минут календаря {@code cal} от {@code t} ({@code cal == null} — круглосуточно). */
    public static long add(String cal, long t, long minutes) {
        if (cal == null) return t + minutes * 60;
        ZoneId z = zone(cal);
        int[] h = hours(cal);
        long left = minutes * 60;
        LocalDate d = Period.localDate(t, z);
        long cur = t;
        for (int guard = 0; guard < 4000; guard++) {
            long open = Period.epochOf(d.atStartOfDay(), z) + h[0] * 60L, close = Period.epochOf(d.atStartOfDay(), z) + h[1] * 60L;
            if (CenterModule.workingDay(d) && cur < close) {
                long s = Math.max(cur, open);
                if (s + left <= close) return s + left;
                left -= close - s;
            }
            d = d.plusDays(1);
            cur = Period.epochOf(d.atStartOfDay(), z);
        }
        return cur + left;
    }

    /** Рабочих секунд календаря между {@code a} и {@code b}. */
    public static long between(String cal, long a, long b) {
        if (b <= a) return 0;
        if (cal == null) return b - a;
        ZoneId z = zone(cal);
        int[] h = hours(cal);
        long sum = 0;
        LocalDate d = Period.localDate(a, z), last = Period.localDate(b, z);
        for (; !d.isAfter(last); d = d.plusDays(1)) {
            if (!CenterModule.workingDay(d)) continue;
            long open = Period.epochOf(d.atStartOfDay(), z) + h[0] * 60L, close = Period.epochOf(d.atStartOfDay(), z) + h[1] * 60L;
            sum += Math.max(0, Math.min(close, b) - Math.max(open, a));
        }
        return sum;
    }
}
