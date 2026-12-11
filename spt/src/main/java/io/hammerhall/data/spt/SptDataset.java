package io.hammerhall.data.spt;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.league.LeagueModules;
import io.hammerhall.data.spt.raw.FeedPayloadsModule;
import io.hammerhall.data.spt.stadium.StadiumModule;
import io.hammerhall.data.spt.tv.TvModule;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Набор {@code spt-data-v1}: футбольная лига «Девять миров». */
public final class SptDataset implements Dataset {
    public static final String CODE = "spt";
    public static final String GENERATOR_VERSION = "spt-gen 0.2.0";
    public static final long DEFAULT_SEED = 20261206L;
    static final Period PERIOD = Period.common(Period.MOSCOW);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Спорт: лига «Девять миров»";
    }

    @Override
    public String version() {
        return SptSchema.VERSION;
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
        return SptSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new LeagueModules.LeagueModule(), new LeagueModules.PlayersModule(), new LeagueModules.MatchesModule(),
                new LeagueModules.EventsModule(), new LeagueModules.AwardsModule(), new StadiumModule(), new TvModule(),
                new FeedPayloadsModule());
    }

    @Override
    public Release.Docs docs() {
        return new SptDocs();
    }

    @Override
    public List<Input> inputs() {
        return SptInputs.INPUTS.stream().map(SptInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return SptInputs.verify(cfg, strict);
    }

    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("selection", "лига, матчи, события и лента — целиком во всех профилях; болельщики — по хешу компании, "
                + "зрители эфиров — по хешу id пользователя «Свартальвхейма» (доля — scale)");
        return m;
    }
}
