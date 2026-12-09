package io.hammerhall.data.sup;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.sup.center.CenterModule;
import io.hammerhall.data.sup.desk.DeskModule;
import io.hammerhall.data.sup.flow.ContactModule;
import io.hammerhall.data.sup.flow.WfmModule;
import io.hammerhall.data.sup.integration.IntegrationModule;
import io.hammerhall.data.sup.mdm.MdmModule;
import io.hammerhall.data.sup.people.PeopleModule;
import io.hammerhall.data.sup.text.TextModule;
import io.hammerhall.data.sup.world.World;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Набор {@code sup-data-v1}: служба поддержки «Фенсалир» и единый клиент. */
public final class SupDataset implements Dataset {
    public static final String CODE = "sup";
    public static final String GENERATOR_VERSION = "sup-gen 0.1.0";
    public static final long DEFAULT_SEED = 20261207L;
    /** Общее окно связанных наборов; пояс бизнеса — Москва. */
    static final Period PERIOD = Period.common(Period.MOSCOW);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Служба поддержки «Фенсалир»";
    }

    @Override
    public String version() {
        return SupSchema.VERSION;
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
        return SupSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new CenterModule(), new PeopleModule(), new WfmModule(), new MdmModule(), new ContactModule(),
                new DeskModule(), new TextModule(), new IntegrationModule());
    }

    @Override
    public Release.Docs docs() {
        return new SupDocs();
    }

    @Override
    public List<Input> inputs() {
        return SupInputs.INPUTS.stream().map(SupInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return World.load(cfg, strict).manifest;
    }

    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        return SupDocs.manifestFields(ctx);
    }
}
