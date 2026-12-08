package io.hammerhall.data.net;

import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.time.Period;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/**
 * Время набора: окно {@code Period.common(Europe/Moscow)}, факты — {@code [from, now)}, после «сейчас» — только планы.
 * Номера минут и часов — от начала окна. Окно сырья (минутные ряды, опросы, трасса, access) — последние сутки до
 * «сейчас» по профилю: {@code small} — 2, прочие — 15.
 */
public final class Clock {
    public static final ZoneId MSK = Period.MOSCOW;

    public final Period period;
    /** Начало окна, «сейчас» и конец окна (исключая), секунды Unix. */
    public final long from, now, end;
    /** Минут и часов фактов: {@code [from, now)}. */
    public final int minutes, hours, days;
    /** Начало сырья (минутные ряды и опросы). */
    public final long rawFrom;

    public Clock(Period p, Profile profile) {
        this.period = p;
        this.from = p.startEpoch();
        this.end = p.endEpochExclusive();
        this.now = Math.min(p.nowEpoch(), end);
        this.minutes = (int) ((now - from) / 60);
        this.hours = minutes / 60;
        this.days = (int) ((now - from + 86_399) / 86_400);
        this.rawFrom = Math.max(from, now - rawDays(profile) * 86_400L);
    }

    /** Суток сырья у профиля. */
    public static int rawDays(Profile p) {
        return p == Profile.SMALL ? 2 : 15;
    }

    public int minute(long t) {
        return (int) Math.floorDiv(t - from, 60);
    }

    public long minuteStart(int m) {
        return from + 60L * m;
    }

    public int hour(long t) {
        return (int) Math.floorDiv(t - from, 3600);
    }

    public long hourStart(int h) {
        return from + 3600L * h;
    }

    public int day(long t) {
        return (int) Math.floorDiv(t - from, 86_400);
    }

    public boolean fact(long t) {
        return t >= from && t < now;
    }

    public static LocalDate mskDate(long t) {
        return Period.localDate(t, MSK);
    }

    public static LocalDateTime msk(long t) {
        return Period.localDateTime(t, MSK);
    }

    /** Час по Москве (0–23). */
    public static int mskHour(long t) {
        return msk(t).getHour();
    }

    public static boolean weekend(long t) {
        DayOfWeek d = mskDate(t).getDayOfWeek();
        return d == DayOfWeek.SATURDAY || d == DayOfWeek.SUNDAY;
    }

    public static long epoch(LocalDateTime mskLocal) {
        return Period.epochOf(mskLocal, MSK);
    }

    public static long utc(LocalDate d) {
        return d.atStartOfDay(ZoneOffset.UTC).toEpochSecond();
    }

    /**
     * Заморозка выкаток: 24.12–10.01 (по Москве, включительно) и неделя вокруг 11.11 (08.11–14.11).
     */
    public static boolean freeze(LocalDate d) {
        int m = d.getMonthValue(), day = d.getDayOfMonth();
        if (m == 12 && day >= 24) return true;
        if (m == 1 && day <= 10) return true;
        return m == 11 && day >= 8 && day <= 14;
    }
}
