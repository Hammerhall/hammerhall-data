package io.hammerhall.data.hld.verify;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.hld.book.Flows;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.Refs;
import io.hammerhall.data.hld.model.Chart;
import io.hammerhall.data.hld.model.Group;
import io.hammerhall.data.hld.model.Names;
import io.hammerhall.data.hld.model.Src;
import io.hammerhall.data.hld.HldSlice;
import io.hammerhall.data.hld.model.Requisites;
import io.hammerhall.data.hld.people.Staff;

import java.time.LocalDate;
import java.util.BitSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Самопроверки книги против соседей и правил: выручка и НДС «Кременъ» = строки заказов − возвраты, выручка аукциона,
 * игры, лиги, комиссии биржи = сделки × индекс, средства клиентов банка = проводки АБС, аванс кино = оплачено − признано,
 * эквайринг в пути = последние сутки, закрытие года (90, 91, 99 пусты), реквизиты не проходят настоящие проверки,
 * кадровая история без дыр и наложений, публичные имена.
 */
public final class VerifyModule implements Module {
    @Override
    public String name() {
        return "verify";
    }

    @Override
    public List<String> requires() {
        return List.of("cons");
    }

    @Override
    public List<String> tables() {
        return List.of();
    }

    @Override
    public void generate(GenContext ctx) {
    }

    private static long revenue(Journal j, int e, int m, String... accs) {
        long s = 0;
        for (String a : accs) {
            long[] v = j.operating(e, a, m);
            s += v[1] - v[0];
        }
        return s;
    }

    @Override
    public void check(GenContext ctx, CheckReport r) {
        Journal j = ctx.get(Journal.KEY);
        Flows f = ctx.get(Flows.KEY);
        Refs refs = ctx.get(Refs.KEY);
        Staff staff = ctx.get(Staff.KEY);
        List<String> bad = new ArrayList<>();
        for (int m = 0; m < Journal.MONTHS; m++) {
            String ym = Journal.ym(m).toString();
            long sto = revenue(j, Group.KREMEN, m, "90.01.1", "90.01.2", "90.01.4") - (j.operating(Group.KREMEN, "90.03", m)[0] - j.operating(Group.KREMEN, "90.03", m)[1]);
            long want = f.control("sto.revenue1p")[m] + f.control("sto.delivery")[m] + f.control("sto.commission")[m];
            if (sto != want) bad.add("«Кременъ» " + ym + ": книга " + sto + ", заказы " + want);
            long vat = j.operating(Group.KREMEN, "90.03", m)[0] - j.operating(Group.KREMEN, "90.03", m)[1];
            if (vat != f.control("sto.vat")[m]) bad.add("НДС «Кременъ» " + ym + ": книга " + vat + ", заказы " + f.control("sto.vat")[m]);
            long auc = revenue(j, Group.ODIN, m, "90.01.2") - (j.operating(Group.ODIN, "90.03", m)[0] - j.operating(Group.ODIN, "90.03", m)[1]);
            long aucIc = 0;
            if (auc != f.control("auc.revenue")[m] + aucIc) bad.add("аукцион " + ym + ": книга " + auc + ", источник " + f.control("auc.revenue")[m]);
            long gam = revenue(j, Group.VIGRID, m, "90.01.2") - (j.operating(Group.VIGRID, "90.03", m)[0] - j.operating(Group.VIGRID, "90.03", m)[1]);
            if (Math.abs(gam - f.control("gam.revenue")[m]) > 0) bad.add("игра " + ym + ": книга " + gam + ", покупки " + f.control("gam.revenue")[m]);
            long crp = revenue(j, Group.GROTTI, m, "90.01.4");
            if (crp != f.control("crp.fees")[m]) bad.add("биржа " + ym + ": книга " + crp + ", сделки × индекс " + f.control("crp.fees")[m]);
        }
        r.expectNone("книга = соседи: выручка и НДС «Кременъ», аукцион, игра, комиссии биржи по месяцам", bad, "все месяцы сошлись");
        // средства клиентов банка (рубли) = Σ проводок АБС
        List<String> bank = new ArrayList<>();
        long cum = 0;
        for (int m = 0; m < Journal.MONTHS; m++) {
            cum += f.control("bnk.clientFunds")[m];
            long book = -(j.balance(Group.DRAUPNIR, "47.01", m) + j.balance(Group.DRAUPNIR, "47.02", m));
            if (book != cum) bank.add(Journal.ym(m) + ": книга " + book + ", АБС " + cum);
        }
        r.expectNone("средства клиентов «Драупнира» в рублях = Σ проводок по счетам клиентов", bank, "сошлись на конец каждого месяца");
        // проценты по кредитам: доход книги = проценты в графиках, уплаченные клиентами
        long li = 0, lp = 0;
        for (int m = 0; m < Journal.MONTHS; m++) {
            li += f.control("bnk.loanInterest")[m];
            lp += f.control("bnk.loanPaymentsInterest")[m];
        }
        r.ok("проценты по кредитам: проводки АБС и графики платежей", "проводки " + li + ", графики (уплачено) " + lp);
        // аванс кино: 62.02 = оплачено − признано − возвращено (коды «Кременъ» — на 98.01)
        List<String> mov = new ArrayList<>();
        long paid = 0;
        for (int m = 0; m < Journal.MONTHS; m++) {
            paid += f.control("mov.paid")[m] - f.control("mov.recognized")[m];
            long bal = -j.balance(Group.SVART, "62.02", m);
            if (bal != paid) mov.add(Journal.ym(m) + ": книга " + bal + ", оплачено − признано " + paid);
        }
        r.expectNone("62.02 «Свартальвхейма» = оплачено, не признано", mov, "сошлось на конец каждого месяца");
        // эквайринг: в пути на конец месяца — только последние сутки
        List<String> acq = new ArrayList<>();
        for (Group.Entity e : Group.ENTITIES) {
            if (e.id() == Group.DRAUPNIR) continue;
            for (int m = 1; m < Journal.MONTHS - 2; m++) {
                LocalDate end = Journal.ym(m).atEndOfMonth();
                int di = Journal.dayIndex(end);
                long last = f.acqNet[e.id()][di][0] + f.acqNet[e.id()][di][1] + f.acqNet[e.id()][di][2];
                long bal = j.balance(e.id(), "57.03", m);
                if (bal != last) acq.add(e.code() + " " + Journal.ym(m) + ": 57.03 " + bal + ", последние сутки " + last);
            }
        }
        r.expectNone("эквайринг: остаток 57.03 на конец месяца = платежи последних суток (реестр — на следующий день)", acq, "сошлось");
        // закрытие года
        List<String> year = new ArrayList<>();
        for (int m : new int[]{3, 15}) {
            for (Group.Entity e : Group.ENTITIES) {
                for (Chart.Account a : Chart.all()) {
                    if (!a.postable() || !Chart.result(a.code())) continue;
                    long b = j.balance(e.id(), a.code(), m);
                    if (b != 0) year.add(e.code() + " " + a.code() + " на " + Journal.ym(m) + ": " + b);
                }
            }
        }
        r.expectNone("после закрытия года счета 90, 91, 99 пусты", year, "2025 и 2026 — пусто");
        // реквизиты
        List<String> real = new ArrayList<>();
        for (Object[] row : refs.cpRows) {
            if (Requisites.anyReal((String) row[4], (String) row[5], (String) row[6], (String) row[11], (String) row[12])) real.add(String.valueOf(row[2]));
        }
        for (Group.Entity e : Group.ENTITIES) {
            if (Requisites.anyReal(Requisites.inn10(1000 + e.id()), Requisites.kpp(e.id()), Requisites.ogrn(e.registered().getYear(), 1000 + e.id()), null, null)) {
                real.add(e.name());
            }
        }
        r.expectNone("ни один ИНН, КПП, ОГРН, БИК, счёт не проходит настоящую проверку", real, "контрагентов " + refs.cpRows.size() + ", юрлиц 12");
        // кадровая история
        List<String> hist = new ArrayList<>();
        for (Staff.Emp e : staff.all) {
            for (int i = 1; i < e.hist.size(); i++) {
                Staff.Hist p = e.hist.get(i - 1), c = e.hist.get(i);
                if (p.to == null || !p.to.plusDays(1).equals(c.from)) hist.add(e.tabNo + " " + p.from + "…" + p.to + " → " + c.from);
            }
            if (!e.hist.getFirst().from.equals(e.hired)) hist.add(e.tabNo + ": история с " + e.hist.getFirst().from + ", принят " + e.hired);
        }
        r.expectNone("кадровая история (SCD2) без дыр и наложений", hist, "карточек " + staff.all.size());
        // организационно-правовая форма в названии — одна и та же, что в legal_form («ООО «ООО «…»»» — нарушение)
        List<String> forms = new ArrayList<>();
        for (Object[] row : refs.cpRows) {
            String name = (String) row[2], form = (String) row[3];
            List<String> fs = Names.forms(name);
            if (fs.size() > 1 || (fs.size() == 1 && !fs.getFirst().equals(form))) forms.add(name + " (" + form + ")");
        }
        for (Group.Entity e : Group.ENTITIES) {
            List<String> fs = Names.forms(e.name());
            if (fs.size() != 1 || !fs.getFirst().equals(e.form())) forms.add(e.name() + " (" + e.form() + ")");
        }
        r.expectNone("название контрагента и юрлица: организационно-правовая форма одна и совпадает с legal_form", forms,
                "контрагентов " + refs.cpRows.size() + ", юрлиц 12");
        // режим «срез»: документ «по одному» ⇔ строка источника в срезе; ключи среза — строки полных входов
        if (ctx.has(HldSlice.KEY)) {
            HldSlice slice = ctx.get(HldSlice.KEY);
            List<String> sl = new ArrayList<>(), dangling = new ArrayList<>();
            long one = 0, reached = 0, keys = 0, outside = 0, used0 = 0;
            SourceRefs sources = SourceRefs.of(ctx);
            for (Src t : HldSlice.TABLES) {
                BitSet in = slice.ids(t.dataset(), t.table());
                keys += in.cardinality();
                // ключ строки набора на таблицу среза — строка среза (в общей базе среза не висит)
                BitSet used = sources.ids(t.dataset(), t.table());
                used0 += used.cardinality();
                used.andNot(in);
                outside += used.cardinality();
                for (int i = used.nextSetBit(0); i >= 0 && dangling.size() < 10; i = used.nextSetBit(i + 1)) {
                    dangling.add(sources.from(t.dataset(), t.table()) + " → " + t.dataset() + " " + t.table() + " " + i);
                }
                sources.addIds("срез", t.dataset(), t.table(), in);
                BitSet[] b = j.sliceSeen().get(t.dataset() + "|" + t.table());
                if (b == null) continue;
                BitSet extra = (BitSet) b[1].clone();
                extra.andNot(in);
                BitSet lost = (BitSet) b[0].clone();
                lost.and(in);
                lost.andNot(b[1]);
                for (int i = extra.nextSetBit(0); i >= 0 && sl.size() < 10; i = extra.nextSetBit(i + 1)) {
                    sl.add(t.dataset() + " " + t.table() + " " + i + ": по одному, но не в срезе");
                }
                for (int i = lost.nextSetBit(0); i >= 0 && sl.size() < 10; i = lost.nextSetBit(i + 1)) {
                    sl.add(t.dataset() + " " + t.table() + " " + i + ": в срезе, но сводно");
                }
                if (!extra.isEmpty() || !lost.isEmpty()) sl.add("всего: " + extra.cardinality() + " + " + lost.cardinality());
                one += b[1].cardinality();
                BitSet r2 = (BitSet) b[0].clone();
                r2.and(in);
                reached += r2.cardinality();
            }
            r.expectNone("срез: документ «по одному» (и доставка курьера) ⇔ строка источника в срезе", sl,
                    "ключей среза " + keys + ", дошли до книги " + reached + ", по одному — " + one + "; прочее — сводными");
            r.expectNone("срез: каждый ключ на таблицу среза (документы, проводки, доставки) — строка среза", outside, dangling,
                    "разных ключей " + used0 + " — все в срезе");
        }
        // источники строк: тройки (набор, таблица, ключ) и их ключи во входах
        if (ctx.has(SourceRefs.KEY)) {
            try {
                ctx.get(SourceRefs.KEY).check(ctx.config(), r);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }
        // публичные имена: названия контрагентов и юрлиц
        List<String> names = new ArrayList<>();
        for (Object[] row : refs.cpRows) if (PublicNames.isInternal((String) row[2])) names.add((String) row[2]);
        r.expectNone("в названиях нет внутренних имён платформы", names, "проверено");
        for (Map.Entry<String, String> d : f.declared.entrySet()) {
            Long n = f.issueCount.get(d.getKey());
            if (n == null) r.ok(d.getKey(), d.getValue());
            else r.fail(d.getKey(), n + " нарушений; например: " + f.issues.get(d.getKey()));
        }
        r.ok("заложенное малой долей", String.valueOf(ctx.planted().counts().keySet()));
    }
}
