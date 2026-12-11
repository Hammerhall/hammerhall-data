package io.hammerhall.data.hld.close;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.assets.Assets;
import io.hammerhall.data.hld.book.Currencies;
import io.hammerhall.data.hld.book.Doc;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Chart;
import io.hammerhall.data.hld.model.Fx;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.model.Src;
import io.hammerhall.data.hld.payroll.Taxes;
import io.hammerhall.data.hld.people.Staff;
import io.hammerhall.data.hld.verify.SourceRefs;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Закрытие периодов по месяцам: амортизация ОС и НМА, ввод фильмов в день премьеры, выбытие узлов, переоценка валюты и
 * цифровой валюты, проценты по займам группы и на остатки в банке, НДС за квартал (вычеты), налог на прибыль, платежи
 * через единый налоговый счёт 28-го, дивиденды в мае, зеркало счетов в банке, закрытие 20/26/44 и 90, 91 → 99,
 * реформация в конце года; ручные операции; периоды и чек-лист закрытия.
 */
public final class CloseModule implements Module {
    @Override
    public String name() {
        return "close";
    }

    @Override
    public List<String> requires() {
        return List.of("payroll", "ap");
    }

    @Override
    public List<String> tables() {
        return List.of("fixed_assets", "leases", "lease_schedule", "periods", "close_tasks");
    }

    static final long NOW = 1_819_756_800L;
    private GenContext ctx;
    private Journal j;
    private Refs refs;
    private Staff staff;
    private Fx fx;
    private Flows flows;
    private Assets as;
    private Taxes taxes;
    private Periods periods;
    private final TreeMap<LocalDate, Double> key = new TreeMap<>();
    private final long[] loanProd = new long[Journal.MONTHS + 1], loanVigrid = new long[Journal.MONTHS + 1];
    private final long[][] vatDue = new long[13][Journal.MONTHS + 3], profitDue = new long[13][Journal.MONTHS + 3];
    private final long[][] profitYtd = new long[13][4];
    private final int c01 = Items.id("C01"), c04 = Items.id("C04"), c05 = Items.id("C05"), c14 = Items.id("C14"), c16 = Items.id("C16"),
            c17 = Items.id("C17"), e25 = Items.id("E25"), e28 = Items.id("E28"), e29 = Items.id("E29"), e31 = Items.id("E31"),
            i16 = Items.id("I16"), i17 = Items.id("I17");

    @Override
    public void generate(GenContext ctx) throws IOException {
        this.ctx = ctx;
        j = ctx.get(Journal.KEY);
        refs = ctx.get(Refs.KEY);
        staff = ctx.get(Staff.KEY);
        fx = ctx.get(Fx.KEY);
        flows = ctx.get(Flows.KEY);
        as = ctx.get(Assets.KEY);
        taxes = ctx.get(Taxes.KEY);
        Tsv.Reader k = HldInputs.open(ctx.config(), "bnk_key_rates");
        int kv = k.col("valid_from"), kr = k.col("rate");
        k.each(r -> key.put(r.getDate(kv), r.getDouble(kr)));
        periods = ctx.get(Periods.KEY);
        for (int m = 1; m < Journal.MONTHS; m++) {
            YearMonth ym = Journal.ym(m);
            if (Journal.at(ym.atDay(1), 0, 0) >= NOW) break;
            // месяц закрывается, если первый рабочий день после него — до «сейчас» (август 2027 — ещё в закрытии)
            boolean closing = workdayAt(m, 1, 1) < NOW;
            if (closing) {
                depreciation(m);
                revaluation(m);
                loans(m);
                bankInterest(m);
                if (ym.getMonthValue() % 3 == 0) vat(m);
            }
            taxPayments(m);
            if (closing && ym.getMonthValue() == 5) dividends(m);
            if (closing && ym.getMonthValue() % 3 == 0) profitTax(m);
            if (closing) manual(m);
            mirror(m);
            if (closing) {
                closeMonth(m);
                if (ym.getMonthValue() == 12) reformation(m);
            }
        }
        ctx.put(DIVIDENDS, DIVIDENDS_LOG);
        writeTables();
        ctx.log("закрытие: книга — документов " + j.documents() + ", строк " + j.lines());
    }

    private Staff.Emp chief(int entity, LocalDate d) {
        return staff.who(Group.FENSALIR, "accountant", d, entity);
    }

    /** Регламентный документ закрытия месяца: проведён в рабочий день закрытия. */
    private Doc routine(int entity, String kind, LocalDate date, String comment, int m, int workday) {
        long posted = periods.capRoutine(entity, date, workdayAt(m, workday, entity));
        return j.doc(entity, kind, date, Journal.at(date, 23, 0)).routine().posted(posted).created(posted - 1800).comment(comment);
    }

    private long workdayAt(int m, int workday, int entity) {
        LocalDate x = Journal.ym(m).atEndOfMonth();
        int n = workday;
        while (n > 0) {
            x = x.plusDays(1);
            if (ctx.calendar().isWorking(x)) n--;
        }
        return Journal.at(x, 10 + entity % 6, 15);
    }

    // ---------------------------------------------------------------- амортизация, ввод фильмов, выбытие

    private String depAccount(Assets.Asset a) {
        return switch (a.entity) {
            case Group.KREMEN, Group.DELIVERY, Group.ODIN, Group.NINE -> "44.01";
            case Group.HVERGELMIR, Group.PROD -> "20.01";
            default -> "26";
        };
    }

    private void depreciation(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        LocalDate end = ym.atEndOfMonth();
        // ввод фильмов в день премьеры: накопленное на 08.05 → 04.01
        for (Assets.Film f : as.films.values()) {
            if (f.premiere == null || !YearMonth.from(f.premiere).equals(ym)) continue;
            Assets.Asset a = as.all.get(f.asset - 1);
            long cost = j.wip(a.id);
            if (cost <= 0) continue;
            a.cost = cost;
            a.account = "04.01";
            Doc d = j.doc(Group.PROD, "asset_commissioning", f.premiere, Journal.at(f.premiere, 12, 0)).user(chief(Group.PROD, f.premiere).id)
                    .amount(cost).comment("Ввод НМА в день премьеры: " + a.name);
            d.dr("04.01", cost).asset(a.id).ou(a.ou);
            d.cr("08.05", cost).asset(a.id).item(Items.id("C18"));
            j.post(d);
        }
        for (Group.Entity e : Group.ENTITIES) {
            Doc d = routine(e.id(), "depreciation", end, "Амортизация ОС и НМА за " + ym, m, 2);
            long total = 0;
            for (Assets.Asset a : as.all) {
                if (a.entity != e.id() || a.placed == null || !a.placed.isBefore(ym.atDay(1)) || a.cost == 0) continue;
                long monthsUsed = YearMonth.from(a.placed).until(ym, java.time.temporal.ChronoUnit.MONTHS);
                if (monthsUsed > a.life) continue;
                if (a.disposed != null && !a.disposed.isAfter(ym.atDay(1))) continue;
                long dep = a.cost / a.life;
                boolean film = a.kind.equals("film");
                d.dr(film ? "20.01" : depAccount(a), dep).ou(a.ou).asset(a.id).item(e25);
                d.cr(film ? "05" : "02.01", dep).asset(a.id);
                d.next();
                total += dep;
            }
            d.amount(total);
            if (total > 0) j.post(d);
            // выбытие узлов сети: списание остаточной стоимости
            for (Assets.Asset a : as.all) {
                if (a.entity != e.id() || a.disposed == null || !YearMonth.from(a.disposed).equals(ym) || a.placed == null) continue;
                long used = Math.min(a.life, Math.max(0, YearMonth.from(a.placed).until(ym, java.time.temporal.ChronoUnit.MONTHS)));
                long acc = a.cost / a.life * used;
                Doc x = j.doc(e.id(), "manual", a.disposed, Journal.at(a.disposed, 16, 0)).user(chief(e.id(), a.disposed).id).amount(a.cost)
                        .comment("Списание выбывшего ОС: " + a.name);
                x.dr("02.01", acc).asset(a.id);
                x.dr("91.02", a.cost - acc).asset(a.id).item(Items.id("E30"));
                x.cr("01.01", a.cost).asset(a.id).ou(a.ou);
                j.post(x);
            }
        }
    }

    // ---------------------------------------------------------------- переоценка

    private void revaluation(int m) throws IOException {
        LocalDate end = Journal.ym(m).atEndOfMonth();
        String[] accs = {"52", "62.21", "60.21", "47.04", "58.41"};
        for (Group.Entity e : Group.ENTITIES) {
            Doc d = routine(e.id(), "fx_revaluation", end, "Переоценка валюты и цифровой валюты на " + end, m, 2);
            long sum = 0;
            for (String acc : accs) {
                for (String cur : Currencies.ALL) {
                    if (cur.equals("RUB") || !fx.has(cur)) continue;
                    long[] b = j.currencyBalance(e.id(), acc, cur);
                    if (b[0] == 0 && b[1] == 0) continue;
                    long target = Math.round(b[0] / 1e8 * fx.rate(cur, end) * 100);
                    long diff = target - b[1];
                    if (diff == 0) continue;
                    if (diff > 0) {
                        d.dr(acc, diff).cur(cur, 0).item(c01);
                        d.cr("91.01", diff).item(i17);
                    } else {
                        d.dr("91.02", -diff).item(e29);
                        d.cr(acc, -diff).cur(cur, 0).item(c01);
                    }
                    d.next();
                    sum += Math.abs(diff);
                }
            }
            d.amount(sum);
            if (sum > 0) j.post(d);
        }
    }

    // ---------------------------------------------------------------- займы и проценты

    private double key(LocalDate d) {
        var e = key.floorEntry(d);
        return e == null ? 17.0 : e.getValue();
    }

    /** Займы «Бильскирнира» «Продакшн» и «Играм»: ключевая + 2 п. п., проценты ежемесячно, транши «Продакшн» — раз в полгода. */
    private void loans(int m) throws IOException {
        LocalDate end = Journal.ym(m).atEndOfMonth();
        if (m == 1) {
            loanProd[0] = io.hammerhall.data.hld.assets.AssetsModule.LOAN_PROD;
            loanVigrid[0] = io.hammerhall.data.hld.assets.AssetsModule.LOAN_VIGRID;
        }
        loanProd[m] = loanProd[m - 1];
        loanVigrid[m] = loanVigrid[m - 1];
        if (Journal.ym(m).getMonthValue() % 6 == 1) {
            LocalDate d = Journal.ym(m).atDay(10);
            loanProd[m] += tranche(Group.PROD, d, 600_000_000_00L, true);
        }
        if (Journal.ym(m).getMonthValue() % 3 == 0 && loanVigrid[m] > 0) {
            LocalDate d = end.minusDays(3);
            long part = Math.min(loanVigrid[m], 25_000_000_00L);
            loanVigrid[m] -= tranche(Group.VIGRID, d, part, false);
        }
        double r = (key(end) + 2) / 100 / 12;
        interest(Group.PROD, end, Math.round(loanProd[m] * r), m);
        interest(Group.VIGRID, end, Math.round(loanVigrid[m] * r), m);
    }

    private long tranche(int borrower, LocalDate d, long amount, boolean issue) throws IOException {
        long t = Journal.at(d, 12, 0);
        if (t >= NOW) return 0;
        int b = Group.BILSKIRNIR;
        int cpB = refs.groupCp[borrower], cpL = refs.groupCp[b];
        int ctL = refs.contract(b, cpB, "ic_loan"), ctB = refs.contract(borrower, cpL, "ic_loan");
        Doc l = j.doc(b, "loan", d, t).user(staff.who(b, "treasury", d, borrower).id).cp(cpB).ct(ctL).amount(amount)
                .comment(issue ? "Выдача займа" : "Возврат займа");
        if (issue) {
            l.dr("58.03", amount).cp(cpB).ct(ctL).ic(borrower);
            l.cr("51", amount).item(c16);
        } else {
            l.dr("51", amount).item(c04);
            l.cr("58.03", amount).cp(cpB).ct(ctL).ic(borrower);
        }
        long tl = j.post(l);
        flows.stmt(b, d, t, !issue, amount, cpB, (issue ? "Выдача займа по договору " : "Возврат займа по договору ") + ctL, tl).payer =
                Group.get(borrower).name();
        Doc x = j.doc(borrower, "loan", d, t + 60).user(staff.who(borrower, "chief_accountant", d, b).id).cp(cpL).ct(ctB).amount(amount)
                .comment(issue ? "Получение займа" : "Возврат займа");
        if (issue) {
            x.dr("51", amount).item(c04);
            x.cr("67.03", amount).cp(cpL).ct(ctB).ic(b);
        } else {
            x.dr("67.03", amount).cp(cpL).ct(ctB).ic(b);
            x.cr("51", amount).item(c16);
        }
        long tx = j.post(x);
        flows.stmt(borrower, d, t + 60, issue, amount, cpL, (issue ? "Заём по договору " : "Возврат займа по договору ") + ctB, tx).payer =
                Group.get(b).name();
        return amount;
    }

    private void interest(int borrower, LocalDate end, long amount, int m) throws IOException {
        if (amount <= 0) return;
        int b = Group.BILSKIRNIR, cpB = refs.groupCp[borrower], cpL = refs.groupCp[b];
        int ctL = refs.contract(b, cpB, "ic_loan"), ctB = refs.contract(borrower, cpL, "ic_loan");
        Doc l = routine(b, "loan_interest", end, "Проценты по займу за " + Journal.ym(m), m, 3).cp(cpB).ct(ctL).amount(amount);
        l.dr("76.09", amount).cp(cpB).ct(ctL).ic(borrower);
        l.cr("91.01", amount).item(i16).ic(borrower);
        j.post(l);
        Doc x = routine(borrower, "loan_interest", end, "Проценты по займу за " + Journal.ym(m), m, 3).cp(cpL).ct(ctB).amount(amount);
        x.dr("91.02", amount).item(e28).ic(b);
        x.cr("67.04", amount).cp(cpL).ct(ctB).ic(b);
        j.post(x);
        // уплата процентов — 10-го числа следующего месяца
        LocalDate pay = end.plusDays(10);
        long t = Journal.at(pay, 12, 30);
        if (t >= NOW) return;
        Doc p = j.doc(borrower, "payment_out", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, borrower).id).cp(cpL).ct(ctB).amount(amount)
                .comment("Уплата процентов по займу");
        p.dr("67.04", amount).cp(cpL).ct(ctB).ic(b);
        p.cr("51", amount).item(c16);
        long tp = j.post(p);
        flows.stmt(borrower, pay, t, false, amount, cpL, "Проценты по договору займа " + ctB, tp).payer = Group.get(b).name();
        Doc r = j.doc(b, "payment_in", pay, t + 60).routine().cp(cpB).ct(ctL).amount(amount).comment("Проценты по займу получены");
        r.dr("51", amount).item(c04);
        r.cr("76.09", amount).cp(cpB).ct(ctL).ic(borrower);
        long tr = j.post(r);
        flows.stmt(b, pay, t + 60, true, amount, cpB, "Проценты по договору займа " + ctL, tr).payer = Group.get(borrower).name();
    }

    /** Проценты «Драупнира» на остатки юрлиц группы: ключевая − 4 п. п. от среднего остатка месяца. */
    private void bankInterest(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        LocalDate end = ym.atEndOfMonth();
        double rate = Math.max(0, key(end) - 4) / 100 / 365;
        for (Group.Entity e : Group.ENTITIES) {
            if (e.id() == Group.DRAUPNIR) continue;
            long[] bal = j.dailyBankBalance(e.id());
            double sum = 0;
            for (LocalDate d = ym.atDay(1); !d.isAfter(end); d = d.plusDays(1)) sum += Math.max(0, bal[Journal.dayIndex(d)]) * rate;
            long amt = Math.round(sum);
            if (amt <= 0) continue;
            int cp = refs.groupCp[Group.DRAUPNIR];
            Doc d = routine(e.id(), "bank_interest", end, "Проценты банка на остаток по счёту за " + ym, m, 1).cp(cp).amount(amt);
            d.dr("51", amt).item(c04);
            d.cr("91.01", amt).item(i16).ic(Group.DRAUPNIR);
            j.post(d);
            Doc b = routine(Group.DRAUPNIR, "bank_interest", end, "Проценты на остаток: " + e.name(), m, 1).cp(refs.groupCp[e.id()]).amount(amt);
            b.dr("90.02.3", amt).item(Items.id("E10")).ic(e.id());
            b.cr("55.31", amt).item(c01);
            j.post(b);
        }
    }

    // ---------------------------------------------------------------- налоги

    private void vat(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        LocalDate end = ym.atEndOfMonth();
        String[] in = {"19.01", "19.03", "19.04"};
        for (Group.Entity e : Group.ENTITIES) {
            Doc d = routine(e.id(), "vat_close", end, "НДС за " + ym.getYear() + " кв. " + (ym.getMonthValue() / 3) + ": вычеты", m, 6);
            long ded = 0;
            for (String a : in) {
                long b = j.balance(e.id(), a, m);
                if (b <= 0) continue;
                d.dr("68.02", b).item(c14);
                d.cr(a, b);
                d.next();
                ded += b;
            }
            d.amount(ded);
            if (ded > 0) j.post(d);
            long payable = -j.balance(e.id(), "68.02", m);
            if (payable > 0) {
                long third = payable / 3;
                vatDue[e.id()][m + 1] += third;
                vatDue[e.id()][m + 2] += third;
                vatDue[e.id()][m + 3] += payable - 2 * third;
            }
        }
    }

    /** Налог на прибыль за квартал: 25 % (IT — 5 %) с прибыли нарастающим итогом года минус начисленное. */
    private void profitTax(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        LocalDate end = ym.atEndOfMonth();
        int q = ym.getMonthValue() / 3 - 1;
        for (Group.Entity e : Group.ENTITIES) {
            long profit = 0;
            for (int k = 1; k < m; k++) if (Journal.ym(k).getYear() == ym.getYear()) profit += monthPL[e.id()][k];
            // текущий месяц ещё не закрыт: его обороты 90 и 91 (кроме 90.09 и 91.09)
            for (Chart.Account a : Chart.all()) {
                if (!a.postable() || a.code().equals("90.09") || a.code().equals("91.09")) continue;
                if (a.code().startsWith("90.") || a.code().startsWith("91.")) profit -= j.debit(e.id(), a.code(), m) - j.credit(e.id(), a.code(), m);
            }
            // затраты 20, 26, 44 месяца ещё не закрыты на 90 — тоже в расход
            for (String c : new String[]{"20.01", "26", "44.01", "44.31"}) profit -= j.balance(e.id(), c, m);
            long rate = e.it() ? 5 : 25;
            long ytdTax = Math.max(0, profit) * rate / 100;
            long prev = q == 0 ? 0 : profitYtd[e.id()][q - 1];
            if (ym.getYear() == 2025) prev = 0;
            long tax = ytdTax - prev;
            profitYtd[e.id()][q] = ytdTax;
            if (tax == 0) continue;
            Doc d = routine(e.id(), "month_close", end, "Налог на прибыль за " + ym.getYear() + " кв. " + (q + 1), m, 6).amount(Math.abs(tax));
            d.dr("99.02", tax).item(e31);
            d.cr("68.04", tax).item(c14);
            j.post(d);
            if (tax > 0) profitDue[e.id()][m + 1] += tax;
        }
    }

    /** Единый налоговый счёт: 28-го — НДФЛ и взносы прошлого месяца, НДС (треть квартала), налог на прибыль; НС и ПЗ — 15-го. */
    private void taxPayments(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        LocalDate pay = ym.atDay(28);
        while (!ctx.calendar().isWorking(pay)) pay = pay.plusDays(1);
        long t = Journal.at(pay, 11, 0);
        if (t >= NOW) return;
        for (Group.Entity e : Group.ENTITIES) {
            long ndfl = taxes.ndfl[e.id()][m - 1], con = taxes.contrib[e.id()][m - 1], vat = vatDue[e.id()][m], pr = profitDue[e.id()][m];
            long total = ndfl + con + vat + pr;
            if (total <= 0) continue;
            Doc d = j.doc(e.id(), "tax_payment", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, e.id()).id).cp(refs.taxCp).amount(total)
                    .comment("Единый налоговый платёж");
            d.dr("68.90", total).cp(refs.taxCp).item(c14);
            d.cr(e.cash(), total).item(c14);
            d.next();
            d.dr("68.01", ndfl).item(c14);
            d.dr("69.30", con).item(c14);
            d.dr("68.02", vat).item(c14);
            d.dr("68.04", pr).item(c14);
            d.cr("68.90", total).cp(refs.taxCp).item(c14);
            long temp = j.post(d);
            flows.stmt(e.id(), pay, t, false, total, refs.taxCp, "Единый налоговый платёж", temp).payer = "Казначейство: единый налоговый счёт";
            long inj = taxes.injury[e.id()][m - 1];
            if (inj > 0) {
                LocalDate p2 = ym.atDay(15);
                while (!ctx.calendar().isWorking(p2)) p2 = p2.plusDays(1);
                long t2 = Journal.at(p2, 11, 0);
                Doc s = j.doc(e.id(), "tax_payment", p2, t2).user(staff.who(Group.FENSALIR, "treasury", p2, e.id()).id).cp(refs.socialCp).amount(inj)
                        .comment("Взносы от несчастных случаев");
                s.dr("69.01", inj).cp(refs.socialCp).item(c14);
                s.cr(e.cash(), inj).item(c14);
                long ts = j.post(s);
                flows.stmt(e.id(), p2, t2, false, inj, refs.socialCp, "Страховые взносы на травматизм", ts).payer = "Социальный фонд";
            }
        }
    }

    // ---------------------------------------------------------------- дивиденды

    /** Май: половина прибыли прошлого года — участникам (у «Игр» 25 % — участнику вне группы). */
    private void dividends(int m) throws IOException {
        LocalDate decl = Journal.ym(m).atDay(15), pay = Journal.ym(m).atDay(28);
        while (!ctx.calendar().isWorking(decl)) decl = decl.plusDays(1);
        while (!ctx.calendar().isWorking(pay)) pay = pay.plusDays(1);
        for (Group.Entity e : Group.ENTITIES) {
            if (e.parent() == 0) continue;
            long retained = -j.balance(e.id(), "84.01", m - 1) - j.balance(e.id(), "84.02", m - 1);
            long lastYear = yearProfit[e.id()][Journal.ym(m).getYear() - 1 - 2025];
            long div = Math.min(retained, Math.max(0, lastYear / 2)) / 100_000_00L * 100_000_00L;
            if (div <= 0) continue;
            long toParent = div * e.share() / 100, toMinority = div - toParent;
            int pcp = refs.groupCp[e.parent()];
            Doc d = j.doc(e.id(), "dividend", decl, Journal.at(decl, 12, 0)).user(chief(e.id(), decl).id).amount(div)
                    .comment("Решение участников: дивиденды за " + (Journal.ym(m).getYear() - 1));
            d.dr("84.01", div).item(c17);
            d.cr("75.02", toParent).cp(pcp).ic(e.parent());
            d.cr("75.02", toMinority).cp(refs.minorityCp);
            j.post(d);
            Doc p = j.doc(e.parent(), "dividend", decl, Journal.at(decl, 12, 30)).user(chief(e.parent(), decl).id).amount(toParent).cp(refs.groupCp[e.id()])
                    .comment("Дивиденды к получению от " + e.name());
            p.dr("76.09", toParent).cp(refs.groupCp[e.id()]).ic(e.id());
            p.cr("91.01", toParent).item(Items.id("C05"));
            j.post(p);
            DIVIDENDS_LOG.add(new long[]{e.parent(), e.id(), m, toParent});
            long t = Journal.at(pay, 13, 0);
            if (t >= NOW) continue;
            Doc o = j.doc(e.id(), "payment_out", pay, t).user(staff.who(Group.FENSALIR, "treasury", pay, e.id()).id).amount(div).comment("Выплата дивидендов");
            o.dr("75.02", toParent).cp(pcp).ic(e.parent());
            o.dr("75.02", toMinority).cp(refs.minorityCp);
            o.cr(e.cash(), div).item(c17);
            long to = j.post(o);
            flows.stmt(e.id(), pay, t, false, toParent, pcp, "Дивиденды за " + (Journal.ym(m).getYear() - 1), to).payer = Group.get(e.parent()).name();
            if (toMinority > 0) {
                flows.stmt(e.id(), pay, t, false, toMinority, refs.minorityCp, "Дивиденды за " + (Journal.ym(m).getYear() - 1), to).payer =
                        refs.cpName.get(refs.minorityCp);
            }
            Doc r = j.doc(e.parent(), "payment_in", pay, t + 60).routine().cp(refs.groupCp[e.id()]).amount(toParent).comment("Дивиденды получены");
            r.dr(Group.get(e.parent()).cash(), toParent).item(c05);
            r.cr("76.09", toParent).cp(refs.groupCp[e.id()]).ic(e.id());
            long tr = j.post(r);
            flows.stmt(e.parent(), pay, t + 60, true, toParent, refs.groupCp[e.id()], "Дивиденды за " + (Journal.ym(m).getYear() - 1), tr).payer = e.name();
        }
    }

    private final long[][] yearProfit = new long[13][3];
    /** Дивиденды внутри группы: владелец, дочерняя, месяц книги, сумма (для консолидации). */
    public static final Key<List<long[]>> DIVIDENDS = Key.of("hld.dividends");
    private final List<long[]> DIVIDENDS_LOG = new ArrayList<>();
    private final long[][] monthPL = new long[13][Journal.MONTHS];

    // ---------------------------------------------------------------- ручные операции

    private void manual(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        RandomStreams.Stream st = ctx.stream("close.manual");
        RandomStreams.Stream jet = ctx.stream("planted.manual_jet");
        for (Group.Entity e : Group.ENTITIES) {
            Rng r = st.at(e.id(), m);
            int n = 1 + r.nextInt(3) + (ym.getMonthValue() % 3 == 0 ? 3 : 0);
            List<Integer> units = new ArrayList<>(staff.dept.get(e.id()).values());
            for (int k = 0; k < n; k++) {
                LocalDate d = ym.atEndOfMonth();
                long amount = Math.round(r.logNormal(400_000, 1.0)) * 100;
                int a = units.get(r.nextInt(units.size())), b = units.get(r.nextInt(units.size()));
                if (a == b) continue;
                Staff.Emp who = chief(e.id(), d);
                long posted = periods.cap(e.id(), d, workdayAt(m, 1 + r.nextInt(4), e.id()));
                Doc x = j.doc(e.id(), "manual", d, Journal.at(d, 18, 0)).user(who.id).posted(posted).created(posted - 3600)
                        .amount(amount).comment("Перераспределение затрат между подразделениями").flags(r.chance(0.2) ? Doc.CHANGED : 0);
                x.dr("26", amount).ou(a).item(Items.id("E30"));
                x.cr("26", amount).ou(b).item(Items.id("E30"));
                manualTemps.add(new long[]{j.post(x), e.id(), who.id, posted, amount});
            }
            // заложенное: невыясненные поступления (76.09) висят месяцами, часть разнесена позже
            if (ctx.stream("planted.suspense").unit(e.id() * 100L + m) < 0.08 && e.id() != Group.DRAUPNIR) {
                LocalDate d = ym.atDay(3 + r.nextInt(20));
                long t = Journal.at(d, 13, r.nextInt(60));
                long amount = Math.round(r.logNormal(60_000, 0.8)) * 100;
                Doc x = j.doc(e.id(), "payment_in", d, t).user(staff.who(Group.FENSALIR, "treasury", d, e.id()).id).cp(refs.unidentifiedCp)
                        .amount(amount).comment("Невыясненное поступление");
                x.dr("51", amount).item(c01);
                x.cr("76.09", amount).cp(refs.unidentifiedCp);
                long tx = j.post(x);
                flows.stmt(e.id(), d, t, true, amount, 0, "Оплата по счёту б/н", tx).payer = "ИП " + refs.names.person(r.chance(0.5), r)[1];
                ctx.planted().add("suspense", e.id() * 100L + m);
                if (r.chance(0.5)) {
                    LocalDate c = d.plusMonths(2 + r.nextInt(5));
                    long tc = Journal.at(c, 15, 0);
                    if (tc < NOW && Journal.month(c) < Journal.MONTHS) {
                        Doc y = j.doc(e.id(), "manual", c, tc).user(chief(e.id(), c).id).cp(refs.unidentifiedCp).amount(amount)
                                .comment("Разнесено невыясненное поступление от " + d);
                        y.dr("76.09", amount).cp(refs.unidentifiedCp);
                        y.cr("62.01", amount).cp(refs.retailCp);
                        j.post(y);
                    }
                }
            }
            // заложенное: ночные и выходные ручные проводки круглыми суммами одним человеком, без согласования
            if (jet.unit(e.id() * 100L + m) < 0.06) {
                Staff.Emp who = jetter(e.id());
                LocalDate d = ym.atDay(1 + r.nextInt(ym.lengthOfMonth()));
                while (ctx.calendar().isWorking(d)) d = d.plusDays(1);
                if (d.isAfter(ym.atEndOfMonth())) d = ym.atEndOfMonth();
                long amount = (2 + r.nextInt(18)) * 250_000_00L;
                long t = Journal.at(d, 1 + r.nextInt(4), r.nextInt(60));
                if (t >= NOW) continue;
                int cp = refs.invented("audit").get(r.nextInt(refs.invented("audit").size()));
                Doc x = j.doc(e.id(), "manual", d, t).user(who.id).posted(t + 120).created(t).cp(cp).amount(amount).comment("Корректировка расчётов");
                x.dr("91.02", amount).item(Items.id("E30"));
                x.cr("60.01", amount).cp(cp);
                j.post(x);
                ctx.planted().add("manual_jet", e.id() * 100L + m);
            }
        }
    }

    /** Ручные операции с согласованием (для журнала согласований): временный id, юрлицо, автор, момент, сумма. */
    public final List<long[]> manualTemps = new ArrayList<>();

    private Staff.Emp jetter(int entity) {
        List<Staff.Emp> acc = staff.role(Group.FENSALIR, "accountant");
        return acc.isEmpty() ? chief(entity, LocalDate.of(2026, 1, 1)) : acc.get(acc.size() / 2);
    }

    // ---------------------------------------------------------------- зеркало счетов юрлиц в банке

    /** Обороты по счетам юрлиц группы в «Драупнире» за сутки — как их видит банк (47.03 по юрлицу; m = 0 — остаток дней). */
    private void mirror(int m) throws IOException {
        YearMonth ym = m == 0 ? null : Journal.ym(m);
        for (int di = 0; di < Journal.DAYS; di++) {
            LocalDate d = Journal.DAY0.plusDays(di);
            if (ym != null && !YearMonth.from(d).isBefore(ym.plusMonths(1))) break;
            if (mirrored[di] || (ym != null && YearMonth.from(d).isAfter(ym))) continue;
            if (Journal.at(d, 23, 0) >= NOW) continue;
            mirrored[di] = true;
            Doc doc = j.doc(Group.DRAUPNIR, "bank_mirror", d, Journal.at(d, 23, 55)).routine()
                    .posted(Math.min(Journal.at(d.plusDays(1), 4, 30), NOW - 60))
                    .comment("Обороты по счетам юрлиц группы за сутки");
            long total = 0;
            for (Group.Entity e : Group.ENTITIES) {
                if (e.id() == Group.DRAUPNIR) continue;
                long in = j.mirrorIn(e.id(), di), out = j.mirrorOut(e.id(), di), rv = j.mirrorReval(e.id(), di);
                int cp = refs.groupCp[e.id()];
                if (in != 0) {
                    doc.dr("55.31", in).item(c01);
                    doc.cr("47.03", in).cp(cp).ic(e.id());
                    doc.next();
                }
                if (out != 0) {
                    doc.dr("47.03", out).cp(cp).ic(e.id());
                    doc.cr("55.31", out).item(c01);
                    doc.next();
                }
                if (rv > 0) {
                    doc.dr("91.02", rv).item(e29);
                    doc.cr("47.03", rv).cp(cp).ic(e.id());
                    doc.next();
                } else if (rv < 0) {
                    doc.dr("47.03", -rv).cp(cp).ic(e.id());
                    doc.cr("91.01", -rv).item(i17);
                    doc.next();
                }
                total += in + out;
            }
            doc.amount(total);
            if (!doc.lines().isEmpty()) j.post(doc);
        }
    }

    private final boolean[] mirrored = new boolean[Journal.DAYS];

    // ---------------------------------------------------------------- закрытие месяца и года

    private void closeMonth(int m) throws IOException {
        YearMonth ym = Journal.ym(m);
        LocalDate end = ym.atEndOfMonth();
        for (Group.Entity e : Group.ENTITIES) {
            Doc d = routine(e.id(), "month_close", end, "Закрытие месяца: затраты, финансовый результат", m, 5);
            String[][] costs = {{"20.01", "90.02.2"}, {"26", "90.08"}, {"44.01", "90.07"}, {"44.31", "90.07"}};
            for (String[] c : costs) {
                long b = j.turnover(e.id(), c[0], m);
                long carried = j.balance(e.id(), c[0], m - 1);
                long amt = b + carried;
                if (amt == 0) continue;
                d.dr(c[1], amt).item(Items.id("E30"));
                d.cr(c[0], amt).item(Items.id("E30"));
                d.next();
            }
            j.post(d);
            Doc f = routine(e.id(), "month_close", end, "Финансовый результат месяца: 90.09, 91.09 → 99.01", m, 5);
            long r90 = 0, r91 = 0;
            for (Chart.Account a : Chart.all()) {
                if (!a.postable()) continue;
                if (a.code().startsWith("90.") && !a.code().equals("90.09")) r90 += j.debit(e.id(), a.code(), m) - j.credit(e.id(), a.code(), m);
                if (a.code().equals("91.01") || a.code().equals("91.02")) r91 += j.debit(e.id(), a.code(), m) - j.credit(e.id(), a.code(), m);
            }
            // r > 0 — убыток (дебет больше кредита): Дт 99 Кт 90.09; прибыль — наоборот
            int e30 = Items.id("E30");
            if (r90 > 0) f.pair("99.01", "90.09", r90, e30);
            else if (r90 < 0) f.pair("90.09", "99.01", -r90, e30);
            if (r91 > 0) f.pair("99.01", "91.09", r91, e30);
            else if (r91 < 0) f.pair("91.09", "99.01", -r91, e30);
            monthPL[e.id()][m] = -(r90 + r91);
            if (!f.lines().isEmpty()) j.post(f);
            int y = ym.getYear() - 2025;
            yearProfit[e.id()][y] += -(r90 + r91) - (j.debit(e.id(), "99.02", m) - j.credit(e.id(), "99.02", m));
        }
    }

    /** Реформация баланса: субсчета 90 и 91 закрываются на 90.09 и 91.09, 99 — на 84. */
    private void reformation(int m) throws IOException {
        LocalDate end = Journal.ym(m).atEndOfMonth();
        for (Group.Entity e : Group.ENTITIES) {
            Doc d = routine(e.id(), "year_close", end, "Реформация баланса за " + end.getYear(), m, 12);
            for (Chart.Account a : Chart.all()) {
                if (!a.postable()) continue;
                String c = a.code();
                String target = c.startsWith("90.") && !c.equals("90.09") ? "90.09" : (c.equals("91.01") || c.equals("91.02")) ? "91.09" : null;
                if (target == null) continue;
                long b = j.balance(e.id(), c, m);
                if (b == 0) continue;
                d.dr(target, b).item(Items.id("E30"));
                d.cr(c, b).item(Items.id("E30"));
                d.next();
            }
            j.post(d);
            Doc r = routine(e.id(), "year_close", end, "Реформация: прибыль (убыток) года — на 84", m, 12);
            long b99 = j.balance(e.id(), "99.01", m) + j.balance(e.id(), "99.02", m);
            long b9009 = j.balance(e.id(), "90.09", m), b9109 = j.balance(e.id(), "91.09", m);
            // 90.09 и 91.09 — против 99.01 (зеркально ежемесячным закрытиям)
            if (b9009 != 0) {
                r.dr("99.01", b9009).item(Items.id("E30"));
                r.cr("90.09", b9009).item(Items.id("E30"));
                r.next();
            }
            if (b9109 != 0) {
                r.dr("99.01", b9109).item(Items.id("E30"));
                r.cr("91.09", b9109).item(Items.id("E30"));
                r.next();
            }
            long b9902 = j.balance(e.id(), "99.02", m);
            if (b9902 > 0) r.pair("99.01", "99.02", b9902, e31);
            else if (b9902 < 0) r.pair("99.02", "99.01", -b9902, e31);
            long total99 = b99 + b9009 + b9109;
            // дебетовое сальдо 99 — убыток → 84.02, кредитовое — прибыль → 84.01
            if (total99 > 0) r.pair("84.02", "99.01", total99, Items.id("E30"));
            else if (total99 < 0) r.pair("99.01", "84.01", -total99, Items.id("E30"));
            if (!r.lines().isEmpty()) j.post(r);
        }
    }

    // ---------------------------------------------------------------- периоды и чек-лист

    private void writeTables() throws IOException {
        TableSink fa = ctx.sink("fixed_assets");
        SourceRefs sources = SourceRefs.of(ctx);
        for (Assets.Asset a : as.all) {
            Src s = a.source;
            fa.add(a.id, (short) a.entity, a.inventory, a.kind, a.name, s == null ? null : s.dataset(), s == null ? null : s.table(),
                    s == null ? null : s.key(), a.account, a.ou == 0 ? null : a.ou, a.placed, a.cost, (short) a.life, a.disposed);
            sources.add("fixed_assets", s, false);
        }
        fa.close();
        TableSink ls = ctx.sink("leases");
        TableSink sc = ctx.sink("lease_schedule");
        for (Assets.Lease l : as.leases) {
            ls.add((short) l.id, (short) l.entity, l.cp, l.contract, l.object, l.ou == 0 ? null : l.ou, l.city, l.area, l.start, l.end, l.monthly,
                    BigDecimal.valueOf(l.rate), l.liability, l.rou);
            for (Map.Entry<LocalDate, long[]> e : l.schedule.entrySet()) {
                long[] v = e.getValue();
                sc.add((short) l.id, e.getKey(), v[0], v[1], v[2], v[3], v[4], v[5]);
            }
        }
        ls.close();
        sc.close();
        // периоды: октябрь 2025 — октябрь 2027
        TableSink pt = ctx.sink("periods");
        TableSink ct = ctx.sink("close_tasks");
        String[] codes = {"bank_statements", "primary_docs", "payroll", "depreciation", "fx_revaluation", "reserves", "ic_reconciliation",
                "cost_close", "vat", "profit_tax", "close_90_91", "reformation", "reporting", "soft_close", "hard_close"};
        int[] plan = {1, 3, 3, 2, 2, 3, 4, 5, 6, 6, 5, 10, 6, 4, 7};
        int tid = 1;
        for (Group.Entity e : Group.ENTITIES) {
            for (int m = 1; m < Journal.MONTHS - 2; m++) {
                YearMonth ym = Journal.ym(m);
                int days = 0;
                for (LocalDate d = ym.atDay(1); !d.isAfter(ym.atEndOfMonth()); d = d.plusDays(1)) {
                    if (ctx.calendar().isWorking(d)) days++;
                }
                long soft = periods.soft[e.id()][m], hard = periods.hard[e.id()][m];
                String status = hard > 0 ? "closed" : soft > 0 ? "soft_closed" : "open";
                long ro = periods.reopen[e.id()][m], rc = periods.reclose[e.id()][m];
                pt.add((short) e.id(), ym.atDay(1), status, soft == 0 ? null : soft, hard == 0 ? null : hard, ro == 0 ? null : ro,
                        rc == 0 ? null : rc, (short) days, (short) (days * 8));
                if (Journal.at(ym.atEndOfMonth(), 23, 0) >= NOW) continue;
                Rng r = ctx.stream("close.tasks").at(e.id(), m);
                int prev = 0;
                for (int k = 0; k < codes.length; k++) {
                    if (codes[k].equals("reformation") && ym.getMonthValue() != 12) continue;
                    if ((codes[k].equals("vat") || codes[k].equals("profit_tax")) && ym.getMonthValue() % 3 != 0) continue;
                    if (codes[k].equals("reserves") && e.id() != Group.DRAUPNIR) continue;
                    int pw = plan[k] + (ym.getMonthValue() == 12 && plan[k] > 4 ? 3 : 0);
                    long started = workdayAt(m, Math.max(1, pw - 1), e.id()) + r.nextInt(3) * 3600;
                    long done = codes[k].equals("hard_close") ? hard : codes[k].equals("soft_close") ? soft
                            : workdayAt(m, pw + (r.chance(0.15) ? 1 + r.nextInt(2) : 0), e.id()) + r.nextInt(5) * 3600;
                    if (done >= NOW) done = 0;
                    if (started >= NOW) started = 0;
                    Staff.Emp who = chief(e.id(), ym.atEndOfMonth());
                    ct.add(tid, (short) e.id(), ym.atDay(1), codes[k], (short) (k + 1), (short) pw, started == 0 ? null : started,
                            done == 0 ? null : done, done == 0 ? null : who.id, prev == 0 ? null : prev);
                    prev = tid++;
                }
            }
            pt.add((short) e.id(), YearMonth.of(2027, 9).atDay(1), "open", null, null, null, null, (short) 22, (short) 176);
            pt.add((short) e.id(), YearMonth.of(2027, 10).atDay(1), "open", null, null, null, null, (short) 21, (short) 168);
        }
        pt.close();
        ct.close();
    }
}
