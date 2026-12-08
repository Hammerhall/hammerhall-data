package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.crp.CrpInputs;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static io.hammerhall.data.crp.world.Defs.ASSETS;

/**
 * Модуль {@code world}: справочники биржи (сети, активы, пары, комиссии, правила, комиссии вывода), индекс каждые
 * 5 минут, блоки биткоина и их наблюдения узлами. Одни во всех профилях.
 */
public final class WorldModule implements Module {
    public static final String NAME = "world";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> tables() {
        return List.of("chains", "assets", "markets", "fee_schedule", "limits", "withdraw_fees", "index_prices", "blocks",
                "block_seen");
    }

    public static BigDecimal dec(long units, int scale) {
        return BigDecimal.valueOf(units, scale);
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        CrpInputs.Loaded in = CrpInputs.load(ctx.config());
        long start = ctx.period().startEpoch();
        long now = ctx.period().nowEpoch();
        int points = (int) ((now - start) / PriceModel.STEP);
        PriceModel.Result pm = PriceModel.build(ctx.streams(), start, points);
        BitcoinChain btc = BitcoinChain.build(ctx.streams(), start, now);
        String[] nodeNames = {"Moscow", "Saint Petersburg", "Yekaterinburg", "Novosibirsk"};
        long[] nodeCities = new long[4];
        for (int i = 0; i < 4; i++) {
            CrpInputs.City c = in.cityByName.get(nodeNames[i]);
            if (c == null) throw new IllegalStateException("в cities нет города узла " + nodeNames[i]);
            nodeCities[i] = c.id();
        }
        WithdrawFees wf = WithdrawFees.build(ctx.streams(), pm.regimeByDay(), start, now);
        World w = new World(start, now, pm, in.usdRate, btc, nodeCities, wf);
        ctx.put(World.KEY, w);
        ctx.planted().add("stale_index", PriceModel.STALE_AT);
        ctx.planted().add("depeg", PriceModel.DEPEG_AT);

        TableSink chains = ctx.sink("chains");
        for (Defs.Chain c : List.of(Defs.BITCOIN, Defs.ETHEREUM)) {
            chains.add(c.code(), c.name(), c.consensus(), c.blockSeconds(), (short) c.confirmations(), c.firstHeight(),
                    c.firstBlockAt(), c.addressFormat());
        }
        ctx.close("chains");
        TableSink assets = ctx.sink("assets");
        for (Defs.Asset a : Defs.ASSET_LIST) {
            assets.add(a.code(), a.name(), a.nameRu(), a.kind(), a.chain(), (short) a.scale(), a.listedAt(),
                    a.delistAnnouncedAt(), a.delistedAt(), a.liquidFrom());
        }
        ctx.close("assets");
        TableSink markets = ctx.sink("markets");
        for (Defs.Market m : w.markets) {
            int qs = Defs.asset(m.quote()).scale(), bs = Defs.asset(m.base()).scale();
            markets.add(m.id(), m.symbol(), Defs.asset(m.base()).code(), Defs.asset(m.quote()).code(), dec(m.tick(), qs),
                    dec(m.lot(), bs), dec(m.minNotional(), qs), BigDecimal.valueOf(m.bandPct()), dec(m.openPrice(), qs),
                    m.openedAt(), m.closedAt());
        }
        ctx.close("markets");
        TableSink fees = ctx.sink("fee_schedule");
        for (Defs.Fee f : Defs.FEES) {
            fees.add(f.from(), Defs.TIERS[f.tier()], f.minVolumeKop(), BigDecimal.valueOf(f.makerPpm(), 4),
                    BigDecimal.valueOf(f.takerPpm(), 4));
        }
        TableSink limits = ctx.sink("limits");
        for (Defs.Limit l : Defs.LIMITS) limits.add(l.from(), l.audience(), l.kind(), BigDecimal.valueOf(l.value4(), 4));
        TableSink wfs = ctx.sink("withdraw_fees");
        for (WithdrawFees.Row r : wf.rows()) {
            int s = Defs.asset(r.asset()).scale();
            wfs.add(Defs.asset(r.asset()).code(), r.from(), dec(r.fee(), s), dec(r.min(), s), r.congested());
        }
        ctx.close("withdraw_fees");

        // индекс — по времени; внутри точки — по коду актива
        List<Defs.Asset> byCode = new ArrayList<>(Defs.ASSET_LIST);
        byCode.sort((a, b) -> a.code().compareTo(b.code()));
        TableSink ix = ctx.streamSink("index_prices");
        for (int k = 0; k < points; k++) {
            long t = start + k * PriceModel.STEP;
            for (Defs.Asset a : byCode) {
                if (a.idx() == Defs.RUB || w.usd[a.idx()][k] == 0) continue;
                ix.add(t, a.code(), dec(w.usd[a.idx()][k], 8), dec(w.rub[a.idx()][k], 8));
            }
        }
        ctx.close("index_prices");

        TableSink blocks = ctx.streamSink("blocks");
        for (BitcoinChain.Block b : btc.blocks()) {
            blocks.add((long) b.id(), b.height(), b.hash(), b.parent() == 0 ? null : (long) b.parent(), b.minedAt(),
                    b.txCount(), b.main());
        }
        ctx.close("blocks");
        TableSink seen = ctx.streamSink("block_seen");
        String[] sorted = BitcoinChain.NODES.clone();
        java.util.Arrays.sort(sorted);
        for (BitcoinChain.Block b : btc.blocks()) {
            for (String node : sorted) {
                int n = java.util.Arrays.asList(BitcoinChain.NODES).indexOf(node);
                long ms = b.seenMs()[n];
                seen.add((long) b.id(), node, nodeCities[n], Math.floorDiv(ms, 1000), (short) Math.floorMod(ms, 1000));
            }
        }
        ctx.close("block_seen");
        ctx.log("мир: точек индекса " + points + ", блоков " + btc.blocks().size() + " (высота " + btc.tipHeight() + ")");
        if (ASSETS != Defs.ASSET_LIST.size()) throw new IllegalStateException("активы");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        World w = ctx.get(World.KEY);
        WorldChecks.run(ctx, w, report);
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("blocks", "is_main", "f"), Aggregate.max("blocks", "height"),
                Aggregate.min("index_prices", "usd"), Aggregate.max("index_prices", "rub"),
                Aggregate.countEq("withdraw_fees", "congested", "t"));
    }
}
