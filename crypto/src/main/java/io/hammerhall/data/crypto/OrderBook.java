package io.hammerhall.data.crypto;

import java.util.Comparator;
import java.util.PriorityQueue;

final class OrderBook {
    enum Side {
        BUY, SELL
    }

    static final class Order {
        final int id;
        final int account;
        final boolean buy;
        final long time;
        final long price;
        final int lots;
        int remaining;

        Order(int id, int account, Side side, long time, long price, int lots) {
            this.id = id;
            this.account = account;
            this.buy = side == Side.BUY;
            this.time = time;
            this.price = price;
            this.lots = lots;
            this.remaining = lots;
        }

        String side() {
            return buy ? "buy" : "sell";
        }
    }

    @FunctionalInterface
    interface Fill {
        void accept(Order maker, Order taker, int lots) throws java.io.IOException;
    }

    private static final Comparator<Order> TIME_PRIORITY = Comparator.comparingLong((Order o) -> o.time)
            .thenComparingInt(o -> o.id);
    private final PriorityQueue<Order> asks = new PriorityQueue<>(
            Comparator.comparingLong((Order o) -> o.price).thenComparing(TIME_PRIORITY));
    private final PriorityQueue<Order> bids = new PriorityQueue<>(
            Comparator.comparingLong((Order o) -> o.price).reversed().thenComparing(TIME_PRIORITY));

    void submit(Order taker, Fill fill) throws java.io.IOException {
        PriorityQueue<Order> opposite = taker.buy ? asks : bids;
        while (taker.remaining > 0 && !opposite.isEmpty()) {
            Order maker = opposite.element();
            if (taker.buy ? maker.price > taker.price : maker.price < taker.price) break;
            int volume = Math.min(taker.remaining, maker.remaining);
            fill.accept(maker, taker, volume);
            maker.remaining -= volume;
            taker.remaining -= volume;
            if (maker.remaining == 0) opposite.remove();
        }
        if (taker.remaining > 0) (taker.buy ? bids : asks).add(taker);
    }
}
