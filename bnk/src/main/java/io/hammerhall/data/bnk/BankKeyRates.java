package io.hammerhall.data.bnk;

import java.time.LocalDate;
import java.util.List;

final class BankKeyRates {
    static final long DAILY_DENOMINATOR = 365L * 10_000;

    record Rate(LocalDate effectiveOn, int basisPoints, String source) {
    }

    // Даты начала действия из таблицы 2.2 бюллетеня Банка России № 10 (401).
    // С 01.12.2026 действует зафиксированный учебный сценарий.
    static final List<Rate> SCHEDULE = List.of(
            published("2025-07-28", 1800),
            published("2025-09-15", 1700),
            published("2025-10-27", 1650),
            published("2025-12-22", 1600),
            published("2026-02-16", 1550),
            published("2026-03-23", 1500),
            published("2026-04-27", 1450),
            published("2026-06-22", 1425),
            published("2026-07-27", 1400),
            scenario("2026-12-01", 1400),
            scenario("2027-02-01", 1350),
            scenario("2027-05-01", 1300),
            scenario("2027-08-01", 1250)
    );

    private BankKeyRates() {
    }

    static Rate at(LocalDate date) {
        for (int i = SCHEDULE.size() - 1; i >= 0; i--) {
            Rate rate = SCHEDULE.get(i);
            if (!date.isBefore(rate.effectiveOn())) return rate;
        }
        throw new IllegalArgumentException("Нет ставки на " + date);
    }

    static long roundedDailyInterest(long weightedBalance) {
        return Math.addExact(weightedBalance, DAILY_DENOMINATOR / 2) / DAILY_DENOMINATOR;
    }

    private static Rate published(String start, int rate) {
        return new Rate(LocalDate.parse(start), rate, "published");
    }

    private static Rate scenario(String start, int rate) {
        return new Rate(LocalDate.parse(start), rate, "scenario");
    }
}
