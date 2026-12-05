package io.hammerhall.data.bnk.life.behave;

import io.hammerhall.data.bnk.life.ClientLife;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.RuCalendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.Month;
import java.util.List;

/** Привычки клиента, общие для поведений: «засыпание», рельсы переводов, сезонность, доля СБП и наличных. */
final class Habits {
    private Habits() {
    }

    /** С какого дня клиент «спит» (перестал пользоваться банком, счёт открыт) — или {@code null}. ≈ 7 % клиентов. */
    static LocalDate dormantFrom(ClientLife c) {
        Rng r = c.rng("behave.dormant");
        if (!r.chance("primary".equals(c.client.role) ? 0.04 : 0.11)) return null;
        LocalDate from = c.from();
        LocalDate to = c.toExclusive();
        long span = to.toEpochDay() - from.toEpochDay();
        if (span < 60) return null;
        return from.plusDays(30 + r.nextInt((int) span - 30));
    }

    /** Быстрые переводы внутри страны: у «Драупнира» — СБП. */
    static String domesticRail(ClientLife c) {
        return c.bank.domesticRail();
    }

    /** Рельс перевода между нашими банками: внутри одного банка — internal, в своей стране — домашний, ЕС — sepa, иначе swift. */
    static String rail(ClientLife c, int toBankId) {
        if (toBankId == c.bank.id()) return "internal";
        String to = c.world.bank(toBankId).country();
        if (to.equals(c.bank.country())) return c.bank.domesticRail();
        if (eu(c.bank.country()) && eu(to)) return "sepa";
        return "swift";
    }

    static boolean eu(String country) {
        return switch (country) {
            case "DEU", "FRA", "ITA", "ESP" -> true;
            default -> false;
        };
    }

    /** Множитель числа покупок в день: день недели и праздники/распродажи страны. */
    static double day(ClientLife c, LocalDate d) {
        double k = switch (d.getDayOfWeek()) {
            case FRIDAY -> 1.15;
            case SATURDAY -> 1.12;
            case SUNDAY -> 0.88;
            default -> 1.0;
        };
        return k * season(c, d);
    }

    /** Сезонность страны: у «Драупнира» — торговые события календаря, у остальных — свои праздники и распродажи. */
    static double season(ClientLife c, LocalDate d) {
        String country = c.bank.country();
        if (country.equals("RUS")) {
            double s = 1.0;
            List<RuCalendar.SalesEvent> ev = c.ctx.calendar().eventsOn(d);
            for (RuCalendar.SalesEvent e : ev) s = Math.max(s, 1 + (e.uplift - 1) * 0.3);
            if (d.getMonth() == Month.JANUARY && d.getDayOfMonth() <= 8) s *= 0.85;
            return s;
        }
        int y = d.getYear();
        LocalDate bf = RuCalendar.blackFriday(y);
        boolean blackFriday = !d.isBefore(bf.minusDays(1)) && d.isBefore(bf.plusDays(4));
        return switch (country) {
            case "USA", "GBR", "DEU", "FRA", "ITA", "ESP", "BRA" -> {
                double s = blackFriday ? 1.4 : 1.0;
                if (d.getMonth() == Month.DECEMBER && d.getDayOfMonth() <= 24) s = Math.max(s, 1.25);
                yield s;
            }
            case "CHN" -> d.getMonth() == Month.NOVEMBER && d.getDayOfMonth() >= 9 && d.getDayOfMonth() <= 12 ? 1.7 : 1.0;
            case "IND" -> near(d, LocalDate.of(2025, 10, 20), LocalDate.of(2026, 11, 8), LocalDate.of(2027, 10, 29)) ? 1.4 : 1.0;
            case "TUR", "ARE" -> near(d, LocalDate.of(2026, 3, 20), LocalDate.of(2027, 3, 10)) ? 1.3 : 1.0;
            case "JPN", "KOR" -> d.getMonth() == Month.DECEMBER ? 1.15 : 1.0;
            default -> 1.0;
        };
    }

    /** Неделя перед праздником (Дивали, Ид аль-Фитр) — у праздников с плавающей датой. */
    private static boolean near(LocalDate d, LocalDate... days) {
        for (LocalDate x : days) if (!d.isBefore(x.minusDays(7)) && !d.isAfter(x)) return true;
        return false;
    }

    /** Доля покупок «Драупнира» оплатой по QR (СБП, C2B): растёт за окно с 4 до 13 %. */
    static double sbpShare(ClientLife c, LocalDate d) {
        if (!c.bank.home()) return 0;
        return 0.04 + 0.09 * Levels.progress(c, d);
    }

    /** Снятий наличных в месяц: падает за окно. */
    static double cashPerMonth(ClientLife c, LocalDate d) {
        double t = Levels.progress(c, d);
        double base = switch (c.bank.country()) {
            case "RUS" -> 1.3 - 0.55 * t;
            case "DEU", "ITA", "ESP", "JPN", "TUR", "IND" -> 1.3 - 0.3 * t;
            case "GBR", "CHN", "KOR" -> 0.5 - 0.2 * t;
            default -> 0.9 - 0.25 * t;
        };
        int age = d.getYear() - c.client.birthDate.getYear();
        if (age >= 60) base *= 1.6;
        else if (age < 30) base *= 0.6;
        return base;
    }

    static boolean weekend(LocalDate d) {
        return d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY;
    }
}
