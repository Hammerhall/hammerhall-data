package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.crp.check.Replay;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Модуль {@code exchange}: биржа во времени — торги, P2P, рубли, сеть и кошельки, учёт, AML. Самопроверка
 * ({@link Replay}) читает готовые таблицы выпуска и пересчитывает правила своим кодом, движок не вызывая.
 */
public final class ExchangeModule implements Module {
    public static final String NAME = "exchange";
    public static final Key<Map<String, Long>> STATS = Key.of("crp.exchange.stats");

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("world", "people");
    }

    @Override
    public List<String> tables() {
        return List.of("p2p_ads", "p2p_orders", "addresses", "deposits", "withdrawals", "custody_moves", "fiat_transfers",
                "orders", "trades", "candles", "book_snapshots", "ledger_entries", "reserves_daily", "aml_alerts",
                "fee_tier_history");
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Exchange x = new Exchange(ctx);
        x.run();
        Map<String, Long> s = new TreeMap<>();
        s.put("orders", x.engine.orders);
        s.put("trades", x.engine.tradesN);
        s.put("orders_rejected", x.engine.rejected);
        s.put("orders_pending_peak", x.engine.pendingPeak());
        s.put("p2p_created", x.p2p.created);
        s.put("p2p_linked", x.p2p.linkedMade);
        s.put("fee_tier_versions", x.engine.tierHistory.size());
        s.put("deposits_credited", x.chain.credited);
        s.put("withdrawals_sent", x.chain.sent);
        s.put("ledger_entries", x.wallet.entries);
        s.put("events", x.sim.processed);
        ctx.put(STATS, s);
        ctx.log("биржа: " + s);
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        try {
            Replay.run(ctx, report);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("orders", "status", "filled"), Aggregate.countEq("orders", "status", "rejected"),
                Aggregate.countEq("orders", "reason", "limit_year"), Aggregate.countEq("orders", "reason", "self_trade"),
                Aggregate.max("trades", "seq"), Aggregate.countEq("trades", "taker_side", "buy"),
                Aggregate.countEq("p2p_orders", "status", "released"), Aggregate.countEq("p2p_orders", "dispute_result", "refunded"),
                Aggregate.countEq("p2p_orders", "asset", "BTC"), Aggregate.countEq("p2p_orders", "asset", "ETH"),
                Aggregate.countEq("p2p_orders", "fiat", "USD"), Aggregate.countEq("p2p_orders", "fiat", "EUR"),
                Aggregate.countEq("deposits", "status", "credited"), Aggregate.countEq("withdrawals", "status", "completed"),
                Aggregate.countEq("ledger_entries", "kind", "trade"), Aggregate.countEq("aml_alerts", "decision", "blocked"),
                Aggregate.countEq("addresses", "owner", "user_deposit"), Aggregate.max("book_snapshots", "level"),
                Aggregate.countEq("fee_tier_history", "is_current", "t"), Aggregate.countEq("fee_tier_history", "tier", "vip1"));
    }
}
