package io.hammerhall.data.core.world;

import io.hammerhall.data.core.random.RandomStreams;

import java.time.LocalDate;

/**
 * Правило «клиент «Драупнира» — пользователь биржи «Гротти»» — общий факт мира (как {@link StoreFans}): от seed прогона
 * не зависит. Читают:
 * <ul>
 *   <li>биржа ({@code crp}) — заводит этих клиентов пользователями (тот же человек, свой номер); профиль берёт долю
 *       {@code × масштаб};</li>
 *   <li>служба поддержки ({@code sup}) — знает по нему истину «пользователь биржи — клиент банка».</li>
 * </ul>
 * Кандидат — клиент «Драупнира», который не ушёл до {@link #LEFT_AFTER} и пришёл до {@link #JOINED_BEFORE}; вес —
 * {@link #weight} (мужчины 20–40 и миллионники — чаще); вероятность — {@link #HOME_USERS_FULL} × вес / сумма весов всех
 * кандидатов в порядке файла клиентов банка, у клиента с отказом «база ЦБ» — × {@link #CB_BASE_BOOST}. Поток, доли и
 * seed — часть выпуска {@code crp-data-v1}.
 */
public final class ExchangeUsers {
    /** Seed выпуска {@code crp-data-v1}. */
    public static final long SEED = 20261206L;
    /** Банк набора, чьи клиенты бывают на бирже: {@code banks.id} банка. */
    public static final long HOME_BANK = 1;
    /** Клиентов «Драупнира» на бирже в {@code full} — цель (≈ 12 % клиентов банка). */
    public static final int HOME_USERS_FULL = 25_000;
    /** Клиент с отказом «база ЦБ» — чаще. */
    public static final double CB_BASE_BOOST = 6;
    /** Не ушёл из банка до этого дня и пришёл раньше этого дня. */
    public static final LocalDate LEFT_AFTER = LocalDate.of(2026, 3, 1), JOINED_BEFORE = LocalDate.of(2027, 5, 1);

    private static final RandomStreams.Stream PICK = new RandomStreams(SEED).stream("crp.inputs.pick.home");

    private ExchangeUsers() {
    }

    /** Кандидат: ещё в банке после {@link #LEFT_AFTER} ({@code left} — {@code null}, не ушёл) и пришёл до {@link #JOINED_BEFORE}. */
    public static boolean eligible(LocalDate joined, LocalDate left) {
        return (left == null || left.isAfter(LEFT_AFTER)) && joined.isBefore(JOINED_BEFORE);
    }

    /**
     * Вес кандидата: пол ({@code m}/{@code f}), год рождения, население его города «Мира» в России (0 — нет такого
     * города в России).
     */
    public static double weight(String sex, int birthYear, long ruCityPopulation) {
        int age = 2026 - birthYear;
        boolean m = "m".equals(sex);
        double w;
        if (age < 18) w = 0;
        else if (age < 20) w = m ? 0.6 : 0.25;
        else if (age <= 40) w = m ? 2.2 : 0.7;
        else if (age <= 55) w = m ? 1.0 : 0.3;
        else w = m ? 0.3 : 0.1;
        if (ruCityPopulation >= 1_000_000) w *= 1.5;
        return w;
    }

    /** Жребий клиента {@code clientId}. */
    public static double draw(long clientId) {
        return PICK.unit(clientId);
    }

    /**
     * Кандидат {@code clientId} весом {@code weight} (сумма весов кандидатов — {@code total}) — пользователь биржи в
     * профиле масштаба {@code scale}.
     */
    public static boolean picked(long clientId, double weight, double total, boolean cbBase, double scale) {
        double p = HOME_USERS_FULL * weight / total;
        if (cbBase) p *= CB_BASE_BOOST;
        return draw(clientId) < Math.min(1.0, p) * scale;
    }
}
