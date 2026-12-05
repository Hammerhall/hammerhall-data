package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.io.TsvIn;
import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.people.People;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Самопроверки сбережений по готовым файлам выпуска (независимо от исполнения): кешбэк, вклады, обмен юаней. В
 * {@code full} кешбэк и юани сверяются на выборке клиентов ({@code id % шаг == 0}, ≈ 20 тыс. клиентов).
 */
public final class SavingsChecks {
    private SavingsChecks() {
    }

    /** Счёт выпуска: владелец, вид, валюта. */
    record Account(long client, String kind, String currency) {
    }

    static Path file(GenContext ctx, String table) {
        return ctx.config().out().resolve(table + ".tsv.gz");
    }

    static Map<Long, Account> accounts(GenContext ctx) throws IOException {
        Map<Long, Account> out = new HashMap<>();
        TsvIn.read(file(ctx, "accounts"), r -> out.put(r.getLong("id"),
                new Account(r.getLong("client_id"), r.get("kind"), r.get("currency"))));
        return out;
    }

    static ZoneId zone(Client c, World w) {
        return ZoneId.of(c.zone != null ? c.zone : w.bank(c.bankId).zone());
    }

    /** Кешбэк: строки = выплата, начисление = ставка × траты в пределах лимита, траты = покупки месяца по группе. */
    public static void cashback(GenContext ctx, CheckReport report) {
        try {
            World w = ctx.get(World.KEY);
            Map<Long, Client> clients = new HashMap<>();
            for (Client c : ctx.get(People.KEY).clients()) clients.put(c.id, c);
            long step = Math.max(1, clients.size() / 20_000);
            Map<Long, String> mcc = new HashMap<>();
            TsvIn.read(file(ctx, "merchants"), r -> mcc.put(r.getLong("id"), r.get("mcc")));
            Map<Long, Account> acc = accounts(ctx);
            Map<Long, Long> payout = new HashMap<>();
            TsvIn.read(file(ctx, "transfers"), r -> {
                if (r.get("kind").equals("cashback")) payout.put(r.getLong("id"), r.getMinor("amount"));
            });
            Map<Long, Long> byTransfer = new HashMap<>();
            Map<String, Long> spentRow = new HashMap<>();
            Map<String, Long> monthTotal = new HashMap<>();
            List<String> bad = new ArrayList<>();
            long[] rows = {0};
            TsvIn.read(file(ctx, "cashback"), r -> {
                rows[0]++;
                long amount = r.getMinor("amount");
                long spent = r.getMinor("spent");
                double pct = Double.parseDouble(r.get("rate_pct"));
                String cur = acc.get(r.getLong("account_id")).currency();
                long full = Cashback.accrue(spent, pct, cur);
                if (amount <= 0 || amount > full) bad.add("начисление " + r.get("id") + ": " + amount + " при " + full);
                if (!r.isNull("transfer_id")) byTransfer.merge(r.getLong("transfer_id"), amount, Long::sum);
                else bad.add("без выплаты: " + r.get("id"));
                String key = r.get("client_id") + "/" + r.get("month");
                monthTotal.merge(key + "/" + cur, amount, Long::sum);
                if (r.getLong("client_id") % step == 0) spentRow.put(key + "/" + r.get("category"), spent);
            });
            for (var e : byTransfer.entrySet()) {
                Long p = payout.get(e.getKey());
                if (p == null || p.longValue() != e.getValue()) bad.add("выплата " + e.getKey() + ": " + p + " ≠ " + e.getValue());
            }
            for (var e : monthTotal.entrySet()) {
                String cur = e.getKey().substring(e.getKey().lastIndexOf('/') + 1);
                if (e.getValue() > Cashback.cap(cur)) bad.add("сверх лимита: " + e.getKey());
            }
            // траты месяца по группе — по операциям выборки
            Map<String, Long> spentOps = new HashMap<>();
            Set<String> months = new HashSet<>();
            for (String k : spentRow.keySet()) months.add(k.substring(0, k.lastIndexOf('/')));
            TsvIn.read(file(ctx, "card_operations"), r -> {
                if (!r.get("kind").equals("purchase") || !r.get("status").equals("approved")) return;
                Account a = acc.get(r.getLong("account_id"));
                if (a.client() % step != 0) return;
                Client c = clients.get(a.client());
                LocalDate d = Period.localDate(r.getLong("operated_at"), zone(c, w));
                String key = a.client() + "/" + YearMonth.from(d).atDay(1);
                if (!months.contains(key)) return;
                String cat = Categories.of(w, mcc.get(r.getLong("merchant_id")));
                spentOps.merge(key + "/" + cat, r.getMinor("amount"), Long::sum);
            });
            long mismatched = 0;
            for (var e : spentRow.entrySet()) {
                long ops = spentOps.getOrDefault(e.getKey(), 0L);
                if (ops != e.getValue()) {
                    mismatched++;
                    if (bad.size() < 20) bad.add("траты " + e.getKey() + ": в строке " + e.getValue() + ", по операциям " + ops);
                }
            }
            report.expectNone("cashback: начисление = ставка × траты, лимит, выплата, траты по операциям",
                    bad.size(), bad.subList(0, Math.min(5, bad.size())),
                    "строк " + rows[0] + ", выплат " + byTransfer.size() + ", сверено трат " + spentRow.size()
                            + " (шаг выборки " + step + ")");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Вклады: пополнены на сумму вклада; закрытые — пусты, вернули сумму и проценты; проценты — по условиям. */
    public static void deposits(GenContext ctx, CheckReport report) {
        try {
            record Dep(long id, long account, long amount, double pct, LocalDate opened, LocalDate matures, boolean cap,
                       String status) {
            }
            List<Dep> deps = new ArrayList<>();
            TsvIn.read(file(ctx, "deposits"), r -> deps.add(new Dep(r.getLong("id"), r.getLong("account_id"),
                    r.getMinor("amount"), Double.parseDouble(r.get("rate_pct")), LocalDate.parse(r.get("opened_on")),
                    LocalDate.parse(r.get("matures_on")), r.get("capitalization").equals("t"), r.get("status"))));
            Map<Long, Dep> byAccount = new HashMap<>();
            for (Dep d : deps) byAccount.put(d.account(), d);
            Map<Long, Account> acc = accounts(ctx);
            Map<Long, LocalDate> closed = new HashMap<>();
            TsvIn.read(file(ctx, "accounts"), r -> {
                if (byAccount.containsKey(r.getLong("id")) && !r.isNull("closed_on")) {
                    closed.put(r.getLong("id"), LocalDate.parse(r.get("closed_on")));
                }
            });
            Map<Long, Long> funded = new HashMap<>();
            Map<Long, Long> interestIn = new HashMap<>();
            Map<String, Long> interestMain = new HashMap<>();
            Map<Long, Long> withdrawn = new HashMap<>();
            TsvIn.read(file(ctx, "transfers"), r -> {
                if (!r.get("status").equals("completed")) return;
                String kind = r.get("kind");
                Long rec = r.isNull("recipient_account_id") ? null : r.getLong("recipient_account_id");
                Long snd = r.isNull("sender_account_id") ? null : r.getLong("sender_account_id");
                if (kind.equals("deposit") && rec != null && byAccount.containsKey(rec)) funded.merge(rec, r.getMinor("amount"), Long::sum);
                if (kind.equals("interest") && rec != null && byAccount.containsKey(rec)) interestIn.merge(rec, r.getMinor("amount"), Long::sum);
                if (kind.equals("interest") && !r.isNull("reference") && r.get("reference").startsWith("D-")
                        && (rec == null || !byAccount.containsKey(rec))) {
                    interestMain.merge(r.get("reference"), r.getMinor("amount"), Long::sum);
                }
                if (kind.equals("withdrawal") && snd != null && byAccount.containsKey(snd)) withdrawn.merge(snd, r.getMinor("amount"), Long::sum);
            });
            List<String> bad = new ArrayList<>();
            int matured = 0;
            for (Dep d : deps) {
                String cur = acc.get(d.account()).currency();
                long f = funded.getOrDefault(d.account(), 0L);
                if (f != d.amount()) bad.add("вклад " + d.id() + ": пополнен " + f + " из " + d.amount());
                boolean ended = closed.containsKey(d.account());
                if (ended != !d.status().equals("active")) bad.add("вклад " + d.id() + ": статус " + d.status());
                if (!ended) continue;
                matured++;
                long in = interestIn.getOrDefault(d.account(), 0L);
                long out = withdrawn.getOrDefault(d.account(), 0L);
                if (out != f + in) bad.add("вклад " + d.id() + ": снято " + out + " ≠ " + f + " + " + in);
                if (!d.cap()) {
                    LocalDate end = closed.get(d.account());
                    double pct = d.status().equals("closed_early") ? SavingsRates.DEMAND_PCT : d.pct();
                    long want = SavingsRates.interest(f, pct, ChronoUnit.DAYS.between(d.opened(), end), cur);
                    long got = interestMain.getOrDefault("D-" + d.id(), 0L);
                    if (want != got) bad.add("вклад " + d.id() + ": проценты " + got + ", по условиям " + want);
                } else if (d.status().equals("matured") && in <= 0) {
                    bad.add("вклад " + d.id() + ": нет капитализации");
                }
            }
            report.expectNone("deposits: пополнение = сумма, закрытые вернули сумму и проценты по условиям", bad.size(),
                    bad.subList(0, Math.min(5, bad.size())), "вкладов " + deps.size() + ", закрытых " + matured);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Обмен юаней: комиссия — спред от суммы, зачислено — по курсу дня набора. */
    public static void yuan(GenContext ctx, CheckReport report) {
        try {
            World w = ctx.get(World.KEY);
            Map<Long, Client> clients = new HashMap<>();
            for (Client c : ctx.get(People.KEY).clients()) clients.put(c.id, c);
            Map<Long, Account> acc = accounts(ctx);
            List<String> bad = new ArrayList<>();
            long[] n = {0};
            TsvIn.read(file(ctx, "transfers"), r -> {
                if (!r.get("kind").equals("fx") || !r.get("status").equals("completed")) return;
                n[0]++;
                long amount = r.getMinor("amount");
                String cur = r.get("currency");
                long fee = r.getMinor("fee");
                long wantFee = SavingsRates.units(amount * SavingsRates.FX_SPREAD_PCT / 100.0, cur);
                if (fee != wantFee) bad.add("обмен " + r.get("id") + ": комиссия " + fee + " ≠ " + wantFee);
                Account a = acc.get(r.getLong("sender_account_id"));
                Client c = clients.get(a.client());
                LocalDate d = Period.localDate(r.getLong("completed_at"), zone(c, w));
                long want = w.convert(amount, cur, r.get("recipient_currency"), d);
                if (r.isNull("recipient_amount") || r.getMinor("recipient_amount") != want) {
                    bad.add("обмен " + r.get("id") + ": зачислено " + r.get("recipient_amount") + " ≠ " + want);
                }
            });
            Bank home = w.bank(1);
            report.expectNone("yuan: обмен по курсу дня, спред " + SavingsRates.FX_SPREAD_PCT + " % (" + home.name() + ")",
                    bad.size(), bad.subList(0, Math.min(5, bad.size())), "обменов " + n[0]);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
