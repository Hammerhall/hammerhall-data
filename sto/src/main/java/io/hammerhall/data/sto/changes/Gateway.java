package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

/**
 * Платёжный шлюз «Кременъ» — общее у журнала изменений и вебхуков. Карта и рассрочка — в два шага: сначала
 * авторизация (строка платежа вставляется со статусом {@code authorized}, вебхук {@code payment.authorized}), затем
 * списание ({@code succeeded} — момент {@code payments.at}); карта — секунды, рассрочка — решение банка, минуты. Прочее
 * — одним шагом. Через шлюз идут карта, СБП и рассрочка; оплата при получении, подарочная карта и баллы — нет.
 */
final class Gateway {
    static final byte CARD = 0, SBP = 1, INSTALLMENT = 2, CASH = 3, GIFT = 4, POINTS = 5;
    static final String[] METHODS = {"card", "sbp", "installment", "cash_on_delivery", "gift_card", "points"};
    static final byte AUTHORIZED = 0, SUCCEEDED = 1, FAILED = 2, REFUNDED = 3, CANCELLED = 4;
    static final String[] STATUSES = {"authorized", "succeeded", "failed", "refunded", "cancelled"};

    private final RandomStreams.Stream auth;

    Gateway(GenContext ctx) {
        this.auth = ctx.stream("raw.gateway_auth");
    }

    static byte method(String s) {
        for (byte i = 0; i < METHODS.length; i++) if (METHODS[i].equals(s)) return i;
        throw new IllegalArgumentException("способ оплаты " + s);
    }

    static byte status(String s) {
        for (byte i = 0; i < STATUSES.length; i++) if (STATUSES[i].equals(s)) return i;
        throw new IllegalArgumentException("статус платежа " + s);
    }

    static boolean viaGateway(byte method) {
        return method == CARD || method == SBP || method == INSTALLMENT;
    }

    /**
     * Момент авторизации платежа в два шага (карта, рассрочка — со статусом {@code succeeded}); {@code -1} — платёж в
     * один шаг. Авторизация — после создания заказа и раньше списания.
     */
    long authAt(int paymentId, byte method, byte status, long at, long orderCreated) {
        if (status != SUCCEEDED || (method != CARD && method != INSTALLMENT)) return -1;
        Rng r = auth.at(paymentId);
        long d = method == CARD ? r.between(3, 40) : r.between(120, 1800);
        if (at - d <= orderCreated) d = (at - orderCreated) / 2;
        return d < 1 ? -1 : at - d;
    }
}
