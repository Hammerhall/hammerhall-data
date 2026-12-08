package io.hammerhall.data.crp.check;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Движения денег вне торгов для повтора — из таблиц P2P, выводов, депозитов и рублей: строки читаются по id (по
 * моменту создания), их события встают в общую очередь повтора. Заодно — правила E8 (комиссия вывода по дате, новый
 * адрес — через 24 ч, дневной лимит по ступени) и E9 (эскроу, 15 минут, ровно одно из «выпущен» и «возвращён»,
 * сумма = кол-во × цена, монета — USDT, BTC или ETH, валюта — рубли, доллары или евро, предел сделки по рублёвому
 * эквиваленту), E7 у покупок P2P (по рублёвому эквиваленту), комиссия и партии вывода рублей.
 */
final class Money {
    private final Replay r;
    private final Ref ref;
    private final Violations v;
    private final Reader p2p, wd, dep, fiat;
    private final int usdt, btc, eth, rub;
    private final Map<Integer, long[]> dayOut = new HashMap<>();
    private final Set<String> usedTargets = new HashSet<>();

    Money(Replay r, Path dir, Ref ref) throws IOException {
        this.r = r;
        this.ref = ref;
        this.v = r.violations();
        usdt = ref.asset.get("USDT");
        btc = ref.asset.get("BTC");
        eth = ref.asset.get("ETH");
        rub = ref.asset.get("RUB");
        p2p = new Reader(dir, "p2p_orders", "created_at") {
            @Override
            void row(Tsv t) {
                p2pRow(t);
            }
        };
        wd = new Reader(dir, "withdrawals", "requested_at") {
            @Override
            void row(Tsv t) {
                wdRow(t);
            }
        };
        dep = new Reader(dir, "deposits", "seen_at") {
            @Override
            void row(Tsv t) {
                depRow(t);
            }
        };
        fiat = new Reader(dir, "fiat_transfers", "created_at") {
            @Override
            void row(Tsv t) {
                fiatRow(t);
            }
        };
    }

    /** Таблица по id: следующая строка заглянута; её события — в очередь, когда момент создания ≤ кандидата. */
    abstract static class Reader {
        final Tsv t;
        final int at;
        boolean has;
        PriorityQueue<Replay.E> pq;

        Reader(Path dir, String table, String createdCol) throws IOException {
            t = new Tsv(dir, table);
            at = t.col(createdCol);
            has = t.next();
        }

        void pull(long candMs, PriorityQueue<Replay.E> q) throws IOException {
            pq = q;
            while (has && t.l(at) * 1000 <= candMs) {
                row(t);
                has = t.next();
            }
        }

        abstract void row(Tsv t);
    }

    void pull(long candMs, PriorityQueue<Replay.E> pq) throws IOException {
        // пока кандидат не стабилен: новые события могут быть раньше
        for (Reader rd : new Reader[]{p2p, wd, dep, fiat}) rd.pull(candMs, pq);
    }

    private void at(PriorityQueue<Replay.E> pq, long sec, int rank, long id, Runnable body) {
        pq.add(new Replay.E(sec * 1000, 1, rank, id) {
            @Override
            void run() {
                body.run();
            }
        });
    }

    // ---------------------------------------------------------------- P2P (E9)

    private void p2pRow(Tsv t) {
        long id = t.l(t.col("id"));
        int merchant = (int) t.l(t.col("merchant_id")) - 1, taker = (int) t.l(t.col("taker_id")) - 1;
        boolean takerBuys = t.s(t.col("taker_side")).equals("buy");
        int buyer = takerBuys ? taker : merchant, seller = takerBuys ? merchant : taker;
        long qty = t.u(t.col("qty"), 8, 0), price = t.u(t.col("price"), 2, 0), sum = t.u(t.col("amount"), 2, 0);
        long amount = t.u(t.col("amount_rub"), 2, 0);
        String fiat = t.s(t.col("fiat"));
        long created = t.l(t.col("created_at"));
        long paid = t.lOr(t.col("paid_at"), -1), released = t.lOr(t.col("released_at"), -1), cancelled = t.lOr(t.col("cancelled_at"), -1);
        String status = t.s(t.col("status")), cancelReason = t.s(t.col("cancel_reason")), dres = t.s(t.col("dispute_result"));
        long dopen = t.lOr(t.col("dispute_opened_at"), -1);
        String ex = "сделка P2P " + id;
        int a = ref.asset.get(t.s(t.col("asset")));
        long u8 = ref.unit(a);
        if (Ref.mulDivHalfUp(qty, price, u8) != sum) v.add("P2P: сумма ≠ кол-во × цена (до копейки или цента)", ex);
        if (!fiat.equals("RUB") && !fiat.equals("USD") && !fiat.equals("EUR")) v.add("P2P: валюта оплаты не рубли, доллары или евро", ex);
        if (fiat.equals("RUB") && amount != sum) v.add("P2P: у рублей рублёвый эквивалент ≠ сумме", ex);
        long maxKop = ref.rule("all", "p2p_order_max_rub", Ref.mskDate(t.l(t.col("created_at")))) / 100;
        if (maxKop >= 0 && amount > maxKop) v.add("P2P: сделка больше предела (p2p_order_max_rub)", ex);
        long payMin = ref.rule("all", "p2p_pay_minutes", Ref.mskDate(created)) / 10_000;
        if (paid >= 0 && paid - created > payMin * 60) v.add("P2P: оплата позже срока (E9)", ex);
        if (status.equals("released") == (released < 0) || status.equals("cancelled") == (cancelled < 0)
                || (released >= 0 && cancelled >= 0)) {
            v.add("P2P: эскроу — не ровно одно из «выпущен» и «возвращён»", ex);
        }
        if (released >= 0 && paid < 0 && !dres.equals("released")) v.add("P2P: выпуск без оплаты", ex);
        if (cancelReason.equals("payment_timeout") && (paid >= 0 || cancelled != created + payMin * 60)) v.add("P2P: тайм-аут не по сроку", ex);
        if (cancelReason.equals("dispute_refund") && !dres.equals("refunded")) v.add("P2P: возврат по спору без решения", ex);
        if (!dres.isEmpty() && dopen < 0) v.add("P2P: решение спора без спора", ex);
        LocalDate d = Ref.mskDate(created);
        long limit = r.yearLimitKop(d);
        int y = limit >= 0 ? r.yearIdx(d) : -1;
        at(p2p.pq, created, Replay.P2P_CREATE, id, () -> {
            if (y >= 0) {
                if (r.testRequired(buyer, created) && (ref.testAt[buyer] == 0 || ref.testAt[buyer] > created)) {
                    v.add("P2P: покупка без теста (E7)", ex);
                }
                if (!r.qualified(buyer, d) && r.used(buyer, y) + amount > limit) v.add("P2P: покупка сверх лимита (E7)", ex);
                r.reserve(buyer, y, amount);
            }
            r.lock(seller, a, qty, ex);
        });
        if (released >= 0 && released < r.now()) {
            at(p2p.pq, released, Replay.P2P_SETTLE, id, () -> {
                r.unlock(seller, a, qty, ex);
                r.change(seller, a, -qty, ex);
                r.change(buyer, a, qty, ex);
                if (y >= 0) {
                    r.realize(buyer, y, amount);
                    r.unreserve(buyer, y, amount);
                }
            });
        } else if (cancelled >= 0 && cancelled < r.now()) {
            at(p2p.pq, cancelled, Replay.P2P_SETTLE, id, () -> {
                r.unlock(seller, a, qty, ex);
                if (y >= 0) r.unreserve(buyer, y, amount);
            });
        }
        if (a != usdt && a != btc && a != eth) v.add("P2P: монета не USDT, BTC или ETH", ex);
    }

    // ---------------------------------------------------------------- выводы (E8)

    private void wdRow(Tsv t) {
        long id = t.l(t.col("id"));
        int u = (int) t.l(t.col("user_id")) - 1;
        int a = ref.asset.get(t.s(t.col("asset")));
        int sc = ref.scale[a];
        long amount = t.u(t.col("amount"), sc, 0), fee = t.u(t.col("fee"), sc, 0);
        long req = t.l(t.col("requested_at"));
        long decided = t.lOr(t.col("decided_at"), -1), sent = t.lOr(t.col("sent_at"), -1);
        String status = t.s(t.col("status")), reason = t.s(t.col("reason"));
        long to = t.l(t.col("to_address_id"));
        String ex = "вывод " + id;
        long[] wf = ref.withdrawFee(a, req);
        if (wf == null || wf[1] != fee) v.add("вывод: комиссия не по дате (E8)", ex);
        if (wf != null && amount < wf[2]) v.add("вывод: меньше минимума", ex);
        boolean fresh = !reason.equals("limit_day") && usedTargets.add((u + 1) + "|" + to);
        long hold = ref.rule("all", "new_address_hold_hours", Ref.mskDate(req)) / 10_000;
        if (fresh && sent >= 0 && sent < req + hold * 3_600) v.add("вывод на новый адрес раньше 24 ч (E8)", ex);
        long need = amount + fee;
        at(wd.pq, req, Replay.WD_REQUEST, id, () -> {
            r.lock(u, a, need, ex);
            // дневной лимит по ступени (заявки суток, кроме отклонённых по лимиту)
            int day = (int) Ref.mskDate(req).toEpochDay();
            long[] dv = dayOut.computeIfAbsent(u, k -> new long[2]);
            if (dv[0] != day) {
                dv[0] = day;
                dv[1] = 0;
            }
            long kop = ref.kop(a, amount, ref.point(req));
            boolean l2 = ref.l2At[u] > 0 && ref.l2At[u] <= req;
            long lim = ref.rule(l2 ? "l2" : "l1", "withdraw_day_rub", Ref.mskDate(req)) / 100;
            boolean over = dv[1] + kop > lim;
            if (over != reason.equals("limit_day")) v.add("вывод: дневной лимит не по правилу", ex);
            if (!over) dv[1] += kop;
        });
        if (sent >= 0 && sent < r.now()) {
            at(wd.pq, sent, Replay.WD_FINAL, id, () -> {
                r.unlock(u, a, need, ex);
                r.change(u, a, -need, ex);
            });
        } else if ((status.equals("rejected") || status.equals("cancelled")) && decided >= 0) {
            at(wd.pq, decided, Replay.WD_FINAL, id, () -> r.unlock(u, a, need, ex));
        }
    }

    // ---------------------------------------------------------------- депозиты

    private void depRow(Tsv t) {
        long id = t.l(t.col("id"));
        int u = (int) t.l(t.col("user_id")) - 1;
        int a = ref.asset.get(t.s(t.col("asset")));
        long amount = t.u(t.col("amount"), ref.scale[a], 0);
        long credited = t.lOr(t.col("credited_at"), -1);
        if (credited >= 0) at(dep.pq, credited, Replay.DEP_CREDIT, id, () -> r.change(u, a, amount, "депозит " + id));
    }

    // ---------------------------------------------------------------- рубли

    private void fiatRow(Tsv t) {
        long id = t.l(t.col("id"));
        int u = (int) t.l(t.col("user_id")) - 1;
        boolean deposit = t.s(t.col("direction")).equals("deposit");
        long amount = t.u(t.col("amount"), 2, 0), fee = t.u(t.col("fee"), 2, 0);
        long created = t.l(t.col("created_at")), done = t.lOr(t.col("completed_at"), -1);
        String status = t.s(t.col("status"));
        String ex = "рубли " + id;
        LocalDate d = Ref.mskDate(created);
        if (ref.rule("all", "fiat_rubles", d) != 10_000) v.add("рубли напрямую до лицензии", ex);
        if (deposit) {
            if (fee != 0) v.add("рубли: комиссия у пополнения", ex);
            if (status.equals("completed")) at(fiat.pq, done, Replay.FIAT_DEP, id, () -> r.change(u, rub, amount - fee, ex));
            return;
        }
        long pct4 = ref.rule("all", "fiat_withdraw_fee_pct", d), min = ref.rule("all", "fiat_withdraw_min_fee_rub", d) / 100;
        long want = Math.max(min, Math.ceilDiv(amount * pct4, 1_000_000L));
        if (want != fee) v.add("рубли: комиссия вывода не по правилу", ex);
        if (done >= 0) {
            long within = done - Ref.mskMidnight(Ref.mskDate(done));
            if (done % 1_800 != 0 || within < 9 * 3_600 || within > 21 * 3_600) v.add("рубли: вывод не партией 09–21 по Москве", ex);
        }
        at(fiat.pq, created, Replay.FIAT_WD_REQUEST, id, () -> r.lock(u, rub, amount + fee, ex));
        if (status.equals("completed") && done >= 0) {
            at(fiat.pq, done, Replay.FIAT_WD_FINAL, id, () -> {
                r.unlock(u, rub, amount + fee, ex);
                r.change(u, rub, -(amount + fee), ex);
            });
        } else if (status.equals("rejected") && done >= 0) {
            at(fiat.pq, done, Replay.FIAT_WD_FINAL, id, () -> r.unlock(u, rub, amount + fee, ex));
        }
    }

    void finish(Violations v2) throws IOException {
        for (Reader rd : new Reader[]{p2p, wd, dep, fiat}) {
            if (rd.has) v2.add("строки после «сейчас»: " + "таблица движений", "");
            rd.t.close();
        }
    }
}
