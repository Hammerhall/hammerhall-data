package io.hammerhall.data.hld;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.hld.book.Journal;
import io.hammerhall.data.hld.group.GroupModule;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Набор {@code hld-data-v1}: холдинг «Бильскирнир» — учёт, кадры, бюджеты, консолидация. */
public final class HldDataset implements Dataset {
    public static final String CODE = "hld";
    public static final String GENERATOR_VERSION = "hld-gen 0.1.0";
    public static final long DEFAULT_SEED = 20261207L;
    static final Period PERIOD = Period.common(Period.MOSCOW);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Холдинг «Бильскирнир»: учёт, кадры, бюджеты, консолидация";
    }

    @Override
    public String version() {
        return HldSchema.VERSION;
    }

    @Override
    public String generatorVersion() {
        return GENERATOR_VERSION;
    }

    @Override
    public long defaultSeed() {
        return DEFAULT_SEED;
    }

    @Override
    public Period period() {
        return PERIOD;
    }

    @Override
    public Schema schema() {
        return HldSchema.build();
    }

    @Override
    public List<Module> modules() {
        List<Module> m = new ArrayList<>();
        m.add(new GroupModule());
        m.add(new io.hammerhall.data.hld.chart.ChartModule());
        m.add(new io.hammerhall.data.hld.people.PeopleModule());
        m.add(new io.hammerhall.data.hld.assets.AssetsModule());
        m.add(new io.hammerhall.data.hld.ops.OpsModule());
        m.add(new io.hammerhall.data.hld.ic.IcModule());
        m.add(new io.hammerhall.data.hld.ap.ApModule());
        m.add(new io.hammerhall.data.hld.payroll.PayrollModule());
        m.add(new io.hammerhall.data.hld.close.CloseModule());
        m.add(new io.hammerhall.data.hld.budget.BudgetModule());
        m.add(new io.hammerhall.data.hld.group.PartiesModule());
        m.add(new io.hammerhall.data.hld.ledger.LedgerModule());
        m.add(new io.hammerhall.data.hld.settle.SettleModule());
        m.add(new io.hammerhall.data.hld.cons.ConsModule());
        m.add(new io.hammerhall.data.hld.verify.VerifyModule());
        return m;
    }

    @Override
    public Release.Docs docs() {
        return new HldDocs();
    }

    @Override
    public List<Input> inputs() {
        return HldInputs.INPUTS.stream().map(HldInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return HldInputs.verify(cfg, strict);
    }

    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (ctx.has(HldSlice.KEY)) {
            m.put("selection", "срез: книга та же, что у профилей; массовые документы (заказы, платежи и возвраты «Кременъ», "
                    + "документы аукциона, оплаты кино, покупки игры, билеты) — по одному, если строка источника есть в срезе, "
                    + "иначе — в сводном документе дня с теми же счетами и суммами; доставки курьеров — у отправлений среза; "
                    + "прочее — целиком");
            m.put("slice", ctx.get(HldSlice.KEY).manifest());
        } else {
            m.put("selection", "книга одна во всех профилях: массовые документы (заказы, платежи и возвраты «Кременъ», документы "
                    + "аукциона, оплаты кино, покупки игры, билеты) — по одному, если доля ключа строки источника меньше scale, "
                    + "иначе — в сводном документе дня с теми же счетами и суммами; прочее — целиком");
        }
        if (ctx.has(Journal.KEY)) {
            Journal j = ctx.get(Journal.KEY);
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("trial_balance_rows", j.tbRows());
            b.put("trial_balance_sha256", j.tbDigest(false));
            m.put("book", b);
        }
        if (HldInputs.devWithoutSup()) m.put("development", "сборка разработки без входов sup-data-v1 — не выпуск");
        return m;
    }
}
