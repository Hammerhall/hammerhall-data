package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;

/**
 * Условия кредитных продуктов по стране банка — ориентиры для синтетики, не тарифы настоящих банков. У «Драупнира»
 * ставка кредита — от ключевой ставки Банка России ({@code World.keyRate}), у иностранных — от базы страны.
 */
final class CreditTerms {
    private CreditTerms() {
    }

    /** Типичная сумма в единицах валюты банка: «кредитка» — лимит без зарплаты, «кредит» — медиана суммы. */
    record Base(double cardLimit, double loan, double loanBaseRate, double cardRateLo, double cardRateHi, long minFloor) {
    }

    static final Map<String, Base> BY_CURRENCY = Map.ofEntries(
            Map.entry("RUB", new Base(80_000, 250_000, 0, 25.9, 39.9, 500)),
            Map.entry("USD", new Base(3_000, 8_000, 7.5, 21.0, 29.0, 25)),
            Map.entry("GBP", new Base(2_500, 6_000, 6.5, 20.0, 30.0, 25)),
            Map.entry("EUR", new Base(3_000, 8_000, 5.0, 12.0, 20.0, 25)),
            Map.entry("BRL", new Base(8_000, 15_000, 18.0, 80.0, 150.0, 50)),
            Map.entry("CNY", new Base(20_000, 50_000, 3.5, 14.0, 18.0, 100)),
            Map.entry("INR", new Base(150_000, 300_000, 9.0, 36.0, 42.0, 200)),
            Map.entry("JPY", new Base(400_000, 1_000_000, 1.5, 15.0, 18.0, 3_000)),
            Map.entry("KRW", new Base(4_000_000, 10_000_000, 4.0, 12.0, 19.0, 30_000)),
            Map.entry("TRY", new Base(60_000, 150_000, 40.0, 50.0, 60.0, 500)),
            Map.entry("AED", new Base(12_000, 30_000, 6.0, 30.0, 40.0, 100)));

    static Base base(Bank b) {
        Base x = BY_CURRENCY.get(b.currency());
        if (x == null) throw new IllegalArgumentException("нет условий для " + b.currency());
        return x;
    }

    /** Сумма в сотых, округлённая до «круглой» по валюте: шаг {@code stepUnits} единиц. */
    static long nice(double units, double stepUnits) {
        long steps = Math.max(1, Math.round(units / stepUnits));
        return Math.round(steps * stepUnits) * 100;
    }

    /** Шаг «круглой» суммы: тысяча единиц у рубля, сотня — у прочих, десять тысяч — у иены и воны. */
    static double step(Bank b) {
        return switch (b.currency()) {
            case "RUB" -> 5_000;
            case "JPY" -> 10_000;
            case "KRW" -> 100_000;
            case "INR" -> 5_000;
            default -> 100;
        };
    }

    /** Случайный день в {@code [from, toExclusive)}; {@code null}, если отрезок пуст. */
    static LocalDate day(Rng r, LocalDate from, LocalDate toExclusive) {
        long span = toExclusive.toEpochDay() - from.toEpochDay();
        if (span <= 0) return null;
        return from.plusDays(r.nextInt((int) Math.min(span, Integer.MAX_VALUE)));
    }

    /** Маска номера карты по платёжной системе: первые четыре цифры BIN и последние четыре. */
    static String pan(String scheme, Rng r) {
        String head = switch (scheme) {
            case "mir" -> "2200";
            case "visa" -> "4" + (100 + r.nextInt(900));
            case "unionpay" -> "62" + (10 + r.nextInt(90));
            default -> "5" + (100 + r.nextInt(500));
        };
        return head + " **** **** " + String.format("%04d", r.nextInt(10_000));
    }

    /** Срок карты: последний день месяца через четыре года. */
    static LocalDate expires(LocalDate issued) {
        return YearMonth.from(issued.plusYears(4)).atEndOfMonth();
    }

    /** Первый день жизни клиента, когда продукт уже можно оформить: не раньше прихода и начала окна. */
    static LocalDate earliest(ClientLife c, int afterJoinDays) {
        LocalDate j = c.client.joined.plusDays(afterJoinDays);
        return j.isAfter(c.period().from()) ? j : c.period().from();
    }
}
