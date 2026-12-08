package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Planted;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.crp.people.People;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;
import io.hammerhall.data.crp.world.World;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;


/**
 * Биржа целиком: одно время на всех (очередь событий), остатки, движок, сеть и кошельки, P2P, рубли, поведение
 * пользователей и партнёров, AML. Часы: в начале каждого часа — снимок стакана и свечи; в полночь по Москве — итоги
 * суток (проводки, резервы), уровень комиссии, план суток.
 */
public final class Exchange {
    final GenContext ctx;
    final World world;
    final People people;
    final List<User> users;
    final Sim sim;
    final Wallet wallet;
    final Purchases purchases;
    final Engine engine;
    final Chain chain;
    final P2p p2p;
    final Fiat fiat;
    final Aml aml;
    final Flow flow;
    final Makers makers;
    final Planted planted;
    final double scale;
    final long start, now;
    final TableSink candles, snaps, ledger, reserves;

    public Exchange(GenContext ctx) throws IOException {
        this.ctx = ctx;
        this.world = ctx.get(World.KEY);
        this.people = ctx.get(People.KEY);
        this.users = people.users;
        this.planted = ctx.planted();
        this.scale = ctx.profile().scale();
        this.start = world.start;
        this.now = world.now;
        this.sim = new Sim(now * 1000);
        long[] ids = new long[users.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = users.get(i).id;
        this.wallet = new Wallet(users.size(), ids);
        this.purchases = new Purchases(users.size());
        // порядок открытия: справочные для ссылок — раньше
        this.p2p = new P2p(this, ctx.sink("p2p_ads"), ctx.streamSink("p2p_orders"));
        this.chain = new Chain(this, ctx.streamSink("addresses"), ctx.streamSink("deposits"), ctx.streamSink("withdrawals"),
                ctx.streamSink("custody_moves"));
        this.fiat = new Fiat(this, ctx.streamSink("fiat_transfers"));
        this.engine = new Engine(world, users, wallet, purchases, planted, sim, ctx.streamSink("orders"), ctx.streamSink("trades"));
        this.candles = ctx.streamSink("candles");
        this.snaps = ctx.streamSink("book_snapshots");
        this.ledger = ctx.streamSink("ledger_entries");
        this.reserves = ctx.streamSink("reserves_daily");
        this.aml = new Aml(this, ctx.sink("aml_alerts"));
        this.flow = new Flow(this);
        this.makers = new Makers(this);
    }

    RandomStreams.Stream stream(String name) {
        return ctx.stream(name);
    }

    public void run() throws IOException {
        p2p.planAds();
        chain.open();
        long firstHour = Math.floorDiv(start, 3_600) * 3_600 + 3_600;
        LocalDate day = Defs.mskDate(start);
        dayStart(day);
        for (long h = firstHour; h <= now; h += 3_600) {
            sim.runUntil(h * 1000);
            LocalDate d = Defs.mskDate(h);
            if (!d.equals(day)) {
                dayEnd(day, h);
                day = d;
                if (h < now) dayStart(day);
            }
            engine.hour(h * 1000, candles, snaps);
            if (h % 86_400 == 0 && Defs.mskDate(h).getDayOfMonth() == 1) {
                ctx.log("  " + Defs.mskDate(h) + ": заявок " + engine.orders + ", сделок " + engine.tradesN + ", очередь " + sim.size()
                        + ", проводок " + wallet.entries);
            }
        }
        sim.runUntil(now * 1000);
        dayEnd(day, now);
        engine.finish();
        engine.tierHistory.write(ctx.sink("fee_tier_history"));
        chain.finish();
        p2p.finish();
        fiat.finish();
        aml.finish();
    }

    private void dayStart(LocalDate d) throws IOException {
        engine.dayStart(d);
        if (d.equals(Defs.LICENSE)) fiat.settlement += Fiat.OWN_RUB;
        long from = Math.max(start, Defs.mskMidnight(d));
        long to = Math.min(now, Defs.mskMidnight(d.plusDays(1)));
        makers.planDay(d, from, to);
        flow.planDay(d, from, to);
        chain.planDay(d, from, to);
    }

    /** Итоги суток: проводки, резервы на конец суток. */
    private void dayEnd(LocalDate d, long endSec) throws IOException {
        wallet.dayEnd(ledger);
        if (!wallet.ledgerMatches()) throw new IllegalStateException("проводки разошлись с остатками на " + d);
        for (Defs.Asset a : BY_CODE) {
            if (a.listedAt() >= endSec) continue;
            int i = a.idx();
            int s = a.scale();
            long liab = wallet.liabilities(i);
            long hot = i == Defs.RUB ? fiat.settlement : chain.hot[i];
            reserves.add(d, a.code(), BigDecimal.valueOf(liab, s), BigDecimal.valueOf(chain.depositWallets[i], s),
                    BigDecimal.valueOf(hot, s), BigDecimal.valueOf(chain.cold[i], s), BigDecimal.valueOf(chain.inTransit[i], s));
        }
        aml.dayEnd(d);
    }

    static final List<Defs.Asset> BY_CODE = Defs.ASSET_LIST.stream()
            .sorted((p, q) -> p.code().compareTo(q.code())).toList();
}
