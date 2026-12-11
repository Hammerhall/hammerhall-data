package io.hammerhall.data.bnk;

import io.hammerhall.data.bnk.changes.RawModule;
import io.hammerhall.data.bnk.changes.ScdModule;
import io.hammerhall.data.bnk.life.LifeModule;
import io.hammerhall.data.bnk.people.PeopleModule;
import io.hammerhall.data.bnk.world.WorldModule;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Набор {@code bnk-data-v1}: банки «Драупнир» и тринадцать иностранных. */
public final class BankDataset implements Dataset {
    public static final String CODE = "bnk";
    public static final String GENERATOR_VERSION = "bnk-gen 0.4.0";
    public static final long DEFAULT_SEED = 20261205L;
    static final Period PERIOD = Period.common(Period.MOSCOW);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Банки «Драупнир» и тринадцать иностранных";
    }

    @Override
    public String version() {
        return BankSchema.VERSION;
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
        return BankSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new WorldModule(), new PeopleModule(), new LifeModule(LifeModule.defaultBehaviors()), new ScdModule(),
                new RawModule());
    }

    @Override
    public Release.Docs docs() {
        return new BankDocs();
    }

    @Override
    public List<Input> inputs() {
        return BankInputs.INPUTS.stream().map(BankInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return BankInputs.verify(cfg, strict);
    }
}
