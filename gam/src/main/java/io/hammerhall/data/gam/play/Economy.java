package io.hammerhall.data.gam.play;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.gam.GameInputs;
import io.hammerhall.data.gam.people.People;
import io.hammerhall.data.gam.people.Plans;
import io.hammerhall.data.gam.world.World;

import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Экономика: кошелёк (журнал — каждое изменение серебра и рун с причиной, ссылкой и остатком после; с начала окна
 * остатки нулевые), инвентарь, покупки по плану (зачисление, двойное начисление по чеку, возврат — если руны не
 * потрачены, оспаривание — всегда), «Сага» (опыт, уровни, награды дорожек), витрина, награды подписчикам, компенсации
 * инцидентов, подарки (фермы ботов и мошенники).
 */
final class Economy {
    static final int SAGA_PRICE = 950, LEVEL_XP = 1000, LEVELS = 60, RENAME_PRICE = 300;
    private final Engine e;
    private final World w;
    private final People p;
    long ledgerSeq = 1, invSeq = 1, claimSeq = 1;
    final long[] silver, runes;
    final int[] reserved;
    final byte[] sagaSeason, sagaPaid, sagaPaidLevel;
    final int[] sagaXp;
    private final int[][] inv;
    private final int[] perkMonth;
    private final byte[] perkMonthOk, perkSeason, perkSeasonOk;
    private final Map<Integer, TreeSet<Integer>> witnesses = new HashMap<>();
    private final java.util.Set<Long> eventGiven = new java.util.HashSet<>();
    private final RandomStreams.Stream sLogin;
    /** Покупка → строка журнала зачисления (для инвентаря набора). */
    private final List<Plans.Purchase> plan;
    private final Map<Integer, Plans.Rename> renames = new HashMap<>();
    long shopBuys, sagaBuys, perkOk;
    /** Оспорит платёж: тратит руны сразу (поэтому оспаривание уводит руны в минус). */
    private final boolean[] spender;

    Economy(Engine e) {
        this.e = e;
        this.w = e.w;
        this.p = e.p;
        int n = e.n;
        silver = new long[n];
        runes = new long[n];
        reserved = new int[n];
        sagaSeason = new byte[n];
        sagaPaid = new byte[n];
        sagaPaidLevel = new byte[n];
        sagaXp = new int[n];
        inv = new int[n][];
        perkMonth = new int[n];
        perkMonthOk = new byte[n];
        perkSeason = new byte[n];
        perkSeasonOk = new byte[n];
        sLogin = e.rs.stream("play.economy.login");
        plan = p.purchases;
        for (Plans.Rename r : p.renames) renames.put(r.id(), r);
        spender = new boolean[n];
        for (Plans.Purchase x : plan) if (x.status.equals("chargeback")) spender[x.player - 1] = true;
    }

    // ---------------------------------------------------------------- журнал и инвентарь

    /** Строка журнала; возвращает её id. */
    long ledger(long t, int i, boolean isRunes, long amount, String reason, long ref) throws IOException {
        long id = ledgerSeq++;
        long after;
        if (isRunes) after = runes[i] += amount;
        else after = silver[i] += amount;
        e.out.ledger.add(id, i + 1, isRunes ? "runes" : "silver", amount, reason, ref, t, after);
        e.checks.ledger(id, i, isRunes, amount, reason, ref, t, after);
        return id;
    }

    boolean owns(int i, int item) {
        int[] a = inv[i];
        if (a == null) return false;
        for (int k = 1; k <= a[0]; k++) if (a[k] == item) return true;
        return false;
    }

    void give(long t, int i, int item, String source, long ledgerId, long revoked) throws IOException {
        if (owns(i, item)) return;
        int[] a = inv[i];
        if (a == null) a = inv[i] = new int[8];
        if (a[0] + 1 >= a.length) a = inv[i] = java.util.Arrays.copyOf(a, a.length * 2);
        a[++a[0]] = item;
        long id = invSeq++;
        e.out.inventory.add(id, i + 1, item, t, source, ledgerId == 0 ? null : ledgerId, revoked == 0 ? null : revoked);
        e.checks.inventory(id, i, source, ledgerId, t);
    }

    /** Стартовые предметы учётных записей, созданных до окна, — в момент создания (по id). */
    void init() throws IOException {
        for (int i = 0; i < e.n && p.created[i] < e.start; i++) {
            for (int item : w.starterItems) give(p.created[i], i, item, "starter", 0, 0);
        }
    }

    void starter(long t, int i) throws IOException {
        for (int item : w.starterItems) give(t, i, item, "starter", 0, 0);
    }

    // ---------------------------------------------------------------- награды матча, «Сага»

    void quest(long t, int i, int amount, long matchId) throws IOException {
        ledger(t, i, false, amount, "quest", matchId);
    }

    private void sagaSeasonOf(int i, int s) {
        if (sagaSeason[i] != s) {
            sagaSeason[i] = (byte) s;
            sagaXp[i] = 0;
            sagaPaid[i] = 0;
            sagaPaidLevel[i] = 0;
        }
    }

    void sagaXp(long t, int i, int xp) throws IOException {
        if (xp <= 0) return;
        int s = w.seasonAt(t);
        sagaSeasonOf(i, s);
        int before = Math.min(LEVELS, sagaXp[i] / LEVEL_XP);
        sagaXp[i] += xp;
        int after = Math.min(LEVELS, sagaXp[i] / LEVEL_XP);
        for (int lv = before + 1; lv <= after; lv++) {
            if (lv % 5 == 0) give(t, i, w.sagaFree[s - 1][lv / 5 - 1], "saga", 0, 0);
        }
        if (sagaPaid[i] != 0) paidRewards(t, i, s);
    }

    /** Награды платной дорожки до нынешнего уровня: предмет на чётных, 100 рун на 10, 20, … 60. */
    private void paidRewards(long t, int i, int s) throws IOException {
        int level = Math.min(LEVELS, sagaXp[i] / LEVEL_XP);
        for (int lv = sagaPaidLevel[i] + 1; lv <= level; lv++) {
            if (lv % 2 == 0) give(t, i, w.sagaPaid[s - 1][lv / 2 - 1], "saga", 0, 0);
            if (lv % 10 == 0) ledger(t, i, true, 100, "saga", s);
        }
        sagaPaidLevel[i] = (byte) level;
    }

    void eventItem(long t, int i, int eventId) throws IOException {
        Integer item = w.eventItem.get(eventId);
        if (item == null) return;
        long key = (long) i << 8 | eventId;
        if (!eventGiven.add(key)) return;
        give(t, i, item, "event", 0, 0);
    }

    /** Строки «Саги» сезона: игроки с опытом или платной дорожкой. */
    void sagaRows(int s, boolean cut) throws IOException {
        for (int i = 0; i < e.n; i++) {
            if (sagaSeason[i] != s || (sagaXp[i] == 0 && sagaPaid[i] == 0)) continue;
            e.out.saga.add(s, i + 1, sagaPaid[i] == 1 ? "bought" : sagaPaid[i] == 2 ? "perk" : null,
                    (short) Math.min(LEVELS, sagaXp[i] / LEVEL_XP), sagaXp[i]);
        }
    }

    // ---------------------------------------------------------------- вход: подписка, «Сага», витрина

    void onLogin(long t, int i, Rng r0) throws IOException {
        Rng r = sLogin.at(i + 1, t);
        if (p.movieUser[i] >= 0 && t >= p.linkedAt[i] && t < p.unlinkedAt[i]) perks(t, i, r);
        int s = w.seasonAt(t);
        sagaSeasonOf(i, s);
        if (sagaPaid[i] == 0 && runes[i] - reserved[i] >= SAGA_PRICE && (w.seasonEnd[s - 1] - t > 14L * World.DAY || spender[i])
                && (spender[i] || r.chance(p.payer[i] > 0 ? 0.7 : 0.35))) {
            ledger(t, i, true, -SAGA_PRICE, "saga", s);
            sagaPaid[i] = 1;
            sagaBuys++;
            paidRewards(t, i, s);
        }
        if (spender[i] || r.chance(0.09 + (p.payer[i] > 0 ? 0.1 : 0))) shop(t, i, r);
    }

    private void shop(long t, int i, Rng r) throws IOException {
        int d = w.rotationDay(t);
        if (d < 0 || d >= w.rotItem.length) return;
        int start = r.nextInt(11);
        for (int k = 0; k < 11; k++) {
            int s = (start + k) % 11;
            int item = w.rotItem[d][s];
            if (owns(i, item)) continue;
            int pr = w.rotRunes[d][s], ps = w.rotSilver[d][s];
            if (pr > 0 && runes[i] - reserved[i] >= pr && (spender[i] || r.chance(0.6))) {
                long id = ledger(t, i, true, -pr, "shop", item);
                give(t, i, item, "shop", id, 0);
                shopBuys++;
                return;
            }
            if (ps > 0 && silver[i] >= ps) {
                long id = ledger(t, i, false, -ps, "shop", item);
                give(t, i, item, "shop", id, 0);
                shopBuys++;
                return;
            }
        }
    }

    /** Награды подписчику: набор месяца и «Сага» сезона — только внутри оплаченного интервала подписки Movie. */
    private void perks(long t, int i, Rng r) throws IOException {
        LocalDate d = LocalDate.ofEpochDay(Math.floorDiv(t, World.DAY));
        int mk = d.getYear() * 12 + d.getMonthValue() - 1;
        if (perkMonth[i] != mk) {
            perkMonth[i] = mk;
            perkMonthOk[i] = claim(t, i, "monthly");
        } else if (perkMonthOk[i] == 1 && r.chance(0.04)) {
            claimRow(t, i, "monthly", "already_claimed", null);
        } else if (perkMonthOk[i] == 0 && r.chance(0.25)) {
            perkMonthOk[i] = claim(t, i, "monthly");
        }
        int s = w.seasonAt(t);
        if (perkSeason[i] != s) {
            perkSeason[i] = (byte) s;
            perkSeasonOk[i] = claim(t, i, "saga");
        } else if (perkSeasonOk[i] == 1 && r.chance(0.03)) {
            claimRow(t, i, "saga", "already_claimed", null);
        } else if (perkSeasonOk[i] == 0 && r.chance(0.2)) {
            perkSeasonOk[i] = claim(t, i, "saga");
        }
    }

    private byte claim(long t, int i, String kind) throws IOException {
        GameInputs.MovieUser u = e.in.movieUsers.get(p.movieUser[i]);
        Integer sub = null;
        List<GameInputs.MovieSub> subs = e.in.subsByUser.get(u.id());
        if (subs != null) for (GameInputs.MovieSub s : subs) if (t >= s.startedAt() && t < s.endsAt()) sub = s.id();
        long id = claimRow(t, i, kind, sub == null ? "no_subscription" : "ok", sub);
        if (sub == null) return 0;
        perkOk++;
        if (kind.equals("monthly")) {
            LocalDate d = LocalDate.ofEpochDay(Math.floorDiv(t, World.DAY));
            long lid = ledger(t, i, true, 200, "perk", id);
            Integer item = w.perkItemByMonth.get(d.getYear() * 12 + d.getMonthValue() - 1);
            if (item != null) give(t, i, item, "perk", 0, 0);
            if (lid < 0) throw new IllegalStateException();
        } else {
            int s = w.seasonAt(t);
            sagaSeasonOf(i, s);
            if (sagaPaid[i] == 0) {
                sagaPaid[i] = 2;
                paidRewards(t, i, s);
            }
        }
        return 1;
    }

    private long claimRow(long t, int i, String kind, String result, Integer sub) throws IOException {
        long id = claimSeq++;
        e.out.perks.add(id, i + 1, kind, t, result, sub);
        e.checks.perk(i, t, result, sub);
        return id;
    }

    // ---------------------------------------------------------------- инциденты

    void incidentWitness(int incident, int i) {
        witnesses.computeIfAbsent(incident, k -> new TreeSet<>()).add(i);
    }

    void compensate(long t, int incident) throws IOException {
        World.Incident x = w.incidents.get(incident - 1);
        TreeSet<Integer> set = witnesses.getOrDefault(incident, new TreeSet<>());
        e.checks.compensation(incident, set);
        if (x.compensation() == null) return;
        for (int i : set) ledger(t, i, false, x.compensation(), "compensation", incident);
    }

    // ---------------------------------------------------------------- покупки

    void schedulePurchases() {
        for (int k = 0; k < plan.size(); k++) e.q.push(plan.get(k).created, Engine.PURCHASE, 1, k);
    }

    private int granted(Plans.Purchase x) {
        World.Offer o = w.offers.get(x.offer - 1);
        return o.runes() + o.bonus();
    }

    private Object[] row(Plans.Purchase x, String status, Long refunded) {
        return new Object[]{(long) x.id, String.format("VG-%010d", x.id), x.player, x.offer, x.channel,
                p.countries.get(p.country[x.player - 1]), x.currency, x.amount, x.method, x.key, x.receipt, status, x.created,
                x.completed, refunded};
    }

    void purchase(long t, int k) throws IOException {
        Plans.Purchase x = plan.get(k);
        if (x.status.equals("failed")) {
            e.out.purchases.put(x.id, row(x, "failed", null));
            e.checks.purchase(x, "failed");
            return;
        }
        e.q.push(x.completed, Engine.PURCHASE_DONE, 1, k);
    }

    void purchaseDone(long t, int k) throws IOException {
        Plans.Purchase x = plan.get(k);
        int i = x.player - 1;
        int g = granted(x);
        long lid = ledger(t, i, true, g, "purchase", x.id);
        World.Offer o = w.offers.get(x.offer - 1);
        if (o.itemId() != null) give(t, i, o.itemId(), "bundle", lid, x.status.equals("chargeback") ? x.chargebackAt : 0);
        if (x.doubleGrant) {
            e.q.push(t + 1 + e.rs.stream("play.economy.grant").at(x.id).nextInt(30), Engine.GRANT2, 1, k);
            e.ctx.planted().add("double_grant", x.id);
        }
        if (x.duplicateOf > 0) e.ctx.planted().add("double_charge", x.id);
        if (x.renameId != 0) {
            reserved[i] += RENAME_PRICE;
            e.q.push(renames.get(x.renameId).at(), Engine.RENAME, 1, x.renameId);
        }
        if (p.planted[i] == People.GIFT_FRAUD && p.plantedWith[i] >= 0) {
            int to = p.plantedWith[i];
            long all = runes[i];
            ledger(t, i, true, -all, "gift", to + 1);
            ledger(t, to, true, all, "gift", i + 1);
            e.fair.fraudFlag(t, i);
        }
        if (x.status.equals("chargeback")) {
            e.q.push(x.chargebackAt, Engine.CHARGEBACK, 1, k);
            e.out.purchases.put(x.id, row(x, "chargeback", x.chargebackAt));
            e.checks.purchase(x, "chargeback");
        } else if (x.refundAskAt != 0) {
            e.q.push(x.refundAskAt, Engine.REFUND, 1, k);
        } else {
            e.out.purchases.put(x.id, row(x, "succeeded", null));
            e.checks.purchase(x, "succeeded");
        }
    }

    void secondGrant(long t, int k) throws IOException {
        Plans.Purchase x = plan.get(k);
        ledger(t, x.player - 1, true, granted(x), "purchase", x.id);
    }

    void chargeback(long t, int k) throws IOException {
        Plans.Purchase x = plan.get(k);
        int i = x.player - 1;
        ledger(t, i, true, -granted(x), "chargeback", x.id);
        if (runes[i] < 0) {
            e.ctx.planted().add("chargeback_after_spend", x.id);
            e.checks.negativeAllowed(i);
            e.fair.paymentLock(t, i);
        }
    }

    void refund(long t, int k) throws IOException {
        Plans.Purchase x = plan.get(k);
        int i = x.player - 1;
        int g = granted(x);
        if (runes[i] - reserved[i] >= g) {
            ledger(t, i, true, -g, "refund", x.id);
            e.out.purchases.put(x.id, row(x, "refunded", t));
            e.checks.purchase(x, "refunded");
        } else {
            e.out.purchases.put(x.id, row(x, "succeeded", null));
            e.checks.purchase(x, "succeeded");
        }
    }

    void rename(long t, int id) throws IOException {
        Plans.Rename r = renames.get(id);
        int i = r.player() - 1;
        reserved[i] -= RENAME_PRICE;
        ledger(t, i, true, -RENAME_PRICE, "nickname", id);
    }

    /** Ферма ботов: в конце сессии всё серебро — подарком получателю. */
    void farmGift(long t, int i) throws IOException {
        int to = p.plantedWith[i];
        if (to < 0 || silver[i] <= 0 || t >= p.deleted[to]) return;
        long all = silver[i];
        ledger(t, i, false, -all, "gift", to + 1);
        ledger(t, to, false, all, "gift", i + 1);
    }

    /** Все плановые покупки созданы до «сейчас» − 10 мин; возвраты и оспаривания после «сейчас» сняты планом. */
    void finish() {
    }
}
