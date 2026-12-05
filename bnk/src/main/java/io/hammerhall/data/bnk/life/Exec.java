package io.hammerhall.data.bnk.life;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Исполнение плана одного клиента по времени. Решение «хватает ли денег» — по собственному остатку ({@code own}: без
 * входящих от наших клиентов), остаток в проводках — полный ({@code book}). Проход 1 пишет только {@link Incoming};
 * проход 2 вливает входящие и пишет строки. Id операций, переводов и проводок — счётчики {@link Ids}, общие на проход.
 */
public final class Exec {
    /** Счётчики id одного прохода (проход 2 выдаёт те же, что проход 1). */
    static final class Ids {
        long op = 1;
        long transfer = 1;
        long entry = 1;
        final Map<String, Long> extra = new java.util.TreeMap<>();

        long next(String table) {
            long id = extra.getOrDefault(table, 1L);
            extra.put(table, id + 1);
            return id;
        }
    }

    /** Что видит динамическое событие. */
    public final class View {
        /** Момент исполнения. */
        public long at() {
            return now;
        }

        /** Собственный остаток счёта (без входящих от наших клиентов) — по нему решают все поведения. */
        public long balance(Plan.Acc a) {
            return own[a.idx()];
        }

        /**
         * Полный остаток (со входящими). Разный в проходах 1 и 2 — только для перевода <b>вовне</b> набора (вывод
         * при закрытии счёта, дроппер), иначе проходы разойдутся.
         */
        public long book(Plan.Acc a) {
            return book[a.idx()];
        }

        /** Id перевода-события {@code token} (исполненного или отклонённого); {@code null} — ещё не исполнен. */
        public Long transferId(int token) {
            return transferIdOf.get(token);
        }

        /** Id перевода, исполненного событием {@code token}; {@code null} — не прошёл или ещё не исполнен. */
        public Long completedTransferId(int token) {
            return transferOf.get(token);
        }

        /** Одобрена ли операция-событие {@code token} (покупка, перевод). */
        public boolean approved(int token) {
            return opOf.containsKey(token) || transferOf.containsKey(token);
        }

        public ClientLife life() {
            return life;
        }

        /** Следующий id строки таблицы поведения (одинаковый в проходах 1 и 2). */
        public long nextId(String table) {
            return ids.next(table);
        }

        /** Строка таблицы поведения: пишется только в проходе 2. */
        public void row(String table, Object... values) throws IOException {
            if (pass2) rows.extra(table, values);
        }

        /** Это проход записи (2). Решения от него зависеть не должны — только вывод. */
        public boolean writing() {
            return pass2;
        }

        /** Одобренные покупки по счёту в {@code [from, to)} (точка, сумма в валюте счёта, момент), без возвратов. */
        public java.util.List<Purchase> purchases(Plan.Acc a, long from, long to) {
            java.util.List<Purchase> out = new java.util.ArrayList<>();
            for (Purchase p : purchases) if (p.accIdx() == a.idx() && p.at() >= from && p.at() < to) out.add(p);
            return out;
        }
    }

    /** Одобренная покупка — для кешбэка и выписок (шаг 2). */
    public record Purchase(int accIdx, long merchantId, long amount, long at, long opId) {
    }

    private final ClientLife life;
    private final Plan plan;
    private final Rows rows;
    private final Ids ids;
    private final Incoming incoming;
    private final boolean pass2;
    private final Directory dir;
    private final World world;
    private final Bank bank;
    private final long start;
    private final long end;
    private final long[] own;
    private final long[] book;
    private final Map<Integer, Long> opOf = new HashMap<>();
    private final Map<Integer, Long> transferOf = new HashMap<>();
    private final Map<Integer, Long> transferIdOf = new HashMap<>();
    private final Map<Integer, Ev> approvedEv = new HashMap<>();
    private final Map<Integer, Long> refunded = new HashMap<>();
    private final java.util.List<Purchase> purchases = new java.util.ArrayList<>();
    /** СБП людям за месяц (yyyymm → сумма) — для комиссии сверх 100 тыс. ₽. */
    private final Map<Integer, Long> sbpMonth = new HashMap<>();
    private long now;
    private final View view = new View();
    long declinedOps;
    long declinedTransfers;

    Exec(ClientLife life, Plan plan, Rows rows, Ids ids, Incoming incoming, boolean pass2, Directory dir) {
        this.life = life;
        this.plan = plan;
        this.rows = rows;
        this.ids = ids;
        this.incoming = incoming;
        this.pass2 = pass2;
        this.dir = dir;
        this.world = life.world;
        this.bank = life.bank;
        Period p = life.period();
        this.start = p.startEpoch();
        this.end = p.nowEpoch();
        this.own = new long[plan.accounts.size()];
        this.book = new long[plan.accounts.size()];
    }

    void run() throws IOException {
        PriorityQueue<Ev> q = new PriorityQueue<>((a, b) -> a.at != b.at ? Long.compare(a.at, b.at) : Integer.compare(a.seq, b.seq));
        q.addAll(plan.events);
        plan.live = q::add;
        int[] in = new int[0];
        if (pass2 && !plan.accounts.isEmpty()) {
            long first = plan.accounts.getFirst().id();
            long last = plan.accounts.getLast().id();
            in = incoming.forAccounts(first, last + 1);
        }
        int k = 0;
        while (!q.isEmpty() || k < in.length) {
            if (k < in.length && (q.isEmpty() || incoming.at(in[k]) <= q.peek().at)) {
                applyIncoming(in[k++]);
                continue;
            }
            Ev e = q.poll();
            if (e.at < start || e.at >= end) continue;
            now = e.at;
            execute(e);
        }
        plan.live = null;
    }

    private void applyIncoming(int i) throws IOException {
        long accountId = incoming.account(i);
        int idx = (int) (accountId - plan.accounts.getFirst().id());
        long amt = incoming.amount(i);
        book[idx] += amt;
        rows.entry(ids.entry++, accountId, incoming.at(i), amt, book[idx], "transfer_in", null, incoming.transfer(i));
    }

    private void execute(Ev e) throws IOException {
        switch (e.type) {
            case Ev.PURCHASE, Ev.CASH -> cardDebit(e);
            case Ev.DECLINED -> {
                long id = ids.op++;
                rows.op(id, e.card.id(), e.acc.id(), e.merchantId, "purchase", "declined", e.reason, e.amount,
                        e.acc.currency(), e.origAmount, e.origCurrency, e.at, e.reference, null);
                declinedOps++;
            }
            case Ev.REFUND, Ev.REVERSAL -> cardCredit(e);
            case Ev.TRANSFER -> transfer(e);
            case Ev.SELF -> self(e);
            case Ev.INCOME -> income(e);
            case Ev.C2B -> c2b(e);
            case Ev.OPENING -> {
                own[e.acc.idx()] += e.amount;
                book[e.acc.idx()] += e.amount;
                rows.entry(ids.entry++, e.acc.id(), e.at, e.amount, book[e.acc.idx()], "opening", null, null);
            }
            case Ev.CLOSING -> {
                // закрытие счёта: весь полный остаток (со входящими) выдаётся — проводка без перевода, проходы не расходятся
                long amt = book[e.acc.idx()];
                if (amt > 0) {
                    own[e.acc.idx()] -= Math.min(own[e.acc.idx()], amt);
                    book[e.acc.idx()] = 0;
                    rows.entry(ids.entry++, e.acc.id(), e.at, -amt, 0, "closing", null, null);
                }
            }
            case Ev.DYNAMIC -> dynamic(e);
            case Ev.CHARGE -> charge(e);
            default -> throw new IllegalStateException("вид события " + e.type);
        }
    }

    /** Момент запроса перевода: раньше исполнения, если его держал антифрод. */
    private static long created(Ev e) {
        return e.requestedAt != 0 ? e.requestedAt : e.at;
    }

    /**
     * Динамическое событие: его дети с моментом не позже текущего исполняются сразу, по порядку создания (между ними
     * ничего не вклинится — например, пополнение и платёж); дети с будущим моментом — в общую очередь.
     */
    private void dynamic(Ev e) throws IOException {
        java.util.List<Ev> born = new java.util.ArrayList<>();
        java.util.function.Consumer<Ev> outer = plan.live;
        plan.live = born::add;
        try {
            e.fn.run(view, plan);
        } finally {
            plan.live = outer;
        }
        for (Ev b : born) {
            if (b.at <= now) {
                if (b.at >= start && b.at < end) execute(b);
            } else {
                outer.accept(b);
            }
        }
    }

    /** Хватает ли собственных денег (с кредитным лимитом счёта). */
    private boolean covers(Plan.Acc a, long amount) {
        return own[a.idx()] + a.limit() >= amount;
    }

    private void cardDebit(Ev e) throws IOException {
        String kind = e.type == Ev.CASH ? "cash" : "purchase";
        LocalDate day = life.day(e.at);
        long id = ids.op++;
        String reason = null;
        if (e.card.blockedAt() != null && e.at >= e.card.blockedAt()) reason = "card_blocked";
        else if (day.isAfter(e.card.expires())) reason = "card_expired";
        else if (!covers(e.acc, e.amount)) reason = "insufficient_funds";
        if (reason != null) {
            rows.op(id, e.card.id(), e.acc.id(), e.merchantId, kind, "declined", reason, e.amount, e.acc.currency(),
                    e.origAmount, e.origCurrency, e.at, e.reference, null);
            declinedOps++;
            return;
        }
        own[e.acc.idx()] -= e.amount;
        book[e.acc.idx()] -= e.amount;
        rows.op(id, e.card.id(), e.acc.id(), e.merchantId, kind, "approved", null, e.amount, e.acc.currency(),
                e.origAmount, e.origCurrency, e.at, e.reference, null);
        rows.entry(ids.entry++, e.acc.id(), e.at, -e.amount, book[e.acc.idx()], kind, id, null);
        opOf.put(e.token, id);
        approvedEv.put(e.token, e);
        if (e.type == Ev.PURCHASE) purchases.add(new Purchase(e.acc.idx(), e.merchantId, e.amount, e.at, id));
    }

    private void cardCredit(Ev e) throws IOException {
        Long parentId = opOf.get(e.parent);
        Ev parent = approvedEv.get(e.parent);
        if (parentId == null || parent == null) return; // покупка не прошла — возвращать нечего
        long done = refunded.getOrDefault(e.parent, 0L);
        long amt = e.type == Ev.REVERSAL ? parent.amount - done : Math.min(e.amount, parent.amount - done);
        if (amt <= 0) return;
        refunded.put(e.parent, done + amt);
        String kind = e.type == Ev.REVERSAL ? "reversal" : "refund";
        long orig = parent.origCurrency == null ? 0 : Math.round((double) parent.origAmount * amt / parent.amount);
        long id = ids.op++;
        own[parent.acc.idx()] += amt;
        book[parent.acc.idx()] += amt;
        rows.op(id, parent.card.id(), parent.acc.id(), parent.merchantId, kind, "approved", null, amt,
                parent.acc.currency(), orig, parent.origCurrency, e.at, e.reference != null ? e.reference : parent.reference,
                parentId);
        rows.entry(ids.entry++, parent.acc.id(), e.at, amt, book[parent.acc.idx()], kind, id, null);
        opOf.put(e.token, id);
    }

    private long sbpFee(Ev e) {
        if (!bank.home() || !"sbp".equals(e.rail) || !"p2p".equals(e.kind)) return 0;
        LocalDate d = Period.localDate(e.at, life.period().businessZone());
        int ym = d.getYear() * 100 + d.getMonthValue();
        long before = sbpMonth.getOrDefault(ym, 0L);
        long limit = 100_000_00L;
        long over = Math.max(0, before + e.amount - Math.max(limit, before));
        if (before >= limit) over = e.amount;
        long fee = Math.min(1_500_00L, Math.round(over * 0.005));
        return fee;
    }

    private void transfer(Ev e) throws IOException {
        long id = ids.transfer++;
        LocalDate day = life.day(e.at);
        Long recipientAccount = null;
        String extBank = e.extBank;
        String extName = e.extName;
        Long recipientAmount = null;
        String recipientCurrency = null;
        long fee = e.refused ? 0 : sbpFee(e);
        boolean internal = false;
        transferIdOf.put(e.token, id);
        if (e.peer >= 0) {
            Client peer = dir.client(e.peer);
            if (dir.receives(e.peer, day)) {
                recipientAccount = dir.mainAccount[e.peer];
                internal = true;
                String cur = dir.mainCurrency[e.peer];
                if (!cur.equals(e.acc.currency())) {
                    recipientCurrency = cur;
                    recipientAmount = world.convert(e.amount, e.acc.currency(), cur, day);
                }
            } else {
                extBank = world.bank(peer.bankId).name();
                extName = peer.firstName + " " + peer.lastName.charAt(0) + ".";
            }
        }
        if (e.refused || !covers(e.acc, e.amount + fee)) {
            rows.transfer(id, e.kind, e.rail, e.acc.id(), recipientAccount, null, null, extBank, extName, e.amount,
                    e.acc.currency(), recipientAmount, recipientCurrency, 0, "declined", created(e), null, e.reference);
            declinedTransfers++;
            return;
        }
        own[e.acc.idx()] -= e.amount + fee;
        book[e.acc.idx()] -= e.amount;
        if ("sbp".equals(e.rail) && "p2p".equals(e.kind) && bank.home()) {
            LocalDate d = Period.localDate(e.at, life.period().businessZone());
            sbpMonth.merge(d.getYear() * 100 + d.getMonthValue(), e.amount, Long::sum);
        }
        rows.transfer(id, e.kind, e.rail, e.acc.id(), recipientAccount, null, null, extBank, extName, e.amount,
                e.acc.currency(), recipientAmount, recipientCurrency, fee, "completed", created(e), e.at, e.reference);
        rows.entry(ids.entry++, e.acc.id(), e.at, -e.amount, book[e.acc.idx()], "transfer_out", null, id);
        if (fee > 0) {
            book[e.acc.idx()] -= fee;
            rows.entry(ids.entry++, e.acc.id(), e.at, -fee, book[e.acc.idx()], "fee", null, id);
        }
        transferOf.put(e.token, id);
        if (internal && !pass2) incoming.add(recipientAccount, e.at, recipientAmount != null ? recipientAmount : e.amount, id);
    }

    private void self(Ev e) throws IOException {
        long id = ids.transfer++;
        transferIdOf.put(e.token, id);
        if (!covers(e.acc, e.amount + e.fee)) {
            rows.transfer(id, e.kind, e.rail, e.acc.id(), e.acc2.id(), null, null, null, null, e.amount, e.acc.currency(),
                    null, null, 0, "declined", created(e), null, e.reference);
            declinedTransfers++;
            return;
        }
        Long ra = null;
        String rc = null;
        long credit = e.amount;
        if (!e.acc.currency().equals(e.acc2.currency())) {
            rc = e.acc2.currency();
            credit = world.convert(e.amount, e.acc.currency(), rc, life.day(e.at));
            ra = credit;
        }
        own[e.acc.idx()] -= e.amount + e.fee;
        book[e.acc.idx()] -= e.amount;
        own[e.acc2.idx()] += credit;
        book[e.acc2.idx()] += credit;
        rows.transfer(id, e.kind, e.rail, e.acc.id(), e.acc2.id(), null, null, null, null, e.amount, e.acc.currency(),
                ra, rc, e.fee, "completed", created(e), e.at, e.reference);
        String out = switch (e.kind) {
            case "loan_disbursement" -> "loan";
            case "card_repayment", "loan_payment" -> "repayment";
            default -> "transfer_out";
        };
        String in = switch (e.kind) {
            case "loan_disbursement" -> "loan";
            case "card_repayment", "loan_payment" -> "repayment";
            default -> "transfer_in";
        };
        rows.entry(ids.entry++, e.acc.id(), e.at, -e.amount, book[e.acc.idx()], out, null, id);
        if (e.fee > 0) {
            book[e.acc.idx()] -= e.fee;
            rows.entry(ids.entry++, e.acc.id(), e.at, -e.fee, book[e.acc.idx()], "fee", null, id);
        }
        rows.entry(ids.entry++, e.acc2.id(), e.at, credit, book[e.acc2.idx()], in, null, id);
        transferOf.put(e.token, id);
    }

    /** Списание банком (проценты): без проверки остатка, получателя в наборе нет. */
    private void charge(Ev e) throws IOException {
        long id = ids.transfer++;
        own[e.acc.idx()] -= e.amount;
        book[e.acc.idx()] -= e.amount;
        rows.transfer(id, e.kind, e.rail, e.acc.id(), null, null, null, null, null, e.amount, e.acc.currency(), null,
                null, 0, "completed", created(e), e.at, e.reference);
        rows.entry(ids.entry++, e.acc.id(), e.at, -e.amount, book[e.acc.idx()], "interest".equals(e.kind) ? "interest" : "fee",
                null, id);
        transferOf.put(e.token, id);
    }

    private void income(Ev e) throws IOException {
        long id = ids.transfer++;
        transferIdOf.put(e.token, id);
        own[e.acc.idx()] += e.amount;
        book[e.acc.idx()] += e.amount;
        rows.transfer(id, e.kind, e.rail, null, e.acc.id(), e.orgId == 0 ? null : e.orgId,
                e.merchantId == 0 ? null : e.merchantId, e.extBank, e.extName, e.amount, e.acc.currency(), null, null, 0,
                "completed", created(e), e.at, e.reference);
        String entryKind = switch (e.kind) {
            case "interest" -> "interest";
            case "refund" -> "refund";
            case "cashback" -> "cashback";
            case "loan_disbursement" -> "loan";
            default -> "income";
        };
        rows.entry(ids.entry++, e.acc.id(), e.at, e.amount, book[e.acc.idx()], entryKind, null, id);
        transferOf.put(e.token, id);
    }

    private void c2b(Ev e) throws IOException {
        long id = ids.transfer++;
        transferIdOf.put(e.token, id);
        if (e.refused || !covers(e.acc, e.amount)) {
            rows.transfer(id, "c2b", "sbp", e.acc.id(), null, null, e.merchantId, null, null, e.amount, e.acc.currency(),
                    null, null, 0, "declined", created(e), null, e.reference);
            declinedTransfers++;
            return;
        }
        own[e.acc.idx()] -= e.amount;
        book[e.acc.idx()] -= e.amount;
        rows.transfer(id, "c2b", "sbp", e.acc.id(), null, null, e.merchantId, null, null, e.amount, e.acc.currency(),
                null, null, 0, "completed", created(e), e.at, e.reference);
        rows.entry(ids.entry++, e.acc.id(), e.at, -e.amount, book[e.acc.idx()], "transfer_out", null, id);
        transferOf.put(e.token, id);
    }

    /** Приёмник строк прохода: в проходе 1 — пустой. */
    interface Rows {
        void op(long id, long cardId, long accountId, long merchantId, String kind, String status, String reason,
                long amount, String currency, long origAmount, String origCurrency, long at, String reference,
                Long parentId) throws IOException;

        void transfer(long id, String kind, String rail, Long sender, Long recipient, Long orgId, Long merchantId,
                      String extBank, String extName, long amount, String currency, Long recipientAmount,
                      String recipientCurrency, long fee, String status, long createdAt, Long completedAt, String reference)
                throws IOException;

        void entry(long id, long accountId, long at, long amount, long balanceAfter, String kind, Long opId, Long transferId)
                throws IOException;

        /** Строка таблицы поведения (шаг 2). */
        default void extra(String table, Object[] values) throws IOException {
        }
    }

    static final Rows NONE = new Rows() {
        @Override
        public void op(long id, long cardId, long accountId, long merchantId, String kind, String status, String reason,
                       long amount, String currency, long origAmount, String origCurrency, long at, String reference,
                       Long parentId) {
        }

        @Override
        public void transfer(long id, String kind, String rail, Long sender, Long recipient, Long orgId, Long merchantId,
                             String extBank, String extName, long amount, String currency, Long recipientAmount,
                             String recipientCurrency, long fee, String status, long createdAt, Long completedAt,
                             String reference) {
        }

        @Override
        public void entry(long id, long accountId, long at, long amount, long balanceAfter, String kind, Long opId,
                          Long transferId) {
        }
    };

    static ZoneId zoneOf(ClientLife c) {
        return c.zone;
    }
}
