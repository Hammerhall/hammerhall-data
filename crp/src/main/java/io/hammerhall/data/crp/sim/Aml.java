package io.hammerhall.data.crp.sim;

import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.crp.people.User;
import io.hammerhall.data.crp.world.Defs;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Правила AML площадки — простые и шумные, как в жизни: крупное пополнение рублями, серия пополнений у порога
 * проверки, депозит с адреса с меткой риска, быстрый вывод после депозита, много контрагентов P2P за сутки, имя
 * реквизитов не совпало с именем проверки, общий адрес вывода у разных учёток, всплеск объёма. Большая часть —
 * «отклонено»; заложенное ловится не всегда.
 */
final class Aml {
    record Alert(long at, String rule, String entity, long entityId, long userId, String decision, Long decidedAt) {
    }

    private final Exchange x;
    private final TableSink sink;
    private final List<Alert> alerts = new ArrayList<>();
    private final Map<Long, Set<Long>> targetUsers = new HashMap<>();
    private final Map<Long, long[]> nearThreshold = new HashMap<>();
    private final Map<Long, Set<Long>> counterparts = new HashMap<>();
    private final Set<Long> mismatchFlagged = new HashSet<>();
    private LocalDate cpDay;

    Aml(Exchange x, TableSink sink) {
        this.x = x;
        this.sink = sink;
    }

    void add(long at, String rule, String entity, long entityId, int user, Rng r, String forced, long forcedAt) {
        String decision;
        long decided;
        if (forced != null) {
            decision = forced;
            decided = forcedAt;
        } else {
            double u = r.nextDouble();
            decision = u < 0.74 ? "dismissed" : u < 0.97 ? "escalated" : "dismissed";
            decided = at + 1_800 + (long) r.exponential(26 * 3_600);
        }
        if (decided >= x.now) {
            decision = "pending";
            alerts.add(new Alert(at, rule, entity, entityId, x.users.get(user).id, decision, null));
        } else {
            alerts.add(new Alert(at, rule, entity, entityId, x.users.get(user).id, decision, decided));
        }
    }

    void deposit(Chain.Dep d) {
        String risk = x.chain.riskOf(d.from);
        if (risk == null) return;
        User u = x.users.get(d.user);
        Rng r = x.stream("aml.deposit").at(d.id);
        if (u.has("fast_in_out")) {
            add(d.creditedAt + 60, "risky_address", "deposit", d.id, d.user, r, "escalated", d.creditedAt + 6 * 3_600);
        } else {
            add(d.creditedAt + 60, "risky_address", "deposit", d.id, d.user, r, null, 0);
        }
    }

    void withdrawal(Chain.Wd w) {
        Set<Long> s = targetUsers.computeIfAbsent(w.to, k -> new HashSet<>());
        long uid = x.users.get(w.user).id;
        if (s.add(uid) && s.size() >= 3) {
            Rng r = x.stream("aml.withdrawal").at(w.id);
            if (r.chance(0.6)) add(w.sent + 120, "shared_withdrawal_address", "withdrawal", w.id, w.user, r, null, 0);
        }
    }

    void p2p(P2p.Deal d) {
        LocalDate day = Defs.mskDate(d.created);
        if (!day.equals(cpDay)) {
            counterparts.clear();
            cpDay = day;
        }
        User taker = x.users.get(d.taker);
        if (taker.kind == User.Kind.PERSON) {
            Set<Long> s = counterparts.computeIfAbsent((long) d.taker, k -> new HashSet<>());
            if (s.add((long) d.merchant) && s.size() == 8) {
                Rng r = x.stream("aml.p2p").at(d.id);
                add(d.created + 300, "p2p_many_counterparties", "user", taker.id, d.taker, r, null, 0);
            }
        }
        // имя реквизитов продавца ≠ имени его проверки
        User seller = x.users.get(d.seller);
        long sd = d.sellerDetail;
        if (seller.kind == User.Kind.MERCHANT && !mismatchFlagged.contains(sd)) {
            for (User.Detail det : seller.details) {
                if (det.id == sd && !det.holder.equals(seller.holder())) {
                    mismatchFlagged.add(sd);
                    Rng r = x.stream("aml.mismatch").at(sd);
                    if (r.chance(0.35)) add(d.created + 900, "name_mismatch", "p2p_order", d.id, d.seller, r, null, 0);
                }
            }
        }
    }

    void fiat(Fiat.Ft f) {
        if (!f.deposit || !f.status.equals("completed")) return;
        Rng r = x.stream("aml.fiat").at(f.id);
        if (f.amount >= Defs.FIAT_REVIEW_KOP) add(f.completedAt + 60, "large_fiat_deposit", "fiat_transfer", f.id, f.user, r, null, 0);
        if (f.amount >= Defs.FIAT_REVIEW_KOP * 85 / 100 && f.amount < Defs.FIAT_REVIEW_KOP) {
            long[] s = nearThreshold.computeIfAbsent((long) f.user, k -> new long[4]);
            // s[0..2] — моменты трёх последних, s[3] — последнее срабатывание
            s[0] = s[1];
            s[1] = s[2];
            s[2] = f.completedAt;
            if (s[0] > 0 && s[2] - s[0] <= 7 * 86_400L && f.completedAt - s[3] > 7 * 86_400L && r.chance(0.7)) {
                s[3] = f.completedAt;
                add(f.completedAt + 600, "near_threshold_series", "user", x.users.get(f.user).id, f.user, r, null, 0);
            }
        }
    }

    /** Заложенное: сделки кольца — «согласованная торговля»; всплеск объёма. */
    void trade(String rule, long tradeOrUserId, String entity, int user, long at) {
        Rng r = x.stream("aml.trade").at(tradeOrUserId);
        add(at, rule, entity, tradeOrUserId, user, r, null, 0);
    }

    void forced(long at, String rule, String entity, long id, int user, String decision, long decidedAt) {
        add(at, rule, entity, id, user, null, decision, decidedAt);
    }

    void dayEnd(LocalDate d) {
    }

    void finish() throws IOException {
        alerts.sort(Comparator.comparingLong(Alert::at).thenComparing(Alert::rule).thenComparingLong(Alert::entityId));
        long id = 1;
        for (Alert a : alerts) {
            if (a.at() >= x.now) continue;
            sink.add(id++, a.rule(), a.entity(), a.entityId(), a.userId(), a.at(), a.decision(), a.decidedAt());
        }
    }
}
