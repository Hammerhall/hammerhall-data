package io.hammerhall.data.hld.chart;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.hld.HldInputs;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Chart;
import io.hammerhall.data.hld.model.Fx;
import io.hammerhall.data.hld.model.Items;
import io.hammerhall.data.hld.model.Reports;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Учётные справочники: план счетов, строки отчётности и сопоставление, статьи, курсы, ставки. */
public final class ChartModule implements Module {
    @Override
    public String name() {
        return "chart";
    }

    @Override
    public List<String> requires() {
        return List.of("group");
    }

    @Override
    public List<String> tables() {
        return List.of("gl_accounts", "report_lines", "account_mapping", "budget_items", "fx_rates", "tax_rates");
    }

    /** Свои ряды пяти валют игры: единиц за доллар США в начале окна и годовой дрейф. */
    static final Object[][] OWN = {{"KZT", 520.0, 0.06}, {"BYN", 3.25, 0.03}, {"UZS", 12_700.0, 0.08}, {"AMD", 390.0, -0.02},
            {"SEK", 10.5, -0.03}};

    @Override
    public void generate(GenContext ctx) throws IOException {
        TableSink a = ctx.sink("gl_accounts");
        for (Chart.Account x : Chart.all()) {
            List<String> s = x.sub();
            a.add(x.code(), x.parent(), x.name(), x.nature(), x.section(), s.size() > 0 ? s.get(0) : null, s.size() > 1 ? s.get(1) : null,
                    s.size() > 2 ? s.get(2) : null, x.currency(), x.quantity(), x.bank(), x.postable());
        }
        a.close();
        TableSink rl = ctx.sink("report_lines");
        for (Reports.Line l : Reports.all()) {
            rl.add((short) l.id(), l.framework(), l.code(), l.parent() == 0 ? null : (short) l.parent(), l.name(), l.total());
        }
        rl.close();
        TableSink am = ctx.sink("account_mapping");
        short id = 1;
        for (Reports.Map1 m : Reports.mapping()) {
            am.add(id++, m.account(), m.framework(), m.balance(), (short) Reports.line(m.framework(), m.line()).id());
        }
        am.close();
        TableSink bi = ctx.sink("budget_items");
        for (Items.Item i : Items.all()) bi.add((short) i.id(), i.parent() == 0 ? null : (short) i.parent(), i.code(), i.name(), i.kind());
        bi.close();

        // курсы
        Fx fx = new Fx();
        TableSink fr = ctx.sink("fx_rates");
        Tsv.Reader r = HldInputs.open(ctx.config(), "bnk_fx_rates");
        int cd = r.col("day"), cc = r.col("currency"), cr = r.col("rub_per_unit");
        Map<LocalDate, Double> usd = new TreeMap<>();
        r.each(row -> {
            LocalDate d = row.getDate(cd);
            double v = row.getDouble(cr);
            fx.put(row.get(cc), d, v);
            if (row.get(cc).equals("USD")) usd.put(d, v);
            fr.add(d, row.get(cc), new BigDecimal(row.get(cr)), "bnk");
        });
        for (Object[] o : OWN) {
            String c = (String) o[0];
            double perUsd = (Double) o[1], drift = (Double) o[2];
            double walk = 0;
            Rng g = ctx.stream("chart.fx").at(io.hammerhall.data.core.random.RandomStreams.fnv64(c));
            for (Map.Entry<LocalDate, Double> e : usd.entrySet()) {
                walk += g.gaussian() * 0.004;
                double years = (e.getKey().toEpochDay() - LocalDate.of(2025, 10, 1).toEpochDay()) / 365.0;
                double units = perUsd * (1 + drift * years) * Math.exp(walk * 0.5);
                double rub = e.getValue() / units;
                BigDecimal v = BigDecimal.valueOf(rub).setScale(6, RoundingMode.HALF_UP);
                fx.put(c, e.getKey(), v.doubleValue());
                fr.add(e.getKey(), c, v, "own");
            }
        }
        fr.close();
        // индекс цифровых валют биржи — на конец московского дня (в таблицу курсов не идёт)
        Tsv.Reader ip = HldInputs.open(ctx.config(), "crp_index_prices");
        int ia = ip.col("at"), is = ip.col("asset"), irub = ip.col("rub");
        ip.each(row -> fx.put(row.get(is), io.hammerhall.data.hld.book.Journal.date(row.getLong(ia)), row.getDouble(irub)));
        ctx.put(Fx.KEY, fx);
        ctx.put(io.hammerhall.data.hld.close.Periods.KEY, io.hammerhall.data.hld.close.Periods.build(ctx));
        io.hammerhall.data.hld.book.Journal journal = new io.hammerhall.data.hld.book.Journal(ctx, java.nio.file.Files.createTempDirectory(
                java.nio.file.Path.of(System.getProperty("data.tmpdir", System.getProperty("java.io.tmpdir"))), "hld-book-"));
        ctx.put(io.hammerhall.data.hld.book.Journal.KEY, journal);
        ctx.put(io.hammerhall.data.hld.book.Flows.KEY, new io.hammerhall.data.hld.book.Flows(journal.dir()));

        // ставки
        TableSink tr = ctx.sink("tax_rates");
        short t = 1;
        Object[][] rows = {
                {"vat", "основная", null, "20", null, "2019-01-01", "2025-12-31", "НК РФ, ст. 164, п. 3 (303-ФЗ от 03.08.2018)"},
                {"vat", "основная", null, "22", null, "2026-01-01", null, "НК РФ, ст. 164, п. 3 (425-ФЗ от 28.11.2025)"},
                {"vat", "пониженная", null, "10", null, "2019-01-01", null, "НК РФ, ст. 164, п. 2"},
                {"vat", "экспорт и международные", null, "0", null, "2019-01-01", null, "НК РФ, ст. 164, п. 1"},
                {"vat", "УСН продавцов", null, "5", null, "2025-01-01", null, "НК РФ, ст. 164, п. 8 (176-ФЗ от 12.07.2024)"},
                {"vat", "УСН продавцов", null, "7", null, "2025-01-01", null, "НК РФ, ст. 164, п. 9 (176-ФЗ от 12.07.2024)"},
                {"profit", "общая", null, "25", null, "2025-01-01", null, "НК РФ, ст. 284, п. 1 (176-ФЗ от 12.07.2024)"},
                {"profit", "аккредитованная IT-компания", null, "5", null, "2025-01-01", "2030-12-31", "НК РФ, ст. 284, п. 1.15"},
                {"ndfl", "резидент", "0", "13", null, "2025-01-01", null, "НК РФ, ст. 224, п. 1 (176-ФЗ от 12.07.2024)"},
                {"ndfl", "резидент", "2400000", "15", null, "2025-01-01", null, "НК РФ, ст. 224, п. 1"},
                {"ndfl", "резидент", "5000000", "18", null, "2025-01-01", null, "НК РФ, ст. 224, п. 1"},
                {"ndfl", "резидент", "20000000", "20", null, "2025-01-01", null, "НК РФ, ст. 224, п. 1"},
                {"ndfl", "резидент", "50000000", "22", null, "2025-01-01", null, "НК РФ, ст. 224, п. 1"},
                {"contribution_base", "единая предельная величина", null, null, "2759000", "2025-01-01", "2025-12-31", "постановление правительства от 22.11.2024 № 1597"},
                {"contribution_base", "единая предельная величина", null, null, "2979000", "2026-01-01", "2026-12-31", "постановление правительства от 2025 г. (предельная база 2026)"},
                {"contribution_base", "единая предельная величина", null, null, "3311000", "2027-01-01", "2027-12-31", "постановление правительства от 23.11.2026 № 1558"},
                {"contributions", "общий: в пределах базы", null, "30", null, "2023-01-01", null, "НК РФ, ст. 425, п. 3"},
                {"contributions", "общий: сверх базы", null, "15.1", null, "2023-01-01", null, "НК РФ, ст. 425, п. 3"},
                {"contributions_it", "IT: в пределах базы", null, "7.6", null, "2025-01-01", "2025-12-31", "НК РФ, ст. 427, п. 2.4"},
                {"contributions_it", "IT: сверх базы", null, "7.6", null, "2025-01-01", "2025-12-31", "НК РФ, ст. 427, п. 2.4"},
                {"contributions_it", "IT: в пределах базы", null, "15", null, "2026-01-01", null, "НК РФ, ст. 427 (425-ФЗ от 28.11.2025)"},
                {"contributions_it", "IT: сверх базы", null, "7.6", null, "2026-01-01", null, "НК РФ, ст. 427 (425-ФЗ от 28.11.2025)"},
                {"injury", "класс профессионального риска 1", null, "0.2", null, "2006-01-01", null, "125-ФЗ, тарифы НС и ПЗ"},
                {"injury", "склады и доставка (класс 3)", null, "0.4", null, "2006-01-01", null, "125-ФЗ, тарифы НС и ПЗ"},
                {"mrot", "федеральный", null, null, "22440", "2025-01-01", "2025-12-31", "ФЗ о МРОТ (2025)"},
                {"mrot", "федеральный", null, null, "27093", "2026-01-01", "2026-12-31", "ФЗ о МРОТ (2026)"},
                {"mrot", "федеральный", null, null, "28935", "2027-01-01", "2027-12-31", "357-ФЗ от 30.11.2026"},
                {"acquiring", "карта (тариф группы)", null, "1.6", null, "2024-01-01", null, "договоры эквайринга «Драупнира» с юрлицами группы"},
                {"acquiring", "СБП (тариф группы)", null, "0.4", null, "2024-01-01", null, "договоры эквайринга «Драупнира» с юрлицами группы"},
                {"acquiring", "рассрочка (тариф группы)", null, "4", null, "2024-01-01", null, "договоры эквайринга «Драупнира» с юрлицами группы"},
                {"vat", "комиссия за эквайринг", null, "22", null, "2026-01-01", null, "НК РФ, ст. 149, п. 3, пп. 3 — с 2026 облагается (425-ФЗ)"},
                {"vat", "переводы и СБП", null, "0", null, "2026-01-01", null, "НК РФ, ст. 149, п. 3, пп. 3 — не облагаются"}};
        for (Object[] x : rows) {
            tr.add(t++, x[0], x[1], x[2] == null ? null : Long.parseLong((String) x[2]) * 100, x[3] == null ? null : new BigDecimal((String) x[3]),
                    x[4] == null ? null : Long.parseLong((String) x[4]) * 100, LocalDate.parse((String) x[5]),
                    x[6] == null ? null : LocalDate.parse((String) x[6]), x[7]);
        }
        tr.close();
    }
}
