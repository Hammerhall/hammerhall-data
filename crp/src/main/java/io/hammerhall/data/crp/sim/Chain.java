package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.BitcoinChain;
import io.hammerhall.data.crp.world.Defs;
import io.hammerhall.data.crp.world.FakeIds;
import io.hammerhall.data.crp.world.WithdrawFees;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

import static io.hammerhall.data.crp.world.Defs.ASSETS;
import static io.hammerhall.data.crp.world.Defs.BTC;
import static io.hammerhall.data.crp.world.Defs.RUB;

/**
 * Сеть и кошельки: адреса (депозитные пользователей, горячие, холодные, собственные средства, внешние), депозиты
 * (зачисление после N подтверждений в основной цепи, E8), выводы (комиссия по дате, новый адрес — через 24 ч, дневной
 * лимит по ступени), хранение (сбор с депозитных адресов в горячий, горячий ↔ холодный). Остатки площадки по местам
 * хранения — для резервов.
 */
final class Chain {
    private final Exchange x;
    private final TableSink addresses, custody;
    private final Pending<Dep> deposits;
    private final Pending<Wd> withdrawals;
    long nextAddr = 1, nextDep = 1, nextWd = 1, nextCm = 1;
    final long[] hot = new long[ASSETS], cold = new long[ASSETS], depositWallets = new long[ASSETS], inTransit = new long[ASSETS];
    private final long[] toHot = new long[ASSETS], toHotArrival = new long[ASSETS];
    private final long[] depAddr, extAddr;
    private final long[] hotAddr = new long[2], coldAddr = new long[2], treasuryAddr = new long[2];
    /** Несобранное на депозитных адресах: адрес → по активам. */
    private final TreeMap<Long, long[]> unswept = new TreeMap<>();
    /** Пользователь → адреса, на которые он уже выводил (по сети). */
    private final Map<Long, Boolean> usedTargets = new HashMap<>();
    /** Выведено за сутки (копейки): пользователь → [день, сумма]. */
    private final Map<Integer, long[]> dayOut = new HashMap<>();
    private final Map<String, Boolean> creditedTx = new HashMap<>();
    long credited, sent;

    Chain(Exchange x, TableSink addresses, TableSink deposits, TableSink withdrawals, TableSink custody) {
        this.x = x;
        this.addresses = addresses;
        this.deposits = new Pending<>(deposits);
        this.withdrawals = new Pending<>(withdrawals);
        this.custody = custody;
        depAddr = new long[x.users.size() * 2];
        extAddr = new long[x.users.size() * 2];
    }

    static int chainIdx(int asset) {
        return asset == BTC ? 0 : 1;
    }

    static String chainCode(int asset) {
        return asset == BTC ? "bitcoin" : "ethereum";
    }

    // ---------------------------------------------------------------- адреса

    private final Map<Long, String> risk = new HashMap<>();

    String riskOf(long address) {
        return risk.get(address);
    }

    long address(String chain, String owner, Long userId, String risk, long at) throws IOException {
        long id = nextAddr++;
        if (risk != null) this.risk.put(id, risk);
        Rng r = x.stream("chain.address").at(id);
        addresses.add(id, chain, FakeIds.address(chain, r), owner, userId, risk, at);
        return id;
    }

    long depositAddress(int u, int asset, long at) throws IOException {
        int i = u * 2 + chainIdx(asset);
        if (depAddr[i] == 0) depAddr[i] = address(chainCode(asset), "user_deposit", x.users.get(u).id, null, at);
        return depAddr[i];
    }

    /** Свой внешний кошелёк пользователя в сети (появляется при первом депозите или выводе). */
    long ownWallet(int u, int asset, long at) throws IOException {
        int i = u * 2 + chainIdx(asset);
        if (extAddr[i] == 0) extAddr[i] = address(chainCode(asset), "external", null, null, at);
        return extAddr[i];
    }

    void open() throws IOException {
        long t = x.start;
        for (int c = 0; c < 2; c++) {
            String ch = c == 0 ? "bitcoin" : "ethereum";
            treasuryAddr[c] = address(ch, "treasury", null, null, t);
            coldAddr[c] = address(ch, "cold", null, null, t);
            hotAddr[c] = address(ch, "hot", null, null, t);
        }
        for (Defs.Asset a : Defs.ASSET_LIST) {
            if (a.idx() == RUB) continue;
            long at = Math.max(t, a.listedAt());
            long amount = treasury(a.idx());
            if (at == t) treasury(a.idx(), amount, at);
            else x.sim.at(Ev.of(at * 1000, Ev.MONEY, Ev.Rank.OTHER, () -> treasury(a.idx(), amount, at)));
        }
    }

    /** Собственные средства площадки в холодном кошельке (покрывают доплаты маркетмейкерам и запас). */
    private static long treasury(int a) {
        return switch (a) {
            case Defs.BTC -> 40_00000000L;
            case Defs.ETH -> 600_00000000L;
            case Defs.USDT -> 4_000_000_00000000L;
            case Defs.LINK -> 60_000_00000000L;
            case Defs.UNI -> 150_000_00000000L;
            case Defs.SHIB -> 80_000_000_000_00L;
            case Defs.AAVE -> 3_000_00000000L;
            case Defs.MKR -> 500_00000000L;
            default -> 0;
        };
    }

    private void treasury(int a, long amount, long at) throws IOException {
        int c = chainIdx(a);
        move(a, "treasury", treasuryAddr[c], coldAddr[c], amount, 0, at, true);
    }

    /** Движение хранения: строка сразу (все моменты известны), остатки — по отправке и подтверждению. */
    private void move(int a, String kind, long from, long to, long amount, long netFee, long at, boolean toCold)
            throws IOException {
        long id = nextCm++;
        Rng r = x.stream("chain.custody").at(id);
        long conf = confirmTime(a, at, r);
        String ch = chainCode(a);
        custody.add(id, ch, Defs.asset(a).code(), kind, from, to, dec(amount, a), dec(netFee, a),
                FakeIds.txid(ch, r), at, conf);
        switch (kind) {
            case "sweep" -> depositWallets[a] -= amount;
            case "hot_to_cold" -> hot[a] -= amount;
            case "cold_to_hot" -> cold[a] -= amount;
            default -> {
            }
        }
        long arrive = amount - netFee;
        inTransit[a] += arrive;
        if (!toCold) {
            toHot[a] += arrive;
            toHotArrival[a] = Math.max(toHotArrival[a], conf);
        }
        x.sim.at(Ev.of(conf * 1000, Ev.MONEY, Ev.Rank.OTHER, () -> {
            inTransit[a] -= arrive;
            if (toCold) {
                cold[a] += arrive;
            } else {
                hot[a] += arrive;
                toHot[a] -= arrive;
            }
        }));
    }

    /** Момент подтверждения транзакции, отправленной в {@code t}. */
    long confirmTime(int a, long t, Rng r) {
        if (a == BTC) {
            BitcoinChain.Block b = x.world.bitcoin.firstMainAfter(t + 30 + r.nextInt(240));
            if (b == null) return t + 3_600;
            BitcoinChain.Block c = x.world.bitcoin.mainAt(b.height() + Defs.BITCOIN.confirmations() - 1);
            return c == null ? Math.max(t + 1_800, b.minedAt() + 1_800) : BitcoinChain.seenByExchange(c) + 1;
        }
        long slot = slotAfter(t + 12 + r.nextInt(48));
        return slotTime(slot + Defs.ETHEREUM.confirmations() - 1) + 1 + r.nextInt(5);
    }

    static long slotAfter(long t) {
        long f = Defs.ETHEREUM.firstBlockAt();
        return Math.max(0, Math.ceilDiv(t - f, 12L));
    }

    static long slotTime(long slot) {
        return Defs.ETHEREUM.firstBlockAt() + slot * 12;
    }

    static BigDecimal dec(long v, int a) {
        return BigDecimal.valueOf(v, Defs.asset(a).scale());
    }

    // ---------------------------------------------------------------- депозиты

    final class Dep implements Pending.Row {
        long id;
        int user;
        int asset;
        long addr, from, amount, seen;
        String txid;
        long height = -1, block = -1, orphan = -1, confirmed = -1, creditedAt = -1;
        boolean done;

        @Override
        public boolean done() {
            return done;
        }

        @Override
        public Object[] row() {
            return new Object[]{id, x.users.get(user).id, Defs.asset(asset).code(), addr, from, dec(amount, asset), txid,
                    height < 0 ? null : height, block < 0 ? null : block, orphan < 0 ? null : orphan, seen,
                    confirmed < 0 || confirmed >= x.now ? null : confirmed,
                    creditedAt < 0 || creditedAt >= x.now ? null : creditedAt,
                    creditedAt >= 0 && creditedAt < x.now ? "credited" : "pending"};
        }
    }

    /**
     * Депозит, увиденный биржей в {@code sec}: включение в блок, N подтверждений, зачисление (событие). {@code from} —
     * внешний адрес отправителя (0 — свой кошелёк пользователя).
     */
    Dep deposit(int u, int a, long amount, long from, long sec) throws IOException {
        Dep d = new Dep();
        d.id = nextDep++;
        d.user = u;
        d.asset = a;
        d.amount = amount;
        d.seen = sec;
        d.addr = depositAddress(u, a, sec);
        d.from = from != 0 ? from : ownWallet(u, a, sec);
        Rng r = x.stream("chain.deposit").at(d.id);
        String ch = chainCode(a);
        d.txid = FakeIds.txid(ch, r);
        boolean congested = x.world.withdrawFees.congested(ch, sec);
        long delay = 20 + r.nextInt(120) + (congested ? (long) r.exponential(a == BTC ? 5_400 : 900) : 0);
        if (a == BTC) {
            BitcoinChain.Block b = x.world.bitcoin.firstMainAfter(sec + delay);
            if (b != null) {
                BitcoinChain.Block o = x.world.bitcoin.orphanIn(sec + delay, b.minedAt() - sec - delay + 1);
                if (o != null) d.orphan = o.id();
                d.height = b.height();
                d.block = b.id();
                BitcoinChain.Block c = x.world.bitcoin.mainAt(b.height() + Defs.BITCOIN.confirmations() - 1);
                if (c != null) d.confirmed = BitcoinChain.seenByExchange(c) + r.nextInt(3);
            }
        } else {
            long slot = slotAfter(sec + delay);
            if (slotTime(slot) < x.now) d.height = Defs.ETHEREUM.firstHeight() + slot;
            d.confirmed = slotTime(slot + Defs.ETHEREUM.confirmations() - 1) + 1 + r.nextInt(5);
        }
        if (d.confirmed >= 0) d.creditedAt = d.confirmed + 5 + r.nextInt(90);
        deposits.add(d);
        if (d.creditedAt >= 0 && d.creditedAt < x.now) {
            x.sim.at(Ev.of(d.creditedAt * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_CREDIT, () -> credit(d)).keyed(d.id));
        }
        return d;
    }

    private void credit(Dep d) throws IOException {
        x.wallet.credit(d.user, d.asset, d.amount, d.creditedAt, Wallet.DEPOSIT, Wallet.REF_DEPOSIT, d.id);
        if (creditedTx.putIfAbsent(d.txid, Boolean.TRUE) == null) {
            depositWallets[d.asset] += d.amount;
            unswept.computeIfAbsent(d.addr, k -> new long[ASSETS])[d.asset] += d.amount;
        }
        d.done = true;
        credited++;
        x.flow.credited(d);
        x.aml.deposit(d);
        deposits.flush();
    }

    /**
     * Заложенное {@code reorg_double_credit}: транзакция попала в первый блок глубокой ветки-сироты; биржа шла за этой
     * веткой и зачислила после трёх подтверждений; основная ветка обогнала — та же транзакция в основном блоке,
     * зачислена ещё раз; поправка {@code correction} списывает лишнее.
     */
    void plantReorg(int u, long amount) throws IOException {
        int[] deep = x.world.bitcoin.deepOrphans;
        if (deep.length < 3) return;
        BitcoinChain.Block o1 = x.world.bitcoin.block(deep[0]), o3 = x.world.bitcoin.block(deep[2]);
        long sec = o1.minedAt() - 240;
        x.sim.at(Ev.of(sec * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> {
            Dep d1 = new Dep();
            d1.id = nextDep++;
            d1.user = u;
            d1.asset = BTC;
            d1.amount = amount;
            d1.seen = sec;
            d1.addr = depositAddress(u, BTC, sec);
            d1.from = ownWallet(u, BTC, sec);
            Rng r = x.stream("chain.deposit").at(d1.id);
            d1.txid = FakeIds.txid("bitcoin", r);
            d1.height = o1.height();
            d1.block = o1.id();
            d1.confirmed = BitcoinChain.seenByExchange(o3) + 1;
            d1.creditedAt = d1.confirmed + 20;
            deposits.add(d1);
            x.planted.add("reorg_double_credit_orphan", d1.id);
            x.sim.at(Ev.of(d1.creditedAt * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_CREDIT, () -> credit(d1)).keyed(d1.id));
            BitcoinChain.Block main = x.world.bitcoin.mainAt(o1.height());
            BitcoinChain.Block conf = x.world.bitcoin.mainAt(o1.height() + Defs.BITCOIN.confirmations() - 1);
            long seen2 = BitcoinChain.seenByExchange(x.world.bitcoin.mainAt(o1.height() + 3)) + 2;
            x.sim.at(Ev.of(seen2 * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_SEEN, () -> {
                Dep d2 = new Dep();
                d2.id = nextDep++;
                d2.user = u;
                d2.asset = BTC;
                d2.amount = amount;
                d2.seen = seen2;
                d2.addr = d1.addr;
                d2.from = d1.from;
                d2.txid = d1.txid;
                d2.height = main.height();
                d2.block = main.id();
                d2.confirmed = Math.max(seen2, BitcoinChain.seenByExchange(conf) + 1);
                d2.creditedAt = d2.confirmed + 30;
                deposits.add(d2);
                x.planted.add("reorg_double_credit", d2.id);
                x.sim.at(Ev.of(d2.creditedAt * 1000, Ev.MONEY, Ev.Rank.DEPOSIT_CREDIT, () -> credit(d2)).keyed(d2.id));
                long fix = d2.creditedAt + 2 * 3_600 + 600;
                x.sim.at(Ev.of(fix * 1000, Ev.MONEY, Ev.Rank.CORRECTION, () -> {
                    long take = Math.min(amount, x.wallet.available(u, BTC));
                    if (take > 0) x.wallet.debit(u, BTC, take, fix, Wallet.CORRECTION, Wallet.REF_DEPOSIT, d2.id);
                }).keyed(d2.id));
            }));
        }));
    }

    // ---------------------------------------------------------------- выводы

    final class Wd implements Pending.Row {
        long id;
        int user, asset;
        long to, amount, fee, netFee = -1, requested, decided = -1, sent = -1, confirmed = -1;
        long height = -1, block = -1;
        String txid, status = "pending", reason;
        boolean done;

        @Override
        public boolean done() {
            return done;
        }

        @Override
        public Object[] row() {
            return new Object[]{id, x.users.get(user).id, Defs.asset(asset).code(), to, dec(amount, asset), dec(fee, asset),
                    netFee < 0 ? null : dec(netFee, asset), requested,
                    decided < 0 || decided >= x.now ? null : decided, sent < 0 || sent >= x.now ? null : sent,
                    sent < 0 || sent >= x.now ? null : txid, sent < 0 || sent >= x.now ? null : height,
                    sent < 0 || sent >= x.now || block < 0 ? null : block,
                    confirmed < 0 || confirmed >= x.now ? null : confirmed,
                    status.equals("completed") && (confirmed < 0 || confirmed >= x.now) ? "pending" : status, reason};
        }
    }

    /** Лимит вывода в сутки (копейки) по ступени на момент. */
    static long dayLimit(User u, long sec) {
        return u.l2At > 0 && u.l2At <= sec ? Defs.WITHDRAW_DAY_L2_KOP : Defs.WITHDRAW_DAY_L1_KOP;
    }

    /** Заявка на вывод в {@code sec} (событие WITHDRAW_REQUEST). false — не подана (не хватает, меньше минимума). */
    boolean withdraw(int u, int a, long amount, long to, long sec) throws IOException {
        User usr = x.users.get(u);
        if (!usr.active(sec)) return false;
        WithdrawFees.Row fr = x.world.withdrawFees.at(a, sec);
        if (amount < fr.min()) return false;
        long need = amount + fr.fee();
        if (x.wallet.available(u, a) < need) return false;
        Wd w = new Wd();
        w.id = nextWd++;
        w.user = u;
        w.asset = a;
        w.to = to;
        w.amount = amount;
        w.fee = fr.fee();
        w.requested = sec;
        x.wallet.lock(u, a, need);
        withdrawals.add(w);
        Rng r = x.stream("chain.withdraw").at(w.id);
        int k = x.world.point(sec);
        long kop = x.world.toRubKop(a, amount, k);
        int day = (int) Defs.mskDate(sec).toEpochDay();
        long[] dv = dayOut.computeIfAbsent(u, kk -> new long[2]);
        if (dv[0] != day) {
            dv[0] = day;
            dv[1] = 0;
        }
        if (dv[1] + kop > dayLimit(usr, sec)) {
            w.status = "rejected";
            w.reason = "limit_day";
            w.decided = sec;
            settleAt(w, sec);
            return true;
        }
        dv[1] += kop;
        long key = (usr.id << 24) ^ to;
        boolean fresh = usedTargets.putIfAbsent(key, Boolean.TRUE) == null;
        if (kop >= 3_000_000_00L) {
            w.decided = sec + 2 * 3_600 + r.nextInt(10 * 3_600);
            if (r.chance(0.04)) {
                w.status = "rejected";
                w.reason = "aml_review";
                settleAt(w, w.decided);
                return true;
            }
        } else {
            w.decided = sec + 5 + r.nextInt(300);
        }
        long send = w.decided + 30 + r.nextInt(600);
        if (fresh) {
            long hold = sec + Defs.NEW_ADDRESS_HOLD_HOURS * 3_600L;
            if (r.chance(0.05)) {
                w.status = "cancelled";
                w.reason = "user_cancelled";
                long at = sec + 600 + r.nextInt(20 * 3_600);
                w.decided = at;
                settleAt(w, at);
                return true;
            }
            send = Math.max(send, hold + r.nextInt(1_800));
        }
        w.status = "completed";
        settleAt(w, send);
        return true;
    }

    private void settleAt(Wd w, long at) {
        x.sim.at(Ev.of(at * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_FINAL, () -> finalize(w, at)).keyed(w.id));
    }

    private void finalize(Wd w, long at) throws IOException {
        long need = w.amount + w.fee;
        if (!w.status.equals("completed")) {
            x.wallet.unlock(w.user, w.asset, need);
            w.done = true;
            withdrawals.flush();
            return;
        }
        Rng r = x.stream("chain.withdraw.send").at(w.id);
        long netFee = Math.max(1, w.fee * (30 + r.nextInt(50)) / 100);
        if (hot[w.asset] < w.amount + netFee) {
            // горячего не хватает — пополнить (из холодного, затем сбором с депозитных адресов), отправить после прихода
            long again = ensureHot(w.asset, w.amount + netFee, at);
            x.sim.at(Ev.of(again * 1000, Ev.MONEY, Ev.Rank.WITHDRAW_FINAL, () -> finalize(w, again)).keyed(w.id));
            return;
        }
        w.sent = at;
        w.netFee = netFee;
        x.wallet.debitLocked(w.user, w.asset, w.amount, at, Wallet.WITHDRAWAL, Wallet.REF_WITHDRAWAL, w.id);
        x.wallet.debitLocked(w.user, w.asset, w.fee, at, Wallet.WITHDRAWAL_FEE, Wallet.REF_WITHDRAWAL, w.id);
        hot[w.asset] -= w.amount + netFee;
        String ch = chainCode(w.asset);
        w.txid = FakeIds.txid(ch, r);
        if (w.asset == BTC) {
            BitcoinChain.Block b = x.world.bitcoin.firstMainAfter(at + 30 + r.nextInt(200));
            if (b != null) {
                w.height = b.height();
                w.block = b.id();
                BitcoinChain.Block c = x.world.bitcoin.mainAt(b.height() + Defs.BITCOIN.confirmations() - 1);
                if (c != null) w.confirmed = BitcoinChain.seenByExchange(c) + 1;
            }
        } else {
            long slot = slotAfter(at + 12 + r.nextInt(30));
            w.height = Defs.ETHEREUM.firstHeight() + slot;
            w.confirmed = slotTime(slot + Defs.ETHEREUM.confirmations() - 1) + 1;
        }
        w.done = true;
        sent++;
        x.aml.withdrawal(w);
        withdrawals.flush();
    }

    /** Пополнить горячий до {@code need}: момент, когда придёт последнее пополнение. */
    private long ensureHot(int a, long need, long at) throws IOException {
        long short1 = need - hot[a] - toHot[a];
        if (short1 > 0) {
            int c = chainIdx(a);
            long fromCold = Math.min(cold[a], short1 + target(a));
            if (fromCold > 0) {
                move(a, "cold_to_hot", coldAddr[c], hotAddr[c], fromCold, 0, at, false);
                short1 -= fromCold;
            }
            long t = at + 1;
            while (short1 > 0) {
                long best = -1, bestV = 0;
                for (Map.Entry<Long, long[]> e : unswept.entrySet()) {
                    if (e.getValue()[a] > bestV) {
                        bestV = e.getValue()[a];
                        best = e.getKey();
                    }
                }
                long fee = Math.max(1, Defs.baseWithdrawFee(a) / 10);
                if (best < 0 || bestV <= fee) {
                    long su = 0;
                    for (long[] v : unswept.values()) su += v[a];
                    throw new IllegalStateException("нет средств площадки: актив " + a + " нужно " + need + " горячий " + hot[a]
                            + " холодный " + cold[a] + " в пути " + inTransit[a] + " к горячему " + toHot[a] + " депозитные "
                            + depositWallets[a] + " несобрано " + su + " обязательства " + x.wallet.liabilities(a) + " момент " + at);
                }
                move(a, "sweep", best, hotAddr[c], bestV, fee, t++, false);
                unswept.get(best)[a] = 0;
                short1 -= bestV - fee;
            }
        }
        return Math.max(at + 60, toHotArrival[a] + 1);
    }

    /** Цель горячего кошелька: ≈ 6 % обязательств. */
    long target(int a) {
        return x.wallet.liabilities(a) / 16 + Defs.baseWithdrawFee(a) * 50;
    }

    // ---------------------------------------------------------------- хранение по расписанию

    void planDay(LocalDate d, long from, long to) {
        long sweepAt = Defs.mskMidnight(d) + 4 * 3_600;
        long rebalanceAt = Defs.mskMidnight(d) + 5 * 3_600;
        boolean weekly = d.getDayOfWeek() == DayOfWeek.SUNDAY;
        boolean quarterly = weekly && d.getDayOfMonth() <= 7 && (d.getMonthValue() - 1) % 3 == 0;
        long min = quarterly ? 10_000_00L : weekly ? 300_000_00L : 1_000_000_00L;
        if (sweepAt >= from && sweepAt < to) {
            x.sim.at(Ev.of(sweepAt * 1000, Ev.MONEY, Ev.Rank.OTHER, () -> sweep(sweepAt, min)));
        }
        if (rebalanceAt >= from && rebalanceAt < to) {
            x.sim.at(Ev.of(rebalanceAt * 1000, Ev.MONEY, Ev.Rank.OTHER, () -> rebalance(rebalanceAt)));
        }
    }

    private void sweep(long at, long minKop) throws IOException {
        long t = at;
        for (Map.Entry<Long, long[]> e : unswept.entrySet()) {
            long[] v = e.getValue();
            for (int a = 1; a < ASSETS; a++) {
                if (v[a] <= 0) continue;
                long kop = x.world.toRubKop(a, v[a], x.world.point(at));
                if (kop < minKop) continue;
                long fee = Math.max(1, Defs.baseWithdrawFee(a) / 10);
                if (v[a] <= fee) continue;
                int c = chainIdx(a);
                move(a, "sweep", e.getKey(), hotAddr[c], v[a], fee, t, false);
                v[a] = 0;
                t++;
            }
        }
        unswept.values().removeIf(v -> {
            for (long y : v) if (y != 0) return false;
            return true;
        });
    }

    private void rebalance(long at) throws IOException {
        long t = at;
        for (Defs.Asset as : Defs.ASSET_LIST) {
            int a = as.idx();
            if (a == RUB || !as.listed(at) && hot[a] == 0) continue;
            long tg = target(a);
            int c = chainIdx(a);
            if (hot[a] > 2 * tg + Defs.baseWithdrawFee(a)) {
                move(a, "hot_to_cold", hotAddr[c], coldAddr[c], hot[a] - tg, 0, t++, true);
            } else if (hot[a] < tg / 2 && cold[a] > 0) {
                move(a, "cold_to_hot", coldAddr[c], hotAddr[c], Math.min(cold[a], tg - hot[a]), 0, t++, false);
            }
        }
    }

    void finish() throws IOException {
        deposits.finish();
        withdrawals.finish();
    }
}
