package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankModel.Account;
import io.hammerhall.data.bnk.BankModel.Client;
import io.hammerhall.data.bnk.BankModel.Event;
import io.hammerhall.data.bnk.BankModel.Merchant;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.core.time.RuCalendar;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import static io.hammerhall.data.bnk.BankModel.DAY;
import static io.hammerhall.data.bnk.BankModel.inCurrency;

final class BankSchedule {
    private static final double[] MCC_WEIGHTS = {42, 24, 11, 8, 6, 4, 3, 2};
    private static final Set<String> DRAUPNIR_CORRIDORS = Set.of("CN", "IN", "TR", "AE");
    private static final Set<String> WESTERN_CORRIDORS = Set.of("US", "GB", "DE", "FR");

    private final GenContext ctx;
    private final BankModel model;
    private final long cutoff;
    private final List<Event> events = new ArrayList<>();

    BankSchedule(GenContext ctx, BankModel model, long cutoff) {
        this.ctx = ctx;
        this.model = model;
        this.cutoff = cutoff;
    }

    List<Event> build() {
        for (Client client : model.clients) {
            linked(client.primary());
            everyday(client);
        }
        // List.sort сохраняет исходный порядок при равном времени, в том числе для двух стадий одного источника.
        events.sort(Comparator.comparingLong(Event::at).thenComparing(e -> !e.kind().equals("opening")));
        return events;
    }

    private void linked(Account account) {
        for (MerchantLedger.Payment p : account.person.merchantPayments) {
            boolean card = p.method() == MerchantLedger.Method.CARD;
            boolean refund = p.result() == MerchantLedger.Result.REFUNDED;
            String kind = card ? (refund ? "refund" : "purchase") : (refund ? "sbp_c2b_refund" : "sbp_c2b");
            String reason = p.result() == MerchantLedger.Result.FAILED ? "merchant_declined" : null;
            int merchantId = p.merchant().id;
            events.add(new Event(p.at(), account, null, kind, p.amountKop(), 0, merchantId, null,
                    p.merchant().source, p.reference(), p.sourceId(), null, null, reason, null, 0));
            if (!refund && reason == null) account.reserved = Math.addExact(account.reserved, p.amountKop());
            if (card && kind.equals("purchase") && reason == null && merchantId == 1
                    && p.sourceId() % 191 == 0 && p.at() + 37 < cutoff && account.active(p.at() + 37)) {
                events.add(new Event(p.at() + 37, account, null, "purchase", p.amountKop(), 0, merchantId,
                        null, "sto", p.reference() + "X", null, null, null, null, "reference_typo", 0));
            }
        }
        for (AirBookings.Booking b : account.person.bookings) {
            BigDecimal fx = account.currency().rate(BankModel.utc(b.bookedAt()));
            long amount = BankModel.linkedAmount(account, b.amountKop(), b.bookedAt());
            events.add(new Event(b.bookedAt(), account, null, "purchase", amount, 0, 3, null,
                    "air", b.reference(), null, b.amountKop(), fx, null, null, 0));
            account.reserved = Math.addExact(account.reserved, amount);
        }
    }

    private void everyday(Client client) {
        Account account = client.primary();
        long initial = inCurrency(account, 2_500_000L, account.opened);
        credit(account, "opening", Math.addExact(initial, account.reserved), account.opened, "Начальный остаток");
        if (client.second() != null) {
            Account second = client.second();
            credit(second, "opening", inCurrency(second, 100_000, second.opened), second.opened, "Начальный остаток");
        }
        closeOnExit(account);
        if (client.second() != null) closeOnExit(client.second());
        monthlyFunding(client);

        ZoneId zone = client.person().profile.city().zone();
        LocalDate ends = Period.localDate(cutoff, zone);
        RandomStreams.Stream daily = ctx.stream("bank.daily");
        List<Merchant> merchants = model.merchantByBank.get(client.person().bank);
        long totalDays = Math.max(1, ChronoUnit.DAYS.between(ctx.period().from(), ends));
        for (LocalDate day = Period.localDate(account.opened, zone); !day.isAfter(ends); day = day.plusDays(1)) {
            Rng rng = daily.at(client.person().id, day);
            boolean weekend = day.getDayOfWeek().getValue() >= 6;
            double chance = client.dormant() ? 0.012 : weekend ? 0.34 : 0.22;
            boolean holiday = day.getMonthValue() == 12 && day.getDayOfMonth() >= 20;
            holiday |= day.equals(LocalDate.of(day.getYear(), 11, 11)) || day.equals(RuCalendar.blackFriday(day.getYear()));
            if (!rng.chance(holiday ? chance * 1.8 : chance)) continue;
            int hour = weekend ? rng.between(10, 21) : rng.chance(0.65) ? rng.between(17, 22) : rng.between(8, 16);
            long time = day.atTime(hour, rng.between(0, 59)).atZone(zone).toEpochSecond();
            if (!active(account, time)) continue;
            double progress = (double) ChronoUnit.DAYS.between(ctx.period().from(), day) / totalDays;
            if (rng.chance(0.04)) {
                peerPayment(client, time, rng);
            } else if (rng.chance(0.008)) {
                credit(account, "income", inCurrency(account, rng.between(800, 22_000) * 100L, time),
                        time, "Компенсация расходов");
            } else if (rng.chance(0.12 - 0.08 * progress)) {
                events.add(ordinary(account, "withdrawal", inCurrency(account, rng.between(500, 7_000) * 100L, time),
                        time, null, null, null, 0));
            } else {
                int category = rng.weighted(MCC_WEIGHTS);
                Merchant merchant = merchants.get(category + 8 * rng.nextInt(5));
                long rub = rng.between(200, holiday ? 13_500 : 7_500) * 100L;
                String kind = account.currency() == BankCurrency.RUB && rng.chance(0.06 + progress * 0.22)
                        ? "sbp_c2b" : "purchase";
                events.add(ordinary(account, kind, inCurrency(account, rub, time), time, merchant.id(), null, null, 0));
            }
        }
        anomalies(client, zone, merchants.getFirst());
    }

    private void monthlyFunding(Client client) {
        Account account = client.primary();
        ZoneId zone = client.person().profile.city().zone();
        int salaryRub = ctx.stream("bank.salary").at(client.person().id).between(32_000, 180_000);
        for (YearMonth month = YearMonth.from(Period.localDate(account.opened, zone));
             !month.atDay(1).isAfter(Period.localDate(cutoff, zone)); month = month.plusMonths(1)) {
            if (!client.mainBank()) {
                long time = month.atDay(3).atTime(10, 0).atZone(zone).toEpochSecond();
                Rng rng = ctx.stream("bank.shopping_funds").at(client.person().id, month.atDay(1));
                if (active(account, time) && !client.dormant()) {
                    credit(account, "income", inCurrency(account, rng.between(20_000, 55_000) * 100L, time),
                            time, "Пополнение из другого банка");
                }
                continue;
            }
            for (int payDay : new int[]{5, 20}) {
                LocalDate pay = month.atDay(payDay);
                while (!working(account, pay)) pay = pay.minusDays(1);
                long time = pay.atTime(9, 0).atZone(zone).toEpochSecond();
                if (active(account, time)) {
                    String kind = payDay == 5 ? "salary" : "advance";
                    long amount = inCurrency(account, salaryRub * (payDay == 5 ? 60L : 40L), time);
                    credit(account, kind, amount, time, "Артель Северный Свет");
                }
            }
        }
    }

    private boolean working(Account account, LocalDate day) {
        return account.currency() == BankCurrency.RUB ? ctx.calendar().isWorking(day)
                : day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY;
    }

    private void peerPayment(Client client, long time, Rng rng) {
        Account sender = client.primary();
        BankCatalog.Bank bank = client.person().bank;
        Account recipient;
        String kind;
        long rub;
        if (bank == BankCatalog.DRAUPNIR && rng.chance(0.12)) {
            rub = rng.between(500, 35_000) * 100L;
            String name = rng.pick(List.of("Анна К.", "Игорь Б.", "Елена М.", "Роман С."));
            events.add(new Event(time, sender, null, "sbp_p2p", inCurrency(sender, rub, time), 0,
                    null, name, null, null, null, null, null, null, null, 0));
            return;
        }
        if (client.second() != null && rng.chance(0.26)) {
            recipient = client.second();
            kind = bank == BankCatalog.DRAUPNIR ? "sbp_self" : "internal";
            rub = rng.between(1_000, 24_000) * 100L;
        } else if (rng.chance(0.075)) {
            List<BankCatalog.Bank> allowed = BankCatalog.BANKS.stream()
                    .filter(b -> b != bank && international(bank, b)).toList();
            if (allowed.isEmpty()) return;
            BankCatalog.Bank other = rng.pick(allowed);
            recipient = rng.pick(model.byBank.get(other)).primary();
            kind = bank.currency() == BankCurrency.EUR && other.currency() == BankCurrency.EUR ? "sepa" : "swift";
            rub = rng.between(2_000, 29_000) * 100L;
        } else {
            recipient = rng.pick(model.byBank.get(bank)).primary();
            if (recipient == sender) return;
            kind = switch (sender.currency()) {
                case RUB -> rng.chance(0.7) ? "sbp_p2p" : "internal";
                case USD -> rng.chance(0.8) ? "ach" : "wire";
                case EUR -> rng.chance(0.8) ? "sepa" : "sepa_instant";
                case GBP -> "faster_payments";
                default -> "internal";
            };
            rub = kind.equals("sbp_p2p") && rng.chance(0.12) ? rng.between(102_000, 270_000) * 100L
                    : rng.between(500, 22_000) * 100L;
        }
        if (!active(recipient, time)) return;
        events.add(new Event(time, sender, recipient, kind, inCurrency(sender, rub, time), inCurrency(recipient, rub, time),
                null, null, null, null, null, null, null, null, null, 0));
    }

    private static boolean international(BankCatalog.Bank from, BankCatalog.Bank to) {
        if (from == BankCatalog.DRAUPNIR) return DRAUPNIR_CORRIDORS.contains(to.country());
        if (to == BankCatalog.DRAUPNIR) return DRAUPNIR_CORRIDORS.contains(from.country());
        return WESTERN_CORRIDORS.contains(from.country()) && WESTERN_CORRIDORS.contains(to.country());
    }

    private void anomalies(Client client, ZoneId zone, Merchant merchant) {
        Account account = client.primary();
        long time = Period.localDate(account.opened, zone).plusDays(50).atTime(17, 45).atZone(zone).toEpochSecond();
        if (!active(account, time + 40 * DAY)) return;
        int id = client.person().id;
        long amount = inCurrency(account, 72_300, time);
        if (id % 89 == 0) {
            events.add(ordinary(account, "purchase", inCurrency(account, 100, time), time,
                    merchant.id(), "verification", "card_verification", 0));
        } else if (id % 97 == 0) {
            events.add(ordinary(account, "purchase", amount, time, merchant.id(), null, null, 0));
            events.add(ordinary(account, "purchase", amount, time + 1, merchant.id(), null, "double_charge", id));
            events.add(ordinary(account, "reversal", amount, time + 520, merchant.id(), null, "double_charge_reversal", id));
        } else if (id % 101 == 0) {
            events.add(ordinary(account, "purchase", amount, time, merchant.id(), null, "late_refund_purchase", -id));
            events.add(ordinary(account, "refund", amount, time + 40 * DAY, merchant.id(), null, "late_refund", -id));
        }
    }

    private boolean active(Account account, long time) {
        return time < cutoff && time >= ctx.period().startEpoch() && account.active(time);
    }

    private void closeOnExit(Account account) {
        if (account.closed != null) {
            events.add(new Event(account.closed, account, null, "closure", 0, 0, null,
                    "Счёт в другом банке", null, null, null, null, null, null, null, 0));
        }
    }

    private void credit(Account account, String kind, long amount, long time, String counterparty) {
        events.add(new Event(time, account, null, kind, amount, 0, null,
                counterparty, null, null, null, null, null, null, null, 0));
    }

    private static Event ordinary(Account account, String kind, long amount, long time, Integer merchant,
                                  String reason, String anomaly, int chain) {
        return new Event(time, account, null, kind, amount, 0, merchant,
                null, null, null, null, null, null, reason, anomaly, chain);
    }
}
