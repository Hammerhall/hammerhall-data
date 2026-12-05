package io.hammerhall.data.bnk.life;

import io.hammerhall.data.bnk.model.Merchant;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * План жизни одного клиента: его счета и карты (фаза {@code open}) и события (фаза {@code plan}). Поведения только
 * добавляют; движок исполняет события по времени, решая по собственному остатку счёта клиента. Каждое событие
 * возвращает жетон — номер в плане: им ссылаются возврат и отмена на покупку.
 */
public final class Plan {
    /** Счёт клиента: {@code idx} — номер у клиента, {@code id} — в выпуске; {@code limit} — кредитный лимит (0 — дебетовый). */
    public record Acc(int idx, long id, String kind, String currency, LocalDate opened, LocalDate closed, long limit) {
        public boolean openOn(LocalDate d) {
            return !d.isBefore(opened) && (closed == null || d.isBefore(closed));
        }
    }

    /**
     * Карта: действует с {@code issued} по {@code expires} включительно, пока не заблокирована ({@code blockedAt}).
     */
    public record Card(int idx, long id, Acc acc, String scheme, String panMask, boolean virtual, LocalDate issued,
                       LocalDate expires, Card replaces, Long blockedAt, String blockReason) {
        public boolean validAt(long at, LocalDate day) {
            return !day.isBefore(issued) && !day.isAfter(expires) && (blockedAt == null || at < blockedAt);
        }
    }

    final List<Acc> accounts = new ArrayList<>();
    final List<Card> cards = new ArrayList<>();
    final List<Ev> events = new ArrayList<>();
    private long nextAccountId;
    private long nextCardId;
    /** Пока движок исполняет — сюда же попадают события, созданные динамическими. */
    Consumer<Ev> live;
    private int seq;

    Plan(long firstAccountId, long firstCardId) {
        this.nextAccountId = firstAccountId;
        this.nextCardId = firstCardId;
    }

    // ---------------------------------------------------------------- счета и карты (фаза open)

    public Acc account(String kind, String currency, LocalDate opened, LocalDate closed) {
        return account(kind, currency, opened, closed, 0);
    }

    /** Счёт с кредитным лимитом: остаток может уйти в минус до {@code -limit} (кредитная карта, шаг 2). */
    public Acc account(String kind, String currency, LocalDate opened, LocalDate closed, long limit) {
        Acc a = new Acc(accounts.size(), nextAccountId++, kind, currency, opened, closed, limit);
        accounts.add(a);
        return a;
    }

    public Card card(Acc acc, String scheme, String panMask, boolean virtual, LocalDate issued, LocalDate expires,
                     Card replaces, Long blockedAt, String blockReason) {
        Card c = new Card(cards.size(), nextCardId++, acc, scheme, panMask, virtual, issued, expires, replaces, blockedAt,
                blockReason);
        cards.add(c);
        return c;
    }

    public List<Acc> accounts() {
        return accounts;
    }

    public List<Card> cards() {
        return cards;
    }

    /** Первый текущий (или карточный) счёт — для зарплаты и переводов; {@code null}, если нет. */
    public Acc main() {
        for (Acc a : accounts) if (a.kind().equals("current") || a.kind().equals("card")) return a;
        return null;
    }

    /** Действующая в момент {@code at} карта счёта (физическая — первой, виртуальная — если {@code online}). */
    public Card cardAt(Acc acc, long at, LocalDate day, boolean online) {
        Card best = null;
        for (Card c : cards) {
            if (c.acc() != acc || !c.validAt(at, day)) continue;
            if (c.virtual() && !online) continue;
            if (best == null || (best.virtual() && !c.virtual()) || c.issued().isAfter(best.issued())) best = c;
        }
        return best;
    }

    // ---------------------------------------------------------------- события (фаза plan и динамические)

    private int add(Ev e) {
        e.seq = seq++;
        e.token = events.size();
        events.add(e);
        if (live != null) live.accept(e);
        return e.token;
    }

    /** Покупка картой; {@code origAmount}/{@code origCurrency} — если валюта точки другая (иначе 0 и {@code null}). */
    public int purchase(long at, Card card, Merchant m, long amount, long origAmount, String origCurrency, String reference) {
        Ev e = new Ev(Ev.PURCHASE, at);
        e.card = card;
        e.acc = card.acc();
        e.merchantId = m.id();
        e.amount = amount;
        e.origAmount = origAmount;
        e.origCurrency = origCurrency;
        e.reference = reference;
        return add(e);
    }

    /** Отказ, заданный заранее (проверка карты мелкими суммами, неверный CVV, …) — без проверки остатка. */
    public int declined(long at, Card card, Merchant m, long amount, String reason, String reference) {
        Ev e = new Ev(Ev.DECLINED, at);
        e.card = card;
        e.acc = card.acc();
        e.merchantId = m.id();
        e.amount = amount;
        e.reason = reason;
        e.reference = reference;
        return add(e);
    }

    public int cash(long at, Card card, Merchant atm, long amount) {
        Ev e = new Ev(Ev.CASH, at);
        e.card = card;
        e.acc = card.acc();
        e.merchantId = atm.id();
        e.amount = amount;
        return add(e);
    }

    /** Возврат по покупке {@code parent} (если она одобрена) — на тот же счёт; сумма ≤ суммы покупки. */
    public int refund(long at, int parent, long amount, String reference) {
        Ev e = new Ev(Ev.REFUND, at);
        e.parent = parent;
        e.amount = amount;
        e.reference = reference;
        return add(e);
    }

    /** Отмена покупки {@code parent} целиком (двойное списание, отмена в точке). */
    public int reversal(long at, int parent) {
        Ev e = new Ev(Ev.REVERSAL, at);
        e.parent = parent;
        return add(e);
    }

    /** Перевод нашему клиенту (номер в списке клиентов профиля — {@code peerIndex}) на его основной счёт. */
    public int transferToPeer(long at, Acc from, int peerIndex, long amount, String kind, String rail, String reference) {
        Ev e = new Ev(Ev.TRANSFER, at);
        e.acc = from;
        e.peer = peerIndex;
        e.amount = amount;
        e.kind = kind;
        e.rail = rail;
        e.reference = reference;
        return add(e);
    }

    /** Перевод вне набора: банк и маска имени получателя. */
    public int transferOut(long at, Acc from, String extBank, String extName, long amount, String kind, String rail,
                           String reference) {
        Ev e = new Ev(Ev.TRANSFER, at);
        e.acc = from;
        e.extBank = extBank;
        e.extName = extName;
        e.amount = amount;
        e.kind = kind;
        e.rail = rail;
        e.reference = reference;
        return add(e);
    }

    /** Себе: между своими счетами. */
    public int self(long at, Acc from, Acc to, long amount, String rail) {
        return self(at, from, to, amount, rail, "self", null);
    }

    /**
     * Между своими счетами с видом перевода: {@code self}, {@code card_repayment}, {@code loan_payment},
     * {@code loan_disbursement} (с ссудного счёта на текущий — в пределах лимита ссудного), …
     */
    public int self(long at, Acc from, Acc to, long amount, String rail, String kind, String reference) {
        Ev e = new Ev(Ev.SELF, at);
        e.acc = from;
        e.acc2 = to;
        e.amount = amount;
        e.kind = kind;
        e.rail = rail;
        e.reference = reference;
        return add(e);
    }

    /**
     * Списание банком со счёта клиента без получателя в наборе — проценты по кредиту или кредитке ({@code interest}):
     * без проверки остатка (банк списывает и сверх лимита), перевод вида {@code kind}, проводка {@code interest}.
     */
    public int charge(long at, Acc acc, long amount, String kind, String reference) {
        Ev e = new Ev(Ev.CHARGE, at);
        e.acc = acc;
        e.amount = amount;
        e.kind = kind;
        e.rail = "internal";
        e.reference = reference;
        return add(e);
    }

    /**
     * Между своими счетами с видом перевода ({@code self}, {@code deposit}, {@code withdrawal}, {@code fx}) и комиссией
     * отправителя (у {@code fx} — спред банка при обмене валюты; 0 — без комиссии); {@code reference} — назначение
     * (номер вклада) или {@code null}.
     */
    public int self(long at, Acc from, Acc to, long amount, String rail, String kind, long fee, String reference) {
        Ev e = new Ev(Ev.SELF, at);
        e.acc = from;
        e.acc2 = to;
        e.amount = amount;
        e.kind = kind;
        e.rail = rail;
        e.fee = fee;
        e.reference = reference;
        return add(e);
    }

    /** Поступление извне: зарплата, аванс, перевод от человека вне набора, прочее. */
    public int income(long at, Acc to, long organizationId, String extBank, String extName, long amount, String kind,
                      String rail, String reference) {
        Ev e = new Ev(Ev.INCOME, at);
        e.acc = to;
        e.orgId = organizationId;
        e.extBank = extBank;
        e.extName = extName;
        e.amount = amount;
        e.kind = kind;
        e.rail = rail;
        e.reference = reference;
        return add(e);
    }

    /** Оплата в точку по QR (C2B по СБП). */
    public int c2b(long at, Acc from, Merchant m, long amount, String reference) {
        Ev e = new Ev(Ev.C2B, at);
        e.acc = from;
        e.merchantId = m.id();
        e.amount = amount;
        e.kind = "c2b";
        e.rail = "sbp";
        e.reference = reference;
        return add(e);
    }

    /** Возврат оплаты по QR (C2B по СБП): поступление от точки, вид {@code refund}. */
    public int c2bRefund(long at, Acc to, Merchant m, long amount, String reference) {
        Ev e = new Ev(Ev.INCOME, at);
        e.acc = to;
        e.merchantId = m.id();
        e.amount = amount;
        e.kind = "refund";
        e.rail = "sbp";
        e.reference = reference;
        return add(e);
    }

    /**
     * Закрытие счёта: весь полный остаток (со входящими от наших клиентов) выдаётся клиенту — проводка {@code closing}
     * без перевода. Остаток после — ноль.
     */
    public int closing(long at, Acc acc) {
        Ev e = new Ev(Ev.CLOSING, at);
        e.acc = acc;
        return add(e);
    }

    /** Остаток на начало окна у клиента, пришедшего раньше (проводка {@code opening}). */
    public int opening(long at, Acc to, long amount) {
        Ev e = new Ev(Ev.OPENING, at);
        e.acc = to;
        e.amount = amount;
        return add(e);
    }

    /**
     * Перевод {@code token} запрошен раньше, чем исполнен: {@code requestedAt} — момент запроса (антифрод держал перевод),
     * исполнение — в момент события. В выпуске: {@code created_at} — запрос, {@code completed_at} — исполнение.
     */
    public void requestedAt(int token, long requestedAt) {
        Ev e = events.get(token);
        if (e.type != Ev.TRANSFER && e.type != Ev.C2B) throw new IllegalArgumentException("не перевод: " + token);
        if (requestedAt > e.at) throw new IllegalArgumentException("запрос позже исполнения");
        e.requestedAt = requestedAt;
    }

    /** Перевод {@code token} банк отклонит без проверки остатка (антифрод: отказ, отмена после приостановки). */
    public void refuse(int token) {
        Ev e = events.get(token);
        if (e.type != Ev.TRANSFER && e.type != Ev.C2B) throw new IllegalArgumentException("не перевод: " + token);
        e.refused = true;
    }

    /** Событие, которое решает при исполнении: по своему остатку (и по полному — только для вывода вовне). */
    public int dynamic(long at, Dynamic fn) {
        Ev e = new Ev(Ev.DYNAMIC, at);
        e.fn = fn;
        return add(e);
    }

    /** Код динамического события: видит остатки и добавляет события через план (момент — не раньше текущего). */
    public interface Dynamic {
        void run(Exec.View v, Plan p) throws java.io.IOException;
    }
}
