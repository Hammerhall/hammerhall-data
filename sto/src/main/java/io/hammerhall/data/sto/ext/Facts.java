package io.hammerhall.data.sto.ext;

import io.hammerhall.data.core.time.Period;

import java.time.LocalDate;
import java.time.ZoneOffset;

/** Конец фактов выпуска — как у модуля {@code orders}: полночь UTC после последних суток до «сейчас» или до конца окна. */
public final class Facts {
    public static final long DAY = 86_400L, HOUR = 3_600L, MIN = 60L;
    /** Москва — UTC+3 весь период (без переходов). */
    public static final long MSK = 3 * HOUR;

    private Facts() {
    }

    /** Последние сутки фактов (UTC). */
    public static LocalDate lastDay(Period p) {
        LocalDate lastFact = Period.localDate(p.nowEpoch() - 1, ZoneOffset.UTC);
        return lastFact.isBefore(p.to()) ? lastFact : p.to();
    }

    /** Момент, с которого фактов нет (исключая). */
    public static long cutoff(Period p) {
        return dayStart(lastDay(p).plusDays(1));
    }

    public static long dayStart(LocalDate d) {
        return d.toEpochDay() * DAY;
    }

    /** Сутки по Москве (номер дня от эпохи). */
    public static int mskDay(long t) {
        return (int) Math.floorDiv(t + MSK, DAY);
    }

    /** Момент по московскому времени: {@code yyyy-mm-dd}, часы и минуты. */
    public static long msk(int y, int m, int d, int h, int min) {
        return LocalDate.of(y, m, d).toEpochDay() * DAY + h * HOUR + min * MIN - MSK;
    }
}
