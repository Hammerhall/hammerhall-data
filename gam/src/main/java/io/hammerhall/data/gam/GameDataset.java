package io.hammerhall.data.gam;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.gam.chat.ChatModule;
import io.hammerhall.data.gam.moderation.ModerationModule;
import io.hammerhall.data.gam.people.PeopleModule;
import io.hammerhall.data.gam.play.PlayModule;
import io.hammerhall.data.gam.replay.ReplayModule;
import io.hammerhall.data.gam.world.WorldModule;

import java.io.IOException;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/** Набор {@code gam-data-v1}: игровой сервер «Вигрид». */
public final class GameDataset implements Dataset {
    public static final String CODE = "gam";
    public static final String GENERATOR_VERSION = "gam-gen 0.2.0";
    public static final long DEFAULT_SEED = 20261206L;
    /** Общее окно связанных наборов; пояс бизнеса — UTC (сутки сервера и смена витрины — 00:00 UTC). */
    static final Period PERIOD = Period.common(ZoneOffset.UTC);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Игровой сервер «Вигрид»";
    }

    @Override
    public String version() {
        return GameSchema.VERSION;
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
        return GameSchema.build();
    }

    @Override
    public List<Module> modules() {
        // расширение — в конце: прежние модули и их таблицы не меняются
        return List.of(new WorldModule(), new PeopleModule(), new PlayModule(), new ReplayModule(), new ChatModule(),
                new ModerationModule());
    }

    @Override
    public Release.Docs docs() {
        return new GameDocs();
    }

    @Override
    public List<Input> inputs() {
        return GameInputs.INPUTS.stream().map(GameInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return GameInputs.verify(cfg, strict);
    }

    @Override
    public Map<String, Object> manifestFields(io.hammerhall.data.core.gen.GenContext ctx) {
        return GameDocs.manifestFields(ctx);
    }
}
