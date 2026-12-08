package io.hammerhall.data.crp.sim;

import io.hammerhall.data.crp.world.Defs;

import java.math.BigDecimal;

/** Заявка спота: вход движка и её итог; строка {@code orders} пишется, когда заявка закрыта (или в конце окна). */
final class Order implements Pending.Row {
    static final byte BUY = 0, SELL = 1;
    static final byte LIMIT = 0, MARKET = 1;
    static final byte GTC = 0, IOC = 1, FOK = 2, POST_ONLY = 3, NONE = -1;
    static final byte S_OPEN = 0, S_FILLED = 1, S_CANCELLED = 2, S_EXPIRED = 3, S_REJECTED = 4;
    static final String[] TIF = {"gtc", "ioc", "fok", "post_only"};
    static final String[] STATUS = {"open", "filled", "cancelled", "expired", "rejected"};
    static final String[] CHANNEL = {"app", "web", "api"};

    long id;
    final int market;
    long seq;
    final int user;
    final long userId;
    final byte side, type, tif;
    /** Цена, кол-во, сумма — в единицах шкалы; −1 — нет. */
    final long price, qty, quoteAmount;
    long createdMs;
    final String clientKey;
    final byte channel;

    byte status = S_OPEN;
    long filled;
    long closedMs = -1, closedSeq = -1;
    byte reason = -1;

    /** Осталось исполнить (кол-во) или потратить (у покупки на сумму). */
    long remaining;
    /** Осталось заблокировано. */
    long lockLeft;
    int lockAsset;
    /** E7: оценка покупки (копейки), год (индекс), точка индекса подачи; −1 — не учитывается. */
    long e7Est = -1;
    int e7Year;
    int e7Point;
    /** Защита цены рыночной заявки (в единицах котируемого). */
    long band;
    boolean wrote;
    boolean released;

    // стакан: уровень и соседи
    Book.Level level;
    Order prev, next;
    /** Что владелец хотел сделать с заявкой (для поведения: кто снимет и когда). */
    byte owner;
    /** Заложенное: 0 — нет, 1 — trade_through, 2 — duplicate_key, 3 — limit_breach. */
    byte plant;
    /** Срок GTC, мс. */
    long expiresMs;

    Order(int market, int user, long userId, byte side, byte type, byte tif, long price, long qty, long quoteAmount,
          String clientKey, byte channel) {
        this.market = market;
        this.user = user;
        this.userId = userId;
        this.side = side;
        this.type = type;
        this.tif = tif;
        this.price = price;
        this.qty = qty;
        this.quoteAmount = quoteAmount;
        this.clientKey = clientKey;
        this.channel = channel;
    }

    boolean open() {
        return status == S_OPEN && closedMs < 0;
    }

    @Override
    public boolean done() {
        return status != S_OPEN;
    }

    @Override
    public Object[] row() {
        Defs.Market m = Defs.market(market);
        int qs = Defs.asset(m.quote()).scale(), bs = Defs.asset(m.base()).scale();
        return new Object[]{id, market, seq, userId, side == BUY ? "buy" : "sell", type == LIMIT ? "limit" : "market",
                tif < 0 ? null : TIF[tif], price < 0 ? null : BigDecimal.valueOf(price, qs),
                qty < 0 ? null : BigDecimal.valueOf(qty, bs), quoteAmount < 0 ? null : BigDecimal.valueOf(quoteAmount, qs),
                Math.floorDiv(createdMs, 1000), (short) Math.floorMod(createdMs, 1000), clientKey, CHANNEL[channel],
                STATUS[status], BigDecimal.valueOf(filled, bs), closedMs < 0 ? null : Math.floorDiv(closedMs, 1000),
                closedMs < 0 ? null : (short) Math.floorMod(closedMs, 1000), closedSeq < 0 ? null : closedSeq,
                reason < 0 ? null : io.hammerhall.data.crp.CrpSchema.ORDER_REASONS[reason]};
    }
}
