package io.hammerhall.data.hld.cons;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.hld.assets.Assets;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.model.Chart;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Reports;
import io.hammerhall.data.hld.payroll.Taxes;
import io.hammerhall.data.hld.people.Staff;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Консолидация и «официальные цифры»: журнал корректировок группы по кварталам (как сделала команда — исключения ВГО,
 * вложения против капитала, неконтролирующие доли, нереализованная прибыль в НМА, МСФО 15, МСФО 16, дивиденды; в одном
 * квартале — без исключения трансляций лиги), отчётность РСБУ юрлиц за год, МСФО группы за квартал и год, налоговые
 * декларации — как поданы на дату подачи (поздние проводки — не в них), уточнённые; акты сверки ВГО по месяцам.
 */
public final class ConsModule implements Module {
    static final long NOW = 1_819_756_800L;
    /** Расчётные счета ВГО для сверки и исключения (эквайринг в пути, 57.03, — деньги покупателей, не расчёты с банком). */
    static final String[] SETTLE = {"62.01", "62.02", "60.01", "60.02", "76.09", "58.03", "67.03", "67.04", "75.02"};

    @Override
    public String name() {
        return "cons";
    }

    @Override
    public List<String> requires() {
        return List.of("settle");
    }

    @Override
    public List<String> tables() {
        return List.of("consolidation_entries", "reported_figures", "reconciliation_acts");
    }

    private Journal j;
    private GenContext ctx;
    private Staff staff;
    private TableSink ce, rf;
    private int ceId = 1, entry = 1, rfId = 1;
    private long missed;
    private final List<String> unbalanced = new ArrayList<>();
    private long disputed, agreed;

    @Override
    public void generate(GenContext ctx) throws IOException {
        this.ctx = ctx;
        j = ctx.get(Journal.KEY);
        staff = ctx.get(Staff.KEY);
        ce = ctx.sink("consolidation_entries");
        rf = ctx.sink("reported_figures");
        int[] quarters = {3, 6, 9, 12, 15, 18, 21}; // декабрь 2025 … июнь 2027 (номер месяца книги)
        RandomStreams.Stream miss = ctx.stream("planted.missed_elimination");
        int skip = quarters[1 + (int) (miss.unit(1) * 5)];
        for (int m : quarters) {
            Map<String, Long> adj = consolidate(m, m == skip);
            if (m == skip) {
                missed++;
                ctx.planted().add("missed_elimination", m);
            }
            ifrsFigures(m, adj);
        }
        rasFigures();
        taxFigures();
        ce.close();
        rf.close();
        acts();
    }

    private static LocalDate end(int m) {
        return Journal.ym(m).atEndOfMonth();
    }

    private int author(LocalDate d) {
        return staff.who(Group.BILSKIRNIR, "consolidation", d, d.getMonthValue()).id;
    }

    private void line(int m, String kind, Integer e, Integer p, String ifrs, boolean debit, long amount, long at, String comment) throws IOException {
        if (amount == 0) return;
        if (amount < 0) {
            debit = !debit;
            amount = -amount;
        }
        LocalDate d = end(m);
        ce.add(ceId++, entry, d, kind, e == null ? null : e.shortValue(), p == null ? null : p.shortValue(),
                (short) Reports.line(ifrs.startsWith("P") ? "ifrs_pl" : "ifrs_bs", ifrs).id(), debit ? "D" : "C", amount, author(d), at, comment);
        adj.merge(ifrs, debit ? amount : -amount, Long::sum);
    }

    private Map<String, Long> adj;

    /** Обороты года по счёту до месяца m включительно (без закрытия): Дт − Кт. */
    private long ytd(int e, String acc, int m) {
        long s = 0;
        int y = Journal.ym(m).getYear();
        for (int k = 0; k <= m; k++) {
            if (Journal.ym(k).getYear() != y) continue;
            long[] v = j.operating(e, acc, k);
            s += v[0] - v[1];
        }
        return s;
    }

    private long icYtd(int e, int p, String acc, int m) {
        long s = 0;
        int y = Journal.ym(m).getYear();
        for (int k = 0; k <= m; k++) if (Journal.ym(k).getYear() == y) s += j.icTurnover(e, p, Chart.index(acc), k);
        return s;
    }

    private Map<String, Long> consolidate(int m, boolean skipBroadcast) throws IOException {
        adj = new TreeMap<>();
        LocalDate d = end(m);
        long at = Journal.at(d.plusDays(40), 15, 0);
        // 1. взаимные остатки: дебиторская против кредиторской, разница — в прочие расходы
        for (int a = 1; a <= 12; a++) {
            for (int b = a + 1; b <= 12; b++) {
                long ab = 0, ba = 0;
                for (String acc : SETTLE) {
                    ab += j.icBalance(a, b, Chart.index(acc), m);
                    ba += j.icBalance(b, a, Chart.index(acc), m);
                }
                if (ab == 0 && ba == 0) continue;
                String c = "Взаимные расчёты: " + Group.get(a).code() + " — " + Group.get(b).code();
                // у одной стороны — дебиторская (плюс), у другой — кредиторская (минус)
                line(m, "ic_balance", a, b, ab >= 0 ? "A31" : "L30", ab < 0, Math.abs(ab), at, c);
                line(m, "ic_balance", b, a, ba >= 0 ? "A31" : "L30", ba < 0, Math.abs(ba), at, c);
                long diff = ab + ba;
                line(m, "ic_balance", a, b, "P41", true, diff, at, diff == 0 ? c : c + ": расхождение");
                entry++;
            }
        }
        // 2. взаимные обороты года: выручка против затрат
        for (int a = 1; a <= 12; a++) {
            for (int b = 1; b <= 12; b++) {
                if (a == b) continue;
                long rev = 0;
                for (String acc : new String[]{"90.01.1", "90.01.2", "90.01.3", "90.01.4", "90.03", "91.01"}) rev += icYtd(a, b, acc, m);
                if (rev == 0) continue;
                if (skipBroadcast && a == Group.NINE && b == Group.SVART) continue;
                long cost = 0;
                for (String acc : new String[]{"20.01", "26", "44.01", "90.02.1", "90.02.3", "91.02"}) cost += icYtd(b, a, acc, m);
                String c = "Взаимные обороты года: " + Group.get(a).code() + " → " + Group.get(b).code();
                line(m, "ic_turnover", a, b, "P10", true, -rev, at, c);
                line(m, "ic_turnover", b, a, "P31", false, cost, at, c);
                line(m, "ic_turnover", a, b, "P41", false, -rev - cost, at, c);
                entry++;
            }
        }
        // 3. вложения против капитала; неконтролирующие доли «Игр»
        for (Group.Entity e : Group.ENTITIES) {
            if (e.parent() == 0) continue;
            long inv = e.capital() / 100 * e.share();
            line(m, "investment", e.parent(), e.id(), "E10", true, inv, at, "Вложение в " + e.name() + " против уставного капитала");
            line(m, "investment", e.parent(), e.id(), "A13", false, inv, at, null);
            entry++;
        }
        Group.Entity v = Group.get(Group.VIGRID);
        long vEquity = -(j.balance(v.id(), "80", m) + j.balance(v.id(), "84.01", m) + j.balance(v.id(), "84.02", m));
        long vProfit = 0;
        for (String acc : new String[]{"90.01.2", "90.03", "90.02.2", "90.07", "90.08", "91.01", "91.02", "99.02", "20.01", "26", "44.01"}) vProfit -= ytd(v.id(), acc, m);
        long nci = (vEquity + vProfit) * Group.VIGRID_NCI / 100 - v.capital() / 100 * Group.VIGRID_NCI;
        line(m, "nci", v.id(), null, "E20", true, nci, at, "Доля неконтролирующих участников «Игр» (25 %) в нераспределённой прибыли");
        line(m, "nci", v.id(), null, "E30", false, nci + v.capital() / 100 * Group.VIGRID_NCI, at, null);
        line(m, "nci", v.id(), null, "E10", true, v.capital() / 100 * Group.VIGRID_NCI, at, null);
        entry++;
        // 4. нереализованная прибыль «Кременъ» в НМА «Продакшн»
        long margin = 0;
        for (int k = 0; k <= m; k++) {
            margin -= j.icTurnover(Group.KREMEN, Group.PROD, Chart.index("90.01.1"), k) + j.icTurnover(Group.KREMEN, Group.PROD, Chart.index("90.03"), k)
                    + j.icTurnover(Group.KREMEN, Group.PROD, Chart.index("90.02.1"), k);
        }
        long nma = j.balance(Group.PROD, "04.01", m) + j.balance(Group.PROD, "08.05", m);
        long amort = -j.balance(Group.PROD, "05", m);
        double unamortized = nma <= 0 ? 0 : (double) (nma - amort) / nma;
        long unreal = Math.round(margin * unamortized);
        line(m, "unrealized_profit", Group.KREMEN, Group.PROD, "E20", true, unreal, at, "Нереализованная прибыль «Кременъ» в собственном кино");
        line(m, "unrealized_profit", Group.PROD, Group.KREMEN, "A12", false, unreal, at, null);
        entry++;
        // 5. МСФО 15: ожидаемые невостребованные коды — признаются по мере погашения
        long codes = -j.icBalance(Group.SVART, Group.KREMEN, Chart.index("98.01"), m);
        long breakage = codes / 10;
        line(m, "ifrs15", Group.SVART, null, "L31", true, breakage, at, "МСФО 15: ожидаемая доля непогашенных кодов");
        line(m, "ifrs15", Group.SVART, null, "P10", false, breakage, at, null);
        entry++;
        // 6. МСФО 16: право пользования, обязательство, амортизация и проценты вместо аренды
        Assets as = ctx.get(Assets.KEY);
        long rou = 0, liab = 0, dep = 0, interest = 0, rent = 0, prior = 0;
        int y = Journal.ym(m).getYear();
        for (Assets.Lease l : as.leases) {
            for (Map.Entry<LocalDate, long[]> s : l.schedule.entrySet()) {
                YearMonth ym = YearMonth.from(s.getKey());
                if (ym.isAfter(Journal.ym(m))) continue;
                long[] x = s.getValue();
                if (ym.getYear() == y) {
                    dep += x[4];
                    interest += x[1];
                    rent += x[0];
                } else {
                    prior += x[4] + x[1] - x[0];
                }
            }
            long[] last = null;
            for (Map.Entry<LocalDate, long[]> s : l.schedule.entrySet()) if (!YearMonth.from(s.getKey()).isAfter(Journal.ym(m))) last = s.getValue();
            if (last != null) {
                rou += last[5];
                liab += last[3];
            }
        }
        line(m, "ifrs16", null, null, "A11", true, rou, at, "МСФО 16: право пользования и обязательство по аренде");
        line(m, "ifrs16", null, null, "L21", false, liab, at, null);
        line(m, "ifrs16", null, null, "P32", true, dep, at, "Амортизация права пользования");
        line(m, "ifrs16", null, null, "P42", true, interest, at, "Проценты по обязательству аренды");
        line(m, "ifrs16", null, null, "P31", false, rent, at, "Арендные платежи по РСБУ — сторно расхода");
        line(m, "ifrs16", null, null, "E20", true, prior, at, "Накопленный эффект прошлых лет");
        long check = 0;
        for (long x : adj.values()) check += x;
        line(m, "ifrs16", null, null, "L30", false, check, at, check == 0 ? null : "Балансирующая разница МСФО 16 (платежи — в кредиторской)");
        entry++;
        // 7. дивиденды внутри группы: доход владельца против нераспределённой прибыли
        for (Group.Entity e : Group.ENTITIES) {
            if (e.parent() == 0) continue;
            long div = 0;
            for (long[] x : ctx.get(io.hammerhall.data.hld.close.CloseModule.DIVIDENDS)) {
                if (x[0] == e.parent() && x[1] == e.id() && x[2] <= m && Journal.ym((int) x[2]).getYear() == Journal.ym(m).getYear()) div += x[3];
            }
            if (div == 0) continue;
            line(m, "dividend", e.parent(), e.id(), "P40", true, div, at, "Дивиденды от " + e.name() + " — внутри группы");
            line(m, "dividend", e.parent(), e.id(), "E20", false, div, at, null);
            entry++;
        }
        return adj;
    }

    // ---------------------------------------------------------------- поданные цифры

    private void figure(String fw, String form, Integer e, int m, String kind, String fwLine, String code, long amount, long filed, int version) throws IOException {
        if (amount == 0) return;
        rf.add(rfId++, fw, form, e == null ? null : e.shortValue(), end(m), kind, (short) Reports.line(fwLine, code).id(), amount, filed, (short) version);
    }

    /** РСБУ юрлиц за год: баланс на 31.12 и ОФР за год — на дату подачи (31 марта); уточнённая — если позже были проводки. */
    private void rasFigures() throws IOException {
        int[] years = {3, 15};
        for (int m : years) {
            LocalDate filedOn = LocalDate.of(Journal.ym(m).getYear() + 1, 3, 27);
            long filed = Journal.at(filedOn, 16, 0);
            if (filed >= NOW) continue;
            long[][] late = j.postedAfter(m, filed);
            for (Group.Entity e : Group.ENTITIES) {
                for (int version = 0; version <= 1; version++) {
                    Map<String, Long> bs = new TreeMap<>(), pl = new TreeMap<>();
                    boolean changed = false;
                    // поздние строки счетов результата — после реформации они в 84: в поданной версии их там нет
                    long lateResult = 0;
                    if (version == 0) for (Chart.Account a : Chart.all()) if (a.postable() && Chart.result(a.code())) lateResult += late[e.id()][Chart.index(a.code())];
                    for (Chart.Account a : Chart.all()) {
                        if (!a.postable()) continue;
                        long bal = j.balance(e.id(), a.code(), m);
                        long lag = version == 0 ? late[e.id()][Chart.index(a.code())] : 0;
                        if (version == 0 && lag != 0) changed = true;
                        bal -= lag;
                        if (a.code().equals("84.01")) bal -= lateResult;
                        String line = Reports.ras(a.code(), bal >= 0);
                        if (line != null && !Chart.result(a.code())) {
                            boolean liability = line.compareTo("1300") >= 0 && line.compareTo("1600") < 0;
                            bs.merge(line, liability ? -bal : bal, Long::sum);
                        }
                        if (Chart.result(a.code()) && !a.code().equals("90.09") && !a.code().equals("91.09") && !a.code().equals("99.01")) {
                            long t = version == 0 ? -late[e.id()][Chart.index(a.code())] : 0;
                            for (int k = 0; k <= m; k++) if (Journal.ym(k).getYear() == Journal.ym(m).getYear()) {
                                long[] v = j.operating(e.id(), a.code(), k);
                                t += v[0] - v[1];
                            }
                            String pll = Reports.ras(a.code(), t >= 0);
                            if (pll != null) pl.merge(pll, pll.equals("2110") || pll.equals("2320") || pll.equals("2340") ? -t : t, Long::sum);
                        }
                    }
                    if (version == 1 && !lastChanged) continue;
                    long when = version == 0 ? filed : Journal.at(filedOn.plusDays(45), 12, 0);
                    if (when >= NOW) continue;
                    long assets = 0, passive = 0;
                    for (Map.Entry<String, Long> x : bs.entrySet()) {
                        if (x.getKey().compareTo("1300") >= 0) passive += x.getValue();
                        else assets += x.getValue();
                    }
                    if (assets != passive) unbalanced.add("РСБУ " + e.code() + " " + Journal.ym(m) + " версия " + version + ": актив " + assets + ", пассив " + passive);
                    for (Map.Entry<String, Long> x : bs.entrySet()) figure("ras", "balance", e.id(), m, "year", "ras_bs", x.getKey(), x.getValue(), when, version);
                    for (Map.Entry<String, Long> x : pl.entrySet()) figure("ras", "pl", e.id(), m, "year", "ras_pl", x.getKey(), x.getValue(), when, version);
                    lastChanged = changed;
                }
            }
        }
    }

    private boolean lastChanged;

    /** МСФО группы: сумма юрлиц по строкам МСФО и корректировки журнала. */
    private void ifrsFigures(int m, Map<String, Long> adjm) throws IOException {
        Map<String, Long> lines = new TreeMap<>();
        long result = 0;
        for (Group.Entity e : Group.ENTITIES) {
            for (Chart.Account a : Chart.all()) {
                if (!a.postable()) continue;
                if (Chart.result(a.code())) {
                    long t = ytd(e.id(), a.code(), m);
                    String l = Reports.ifrs(a.code(), t >= 0);
                    if (l != null) lines.merge(l, t, Long::sum);
                    result += j.balance(e.id(), a.code(), m); // прибыль года до реформации — в капитале баланса
                    continue;
                }
                long bal = j.balance(e.id(), a.code(), m);
                String l = Reports.ifrs(a.code(), bal >= 0);
                if (l != null) lines.merge(l, bal, Long::sum);
            }
        }
        for (Map.Entry<String, Long> x : adjm.entrySet()) {
            lines.merge(x.getKey(), x.getValue(), Long::sum);
            if (x.getKey().startsWith("P")) result += x.getValue();
        }
        lines.merge("E20", result, Long::sum);
        long bsSum = 0;
        for (Map.Entry<String, Long> x : lines.entrySet()) if (!x.getKey().startsWith("P")) bsSum += x.getValue();
        if (bsSum != 0) unbalanced.add("МСФО " + Journal.ym(m) + ": актив − (капитал + обязательства) = " + bsSum);
        YearMonth ym = Journal.ym(m);
        String kind = ym.getMonthValue() == 12 ? "year" : ym.getMonthValue() == 6 ? "half" : ym.getMonthValue() == 9 ? "nine_months" : "quarter";
        long filed = Journal.at(end(m).plusDays(ym.getMonthValue() == 12 ? 110 : 45), 17, 0);
        if (filed >= NOW) return;
        for (Map.Entry<String, Long> x : lines.entrySet()) {
            boolean pl = x.getKey().startsWith("P");
            boolean credit = x.getKey().startsWith("L") || x.getKey().startsWith("E") || x.getKey().equals("P10") || x.getKey().equals("P40");
            figure("ifrs", pl ? "pl" : "balance", null, m, kind, pl ? "ifrs_pl" : "ifrs_bs", x.getKey(), credit ? -x.getValue() : x.getValue(), filed, 0);
        }
    }

    /** Декларации за квартал: НДС, прибыль (нарастающим), 6-НДФЛ, РСВ — на дату подачи 25-го. */
    private void taxFigures() throws IOException {
        Taxes tx = ctx.get(Taxes.KEY);
        int[] quarters = {3, 6, 9, 12, 15, 18, 21};
        for (int m : quarters) {
            LocalDate fd = end(m).plusDays(25);
            long filed = Journal.at(fd, 12, 0);
            if (filed >= NOW) continue;
            String kind = Journal.ym(m).getMonthValue() == 12 ? "year" : "quarter";
            for (Group.Entity e : Group.ENTITIES) {
                long accrued = 0, deducted = 0, gross = 0, ndfl = 0, con = 0;
                for (int k = Math.max(1, m - 2); k <= m; k++) {
                    accrued += j.operating(e.id(), "68.02", k)[1];
                    for (String a : new String[]{"19.01", "19.03", "19.04"}) deducted += j.operating(e.id(), a, k)[1];
                    gross += tx.gross[e.id()][k];
                    ndfl += tx.ndfl[e.id()][k];
                    con += tx.contrib[e.id()][k];
                }
                int rate = Journal.ym(m).getYear() < 2026 ? 20 : 22;
                figure("tax", "vat", e.id(), m, "quarter", "tax_vat", "VAT.010", accrued * 100 / rate, filed, 0);
                figure("tax", "vat", e.id(), m, "quarter", "tax_vat", "VAT.020", accrued, filed, 0);
                figure("tax", "vat", e.id(), m, "quarter", "tax_vat", "VAT.030", deducted, filed, 0);
                figure("tax", "vat", e.id(), m, "quarter", "tax_vat", "VAT.040", accrued - deducted, filed, 0);
                long income = -(ytd(e.id(), "90.01.1", m) + ytd(e.id(), "90.01.2", m) + ytd(e.id(), "90.01.3", m) + ytd(e.id(), "90.01.4", m)
                        + ytd(e.id(), "90.03", m) + ytd(e.id(), "91.01", m));
                long expense = ytd(e.id(), "90.02.1", m) + ytd(e.id(), "90.02.2", m) + ytd(e.id(), "90.02.3", m) + ytd(e.id(), "91.02", m)
                        + ytd(e.id(), "20.01", m) + ytd(e.id(), "26", m) + ytd(e.id(), "44.01", m) + ytd(e.id(), "44.31", m);
                long tax = ytd(e.id(), "99.02", m);
                figure("tax", "profit", e.id(), m, kind, "tax_profit", "PRF.010", income, filed, 0);
                figure("tax", "profit", e.id(), m, kind, "tax_profit", "PRF.020", expense, filed, 0);
                figure("tax", "profit", e.id(), m, kind, "tax_profit", "PRF.060", Math.max(0, income - expense), filed, 0);
                figure("tax", "profit", e.id(), m, kind, "tax_profit", "PRF.180", tax, filed, 0);
                figure("tax", "ndfl_6", e.id(), m, "quarter", "tax_ndfl", "N6.110", gross, filed, 0);
                figure("tax", "ndfl_6", e.id(), m, "quarter", "tax_ndfl", "N6.140", ndfl, filed, 0);
                figure("tax", "ndfl_6", e.id(), m, "quarter", "tax_ndfl", "N6.160", ndfl, filed, 0);
                figure("tax", "rsv", e.id(), m, "quarter", "tax_rsv", "RSV.030", gross, filed, 0);
                figure("tax", "rsv", e.id(), m, "quarter", "tax_rsv", "RSV.050", gross, filed, 0);
                figure("tax", "rsv", e.id(), m, "quarter", "tax_rsv", "RSV.060", con, filed, 0);
            }
        }
    }

    // ---------------------------------------------------------------- акты сверки

    private void acts() throws IOException {
        TableSink t = ctx.sink("reconciliation_acts");
        int id = 1;
        for (int m = 1; m < Journal.MONTHS; m++) {
            LocalDate d = end(m);
            long sent = Journal.at(d.plusDays(12), 11, 0);
            if (sent >= NOW) continue;
            for (int a = 1; a <= 12; a++) {
                for (int b = 1; b <= 12; b++) {
                    if (a == b) continue;
                    long ours = 0, theirs = 0;
                    for (String acc : SETTLE) {
                        ours += j.icBalance(a, b, Chart.index(acc), m);
                        theirs -= j.icBalance(b, a, Chart.index(acc), m);
                    }
                    if (ours == 0 && theirs == 0) continue;
                    if (a > b && (m % 3 != 0)) continue; // ежемесячно сверяет продавец, поквартально — обе стороны
                    boolean same = Math.abs(ours - theirs) < 100;
                    long signed = Journal.at(d.plusDays(20), 15, 0);
                    String status = signed >= NOW ? "sent" : same ? "agreed" : "disputed";
                    if (same) agreed++;
                    else disputed++;
                    t.add(id++, (short) a, (short) b, d, ours, theirs, status, status.equals("sent") ? null : signed);
                }
            }
        }
        t.close();
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        report.expect("в журнале консолидации — пропущенное исключение трансляций лиги за один квартал (заложено)", missed == 1,
                "кварталов без исключения: " + missed);
        report.ok("акты сверки ВГО", "согласовано " + agreed + ", с расхождением " + disputed);
        report.expectNone("поданная отчётность: баланс сходится (РСБУ юрлиц за год, МСФО группы за квартал)", unbalanced, "актив = пассив везде");
    }
}
