package io.hammerhall.data.bnk.life;

/** Событие плана клиента (поля — по виду; заполняет {@link Plan}). */
final class Ev {
    static final byte PURCHASE = 1, DECLINED = 2, CASH = 3, REFUND = 4, REVERSAL = 5, TRANSFER = 6, SELF = 7,
            INCOME = 8, C2B = 9, OPENING = 10, DYNAMIC = 11, CHARGE = 12, CLOSING = 20;

    final byte type;
    final long at;
    int seq;
    int token;
    Plan.Acc acc;
    Plan.Acc acc2;
    Plan.Card card;
    long merchantId;
    long amount;
    long origAmount;
    String origCurrency;
    String reference;
    String reason;
    String kind;
    String rail;
    int parent = -1;
    int peer = -1;
    long orgId;
    String extBank;
    String extName;
    Plan.Dynamic fn;
    /** Комиссия отправителя перевода себе (конвертация валюты); 0 — без комиссии. */
    long fee;
    /** Момент запроса перевода, если он раньше зачисления (приостановка антифродом); 0 — тот же. */
    long requestedAt;
    /** Перевод отклоняется банком без проверки остатка (решение антифрода). */
    boolean refused;

    Ev(byte type, long at) {
        this.type = type;
        this.at = at;
    }
}
