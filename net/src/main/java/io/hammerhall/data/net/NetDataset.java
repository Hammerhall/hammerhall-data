package io.hammerhall.data.net;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.net.change.ChangeModule;
import io.hammerhall.data.net.changes.RawModule;
import io.hammerhall.data.net.logs.LogsModule;
import io.hammerhall.data.net.response.ResponseModule;
import io.hammerhall.data.net.telemetry.TelemetryModule;
import io.hammerhall.data.net.traffic.TrafficModule;
import io.hammerhall.data.net.video.VideoModule;
import io.hammerhall.data.net.world.WorldModule;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Набор {@code net-data-v1}: сеть «Хвергельмир» — узлы, журналы, инциденты. */
public final class NetDataset implements Dataset {
    public static final String CODE = "net";
    public static final String GENERATOR_VERSION = "net-gen 0.2.0";
    public static final long DEFAULT_SEED = 20261205L;
    static final Period PERIOD = Period.common(Period.MOSCOW);

    @Override
    public String code() {
        return CODE;
    }

    @Override
    public String title() {
        return "Сеть «Хвергельмир»: узлы, журналы, инциденты";
    }

    @Override
    public String version() {
        return NetSchema.VERSION;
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
        return NetSchema.build();
    }

    @Override
    public List<Module> modules() {
        return List.of(new WorldModule(), new ChangeModule(), new TrafficModule(), new VideoModule(), new TelemetryModule(),
                new LogsModule(), new ResponseModule(), new RawModule());
    }

    @Override
    public Release.Docs docs() {
        return new NetDocs();
    }

    @Override
    public List<Input> inputs() {
        return NetInputs.INPUTS.stream().map(NetInputs.In::input).toList();
    }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        return NetInputs.verify(cfg, strict);
    }

    @Override
    public Map<String, Object> manifestFields(GenContext ctx) {
        return Map.of();
    }
}
