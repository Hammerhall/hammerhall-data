package io.hammerhall.data.crypto;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static io.hammerhall.data.crypto.OrderBook.Side.BUY;
import static io.hammerhall.data.crypto.OrderBook.Side.SELL;
import static org.junit.jupiter.api.Assertions.assertEquals;

class OrderBookTest {
    @Test
    void betterPriceThenEarlierOrderWinsAndQuantityIsNeverExceeded() throws IOException {
        OrderBook book = new OrderBook();
        List<String> fills = new ArrayList<>();
        OrderBook.Fill record = (maker, taker, size) -> fills.add(maker.id + "/" + taker.id + "/" + size);
        book.submit(new OrderBook.Order(1, 1, SELL, 1, 90, 2), record);
        book.submit(new OrderBook.Order(2, 2, SELL, 2, 80, 2), record);
        book.submit(new OrderBook.Order(3, 3, SELL, 2, 80, 3), record);
        book.submit(new OrderBook.Order(4, 4, BUY, 3, 85, 4), record);
        book.submit(new OrderBook.Order(5, 5, BUY, 4, 85, 4), record);
        book.submit(new OrderBook.Order(6, 6, SELL, 5, 82, 5), record);
        assertEquals(List.of("2/4/2", "3/4/2", "3/5/1", "5/6/3"), fills);
    }
}
