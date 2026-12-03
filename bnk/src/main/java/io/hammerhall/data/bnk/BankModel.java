package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.BankPopulation.Person;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.Rng;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class BankModel {
    static final long DAY = 86_400L;

    record Card(int id, long issued, long expires, Long blocked, Integer replaces, boolean virtual, String network) {
        boolean valid(long at) {
            return issued <= at && at < expires && (blocked == null || at < blocked);
        }
    }

    record SavingsMovement(long at, long balanceKop) {
    }

    static final class Account {
        final int id;
        final Person person;
        final String kind;
        final long opened;
        final Long closed;
        final List<Card> cards = new ArrayList<>();
        final List<SavingsMovement> savingsMovements;
        long balance;
        long reserved;

        Account(int id, Person person, String kind, long opened, Long closed) {
            this.id = id;
            this.person = person;
            this.kind = kind;
            this.opened = opened;
            this.closed = closed;
            savingsMovements = kind.equals("savings") && person.bank == BankCatalog.DRAUPNIR ? new ArrayList<>() : null;
        }

        boolean active(long at) {
            return opened <= at && (closed == null || at < closed);
        }

        BankCurrency currency() {
            return person.bank.currency();
        }
    }

    record Client(Person person, Account primary, Account second, boolean dormant, boolean mainBank, String channel) {
    }

    record Merchant(int id, String country, String name, int mcc, Integer city) {
    }

    record Event(long at, Account account, Account peer, String kind, long amount, long peerAmount,
                 Integer merchant, String counterparty, String source, String reference, Long sourcePayment,
                 Long amountRubKop, BigDecimal fx, String reason, String anomaly, int chain) {
        boolean card() {
            return switch (kind) {
                case "purchase", "refund", "withdrawal", "reversal" -> true;
                default -> false;
            };
        }

        boolean credit() {
            return switch (kind) {
                case "opening", "salary", "advance", "income", "refund", "reversal", "sbp_c2b_refund" -> true;
                default -> false;
            };
        }

        boolean linked() {
            return source != null && anomaly == null;
        }
    }

    final List<Client> clients = new ArrayList<>();
    final List<Account> accounts = new ArrayList<>();
    final List<Merchant> merchants = new ArrayList<>();
    final Map<BankCatalog.Bank, List<Client>> byBank = new LinkedHashMap<>();
    final Map<BankCatalog.Bank, List<Merchant>> merchantByBank = new LinkedHashMap<>();
    private int cardId;

    static LocalDate utc(long at) {
        return Instant.ofEpochSecond(at).atOffset(ZoneOffset.UTC).toLocalDate();
    }

    static long inCurrency(Account account, long rubKop, long at) {
        BankCurrency currency = account.currency();
        return Math.max(1, currency.fromRubKop(rubKop, currency.rate(utc(at))));
    }

    static long linkedAmount(Account account, long rubKop, long at) {
        BankCurrency currency = account.currency();
        long result = currency.fromRubKop(rubKop, currency.rate(utc(at)));
        if (result <= 0) throw new IllegalStateException("Сумма связи округлилась до нуля");
        return result;
    }

    void establishPopulation(BankPopulation population, GenContext ctx, long cutoff) {
        for (BankCatalog.Bank bank : BankCatalog.BANKS) byBank.put(bank, new ArrayList<>());
        long start = ctx.period().startEpoch();
        for (Person person : population.people) {
            Rng rng = ctx.stream("bank.accounts").at(person.id);
            long last = person.lastSourceEvent();
            long firstPayment = person.merchantPayments.stream().mapToLong(MerchantLedger.Payment::at).min().orElse(cutoff);
            long firstBooking = person.bookings.stream().mapToLong(AirBookings.Booking::bookedAt).min().orElse(cutoff);
            long entered = Math.max(start, Math.min(Math.min(firstPayment, firstBooking) - 1, start + rng.between(0, 100) * DAY));
            if (entered >= cutoff) entered = start;
            long exit = Math.max(entered + 30 * DAY, last + DAY);
            Long closed = rng.chance(0.045) && exit + 2 * DAY < cutoff
                    ? Math.min(cutoff - 1, exit + rng.between(1, 180) * DAY) : null;
            Account primary = account(person, "card", entered, closed);
            cards(primary, cutoff, rng);
            Account second = rng.chance(0.64)
                    ? account(person, rng.chance(0.55) ? "current" : "savings", entered, closed) : null;
            Client client = new Client(person, primary, second, rng.chance(0.09), rng.chance(0.65),
                    rng.pick(List.of("app", "branch", "partner", "referral")));
            clients.add(client);
            byBank.get(person.bank).add(client);
        }
    }

    private Account account(Person person, String kind, long opened, Long closed) {
        Account account = new Account(accounts.size() + 1, person, kind, opened, closed);
        accounts.add(account);
        return account;
    }

    private void cards(Account account, long cutoff, Rng rng) {
        Integer previous = null;
        long issued = account.opened;
        int firstTerm = rng.chance(0.36) ? rng.between(6, 20) : 36;
        while (issued < cutoff && account.active(issued)) {
            long expires = YearMonth.from(utc(issued)).plusMonths(previous == null ? firstTerm : 36)
                    .atDay(1).atStartOfDay(ZoneOffset.UTC).toEpochSecond();
            long blockedAt = issued + rng.between(20, 120) * DAY;
            Long blocked = previous == null && rng.chance(0.035) && blockedAt < Math.min(cutoff, expires)
                    && account.active(blockedAt) ? blockedAt : null;
            String network = account.person.bank.cardNetwork();
            if (account.currency() != BankCurrency.RUB && rng.chance(0.36)) {
                network = "Visa".equals(network) ? "Mastercard" : "Visa";
            }
            Card card = new Card(++cardId, issued, expires, blocked, previous, rng.chance(0.3), network);
            account.cards.add(card);
            previous = card.id();
            issued = blocked == null ? expires : blocked;
        }
    }

    void establishMerchants(BankPopulation population, GenContext ctx) {
        merchant("RU", "Кременъ", 5732, null);
        merchant("RU", "Свартальвхейм", 4899, null);
        merchant("RU", "Авиалинии Перегрина", 4511, null);
        int[] mcc = {5411, 5812, 5541, 4121, 5912, 5691, 5942, 5999};
        String[] genres = {"Market", "Kitchen", "Fuel", "Transit", "Health", "Textile", "Books", "Goods"};
        String[] brands = {"Amber", "Juniper", "Birch", "Rowan", "Quill", "Copper", "Moss", "Flint"};
        for (BankCatalog.Bank bank : BankCatalog.BANKS) {
            List<Merchant> points = new ArrayList<>();
            Rng rng = ctx.stream("bank.merchants").at(bank.id());
            for (int i = 0; i < 43; i++) {
                int category = i % mcc.length;
                int id = population.city(bank, rng).id();
                points.add(merchant(bank.country(), brands[(i / mcc.length) % brands.length] + " " + genres[category],
                        mcc[category], rng.chance(0.15) ? null : id));
            }
            merchantByBank.put(bank, points);
        }
    }

    private Merchant merchant(String country, String name, int mcc, Integer city) {
        Merchant merchant = new Merchant(merchants.size() + 1, country, name, mcc, city);
        merchants.add(merchant);
        return merchant;
    }
}
