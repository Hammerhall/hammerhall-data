package io.hammerhall.data.crp;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.crp.people.PeopleModule;
import io.hammerhall.data.crp.sim.ExchangeModule;
import io.hammerhall.data.crp.world.WorldModule;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Набор {@code crp-data-v1}: криптобиржа «Гротти». */
public final class CrpDataset implements Dataset {
    public static final String CODE = "crp";
    public static final String GENERATOR_VERSION = "crp-gen 0.2.0";
    public static final long DEFAULT_SEED = 20261206L;
    static final Period PERIOD = Period.common(Period.MOSCOW);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Криптобиржа «Гротти»";
    }

    @Override
    public String version() {
        return CrpSchema.VERSION;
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
        return CrpSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new WorldModule(), new PeopleModule(), new ExchangeModule(),
                new io.hammerhall.data.crp.changes.RawModule());
    }

    @Override
    public Release.Docs docs() {
        return new CrpDocs();
    }

    @Override
    public List<Input> inputs() {
        return CrpInputs.INPUTS.stream().map(CrpInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return CrpInputs.verify(cfg, strict);
    }

    @Override
    public Map<String, Object> format() {
        Map<String, Object> f = new LinkedHashMap<>(Dataset.super.format());
        f.put("decimal", "plain, no trailing zeros; amounts of coins — 8 digits, rubles — 2");
        f.put("money", "rubles, 2 digits");
        f.put("addresses_and_hashes", "deliberately not real: contain the word hammerhall, fail BTC and ETH validation");
        return f;
    }

    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("model", "synthetic exchange: index, chain and rules identical in all profiles; users and partner intensity scaled");
        return m;
    }
}
