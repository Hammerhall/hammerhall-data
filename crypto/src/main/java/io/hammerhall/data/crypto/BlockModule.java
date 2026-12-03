package io.hammerhall.data.crypto;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;

import java.io.IOException;
import java.util.List;

final class BlockModule implements Module {
    @Override public String name() { return "chain"; }
    @Override public List<String> tables() { return List.of("blocks"); }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("blocks", "branch_status", "orphan"));
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        TableSink blocks = ctx.streamSink("blocks");
        long start = ctx.period().startEpoch();
        Integer parent = null;
        int id = 0;
        for (int height = 0; height < ExchangeModule.roundCount(ctx); height++) {
            long time = start + 900 + height * 180L;
            int canonical = ++id;
            blocks.add(canonical, parent, height, time, "canonical");
            if (height > 0 && height % 5 == 0) {
                blocks.add(++id, parent, height, time + 3, "orphan");
            }
            parent = canonical;
        }
    }
}
