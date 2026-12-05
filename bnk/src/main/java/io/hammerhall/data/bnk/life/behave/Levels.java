package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.random.Rng;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Map;

/**
 * Уровни жизни стран банков и общие правила поведений: типичный доход, цена «чека в продуктовом», множители чека по MCC,
 * часы покупок, рабочие дни. Все суммы — в сотых валюты страны.
 */
final class Levels {
    private Levels() {
    }

    /** Типичная зарплата «на руки» в месяц и медиана чека в продуктовом — по стране банка, в сотых местной валюты. */
    record Country(long income, long grocery) {
    }

    static final Map<String, Country> COUNTRY = Map.ofEntries(
            Map.entry("RUS", new Country(90_000_00L, 850_00L)),
            Map.entry("USA", new Country(5_000_00L, 38_00L)),
            Map.entry("GBR", new Country(2_600_00L, 26_00L)),
            Map.entry("DEU", new Country(2_900_00L, 30_00L)),
            Map.entry("FRA", new Country(2_500_00L, 29_00L)),
            Map.entry("ITA", new Country(1_900_00L, 27_00L)),
            Map.entry("ESP", new Country(1_800_00L, 26_00L)),
            Map.entry("BRA", new Country(3_500_00L, 90_00L)),
            Map.entry("CHN", new Country(9_000_00L, 110_00L)),
            Map.entry("IND", new Country(45_000_00L, 750_00L)),
            Map.entry("JPN", new Country(300_000_00L, 2_600_00L)),
            Map.entry("KOR", new Country(3_200_000_00L, 32_000_00L)),
            Map.entry("TUR", new Country(35_000_00L, 520_00L)),
            Map.entry("ARE", new Country(15_000_00L, 130_00L)));

    static Country of(Bank b) {
        Country c = COUNTRY.get(b.country());
        if (c == null) throw new IllegalArgumentException("нет уровня страны " + b.country());
        return c;
    }

    /**
     * Чек по MCC относительно чека в продуктовом: {@code [медиана, сигма логнормального]}. Неизвестный код — как прочие
     * магазины.
     */
    static final Map<String, double[]> CHECK = Map.ofEntries(
            Map.entry("5411", new double[]{1.0, 0.75}), Map.entry("5422", new double[]{1.1, 0.6}),
            Map.entry("5441", new double[]{0.35, 0.5}), Map.entry("5451", new double[]{0.45, 0.5}),
            Map.entry("5462", new double[]{0.3, 0.5}), Map.entry("5499", new double[]{0.55, 0.6}),
            Map.entry("5812", new double[]{1.7, 0.6}), Map.entry("5813", new double[]{1.3, 0.6}),
            Map.entry("5814", new double[]{0.45, 0.45}), Map.entry("5912", new double[]{0.9, 0.7}),
            Map.entry("5541", new double[]{2.4, 0.4}), Map.entry("5542", new double[]{2.4, 0.4}),
            Map.entry("4111", new double[]{0.08, 0.3}), Map.entry("4112", new double[]{3.5, 0.6}),
            Map.entry("4121", new double[]{0.55, 0.5}), Map.entry("4131", new double[]{0.9, 0.5}),
            Map.entry("4511", new double[]{15.0, 0.6}), Map.entry("4722", new double[]{20.0, 0.7}),
            Map.entry("4789", new double[]{0.5, 0.6}), Map.entry("4812", new double[]{6.0, 0.8}),
            Map.entry("4814", new double[]{0.7, 0.3}), Map.entry("4899", new double[]{0.6, 0.3}),
            Map.entry("4900", new double[]{6.0, 0.4}), Map.entry("5200", new double[]{3.0, 0.9}),
            Map.entry("5251", new double[]{1.5, 0.8}), Map.entry("5261", new double[]{1.5, 0.8}),
            Map.entry("5311", new double[]{3.0, 0.8}), Map.entry("5331", new double[]{1.0, 0.6}),
            Map.entry("5399", new double[]{1.5, 0.8}), Map.entry("5651", new double[]{4.0, 0.8}),
            Map.entry("5655", new double[]{3.5, 0.7}), Map.entry("5661", new double[]{5.0, 0.6}),
            Map.entry("5691", new double[]{4.0, 0.8}), Map.entry("5699", new double[]{3.0, 0.8}),
            Map.entry("5712", new double[]{15.0, 0.9}), Map.entry("5722", new double[]{12.0, 0.8}),
            Map.entry("5732", new double[]{9.0, 1.0}), Map.entry("5734", new double[]{2.0, 0.7}),
            Map.entry("5815", new double[]{0.4, 0.6}), Map.entry("5816", new double[]{0.5, 0.7}),
            Map.entry("5817", new double[]{0.3, 0.6}), Map.entry("5818", new double[]{0.4, 0.6}),
            Map.entry("5921", new double[]{1.0, 0.6}), Map.entry("5940", new double[]{6.0, 0.8}),
            Map.entry("5941", new double[]{3.0, 0.8}), Map.entry("5942", new double[]{0.8, 0.5}),
            Map.entry("5943", new double[]{0.6, 0.6}), Map.entry("5945", new double[]{2.0, 0.7}),
            Map.entry("5947", new double[]{1.5, 0.7}), Map.entry("5977", new double[]{1.8, 0.7}),
            Map.entry("5992", new double[]{2.0, 0.5}), Map.entry("5993", new double[]{0.4, 0.4}),
            Map.entry("5994", new double[]{0.2, 0.4}), Map.entry("5995", new double[]{1.5, 0.7}),
            Map.entry("5999", new double[]{1.3, 0.9}), Map.entry("6300", new double[]{6.0, 0.6}),
            Map.entry("7011", new double[]{12.0, 0.7}), Map.entry("7210", new double[]{0.8, 0.5}),
            Map.entry("7230", new double[]{2.5, 0.6}), Map.entry("7298", new double[]{4.0, 0.6}),
            Map.entry("7299", new double[]{1.5, 0.8}), Map.entry("7512", new double[]{8.0, 0.7}),
            Map.entry("7523", new double[]{0.3, 0.5}), Map.entry("7538", new double[]{6.0, 0.8}),
            Map.entry("7542", new double[]{0.6, 0.4}), Map.entry("7832", new double[]{0.8, 0.3}),
            Map.entry("7841", new double[]{0.4, 0.4}), Map.entry("7922", new double[]{3.0, 0.6}),
            Map.entry("7941", new double[]{3.5, 0.5}), Map.entry("7991", new double[]{2.0, 0.6}),
            Map.entry("7997", new double[]{4.0, 0.6}), Map.entry("8011", new double[]{3.0, 0.6}),
            Map.entry("8021", new double[]{6.0, 0.8}), Map.entry("8043", new double[]{5.0, 0.6}),
            Map.entry("8062", new double[]{8.0, 0.8}), Map.entry("8099", new double[]{3.0, 0.7}),
            Map.entry("8220", new double[]{20.0, 0.6}), Map.entry("8299", new double[]{5.0, 0.7}),
            Map.entry("8398", new double[]{1.0, 0.8}));

    static final double[] UNKNOWN_CHECK = {1.3, 0.9};

    /** MCC, у которых покупку чаще возвращают: одежда, обувь, электроника, техника. */
    static boolean returnable(String mcc) {
        return switch (mcc) {
            case "5651", "5655", "5661", "5691", "5699", "5732", "5722", "5712", "5945", "5941", "5311" -> true;
            default -> false;
        };
    }

    /** Часы покупок (местное время): будни и выходные. */
    static final double[] HOURS_WEEKDAY = {0.15, 0.08, 0.04, 0.03, 0.03, 0.1, 0.4, 1.1, 1.8, 1.9, 2.0, 2.3, 3.1, 2.9,
            2.4, 2.3, 2.6, 3.2, 3.8, 3.6, 3.0, 2.2, 1.2, 0.5};
    static final double[] HOURS_WEEKEND = {0.3, 0.15, 0.08, 0.04, 0.03, 0.05, 0.15, 0.4, 0.9, 1.6, 2.4, 3.0, 3.4, 3.4,
            3.3, 3.2, 3.2, 3.3, 3.4, 3.1, 2.6, 2.0, 1.3, 0.7};

    static int hour(Rng r, LocalDate d) {
        boolean weekend = d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
        return r.weighted(weekend ? HOURS_WEEKEND : HOURS_WEEKDAY);
    }

    /** Округление суммы под валюту: у JPY и KRW — до целых, у остальных — до копеек; не меньше единицы. */
    static long money(String currency, double minor) {
        long v = Math.round(minor);
        if (World.wholeUnits(currency)) v = Math.round(minor / 100.0) * 100;
        return Math.max(World.wholeUnits(currency) ? 100 : 1, v);
    }

    /** «Круглая» сумма перевода: до 10, 50, 100 … единиц — как люди переводят друг другу. */
    static long round(String currency, double minor) {
        double units = minor / 100.0;
        double step = units < 100 ? 1 : units < 1_000 ? 10 : units < 10_000 ? 50 : units < 100_000 ? 100 : 1_000;
        long v = Math.round(units / step) * Math.round(step * 100);
        return Math.max(100, v);
    }

    /** Рабочий день страны (выходные — суббота и воскресенье; у «Драупнира» — производственный календарь). */
    static boolean working(ClientLife c, LocalDate d) {
        if (c.bank.home()) return c.ctx.calendar().isWorking(d);
        DayOfWeek w = d.getDayOfWeek();
        return w != DayOfWeek.SATURDAY && w != DayOfWeek.SUNDAY;
    }

    /** Ближайший рабочий день не позже {@code d}. */
    static LocalDate workingOnOrBefore(ClientLife c, LocalDate d) {
        LocalDate x = d;
        while (!working(c, x)) x = x.minusDays(1);
        return x;
    }

    /** Последний рабочий день месяца. */
    static LocalDate lastWorking(ClientLife c, LocalDate anyDayOfMonth) {
        return workingOnOrBefore(c, anyDayOfMonth.with(TemporalAdjusters.lastDayOfMonth()));
    }

    /** N-й рабочий день месяца. */
    static LocalDate nthWorking(ClientLife c, LocalDate anyDayOfMonth, int n) {
        LocalDate x = anyDayOfMonth.withDayOfMonth(1);
        int k = 0;
        while (true) {
            if (working(c, x) && ++k == n) return x;
            x = x.plusDays(1);
        }
    }

    /**
     * Последний день (исключая) повседневной жизни: у уходящего — накануне закрытия (в этот день выводится остаток),
     * иначе — как у {@link ClientLife#toExclusive()}.
     */
    static LocalDate activeTo(ClientLife c) {
        LocalDate to = c.toExclusive();
        if (c.client.left != null && c.client.left.equals(to)) return to.minusDays(1);
        return to;
    }

    /** Доля пути по окну 0…1 — для трендов (рост СБП, падение наличных). */
    static double progress(ClientLife c, LocalDate d) {
        long total = c.period().to().toEpochDay() - c.period().from().toEpochDay();
        return Math.max(0, Math.min(1, (d.toEpochDay() - c.period().from().toEpochDay()) / (double) total));
    }

    /** Доход клиента в месяц (сотые валюты банка): зарплата или, у «для покупок», бюджет, который он сюда переводит. */
    static long monthlyIncome(ClientLife c) {
        Country k = of(c.bank);
        if (c.client.salary > 0 && c.client.employerId != 0) {
            // зарплата вне разумного для страны (другая валюта, ошибка входа) — типичная
            if (c.client.salary < k.income() / 20 || c.client.salary > k.income() * 30) return k.income();
            return c.client.salary;
        }
        Rng r = c.rng("behave.budget");
        return Math.round(k.income() * r.logNormal(0.3, 0.6));
    }
}
