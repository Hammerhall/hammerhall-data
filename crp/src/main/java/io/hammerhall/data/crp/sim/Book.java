package io.hammerhall.data.crp.sim;

import java.util.Comparator;
import java.util.TreeMap;

/** Стакан пары: уровни цен, на уровне — очередь заявок по seq (двусвязный список). */
final class Book {
    static final class Level {
        final long price;
        Order head, tail;
        long qty;
        int count;

        Level(long price) {
            this.price = price;
        }
    }

    /** Покупки — по убыванию цены, продажи — по возрастанию. */
    final TreeMap<Long, Level> bids = new TreeMap<>(Comparator.reverseOrder());
    final TreeMap<Long, Level> asks = new TreeMap<>();

    TreeMap<Long, Level> side(byte s) {
        return s == Order.BUY ? bids : asks;
    }

    TreeMap<Long, Level> opposite(byte s) {
        return s == Order.BUY ? asks : bids;
    }

    void add(Order o) {
        TreeMap<Long, Level> t = side(o.side);
        Level l = t.get(o.price);
        if (l == null) {
            l = new Level(o.price);
            t.put(o.price, l);
        }
        o.level = l;
        o.prev = l.tail;
        o.next = null;
        if (l.tail != null) l.tail.next = o;
        else l.head = o;
        l.tail = o;
        l.qty += o.remaining;
        l.count++;
    }

    void remove(Order o) {
        Level l = o.level;
        if (l == null) return;
        if (o.prev != null) o.prev.next = o.next;
        else l.head = o.next;
        if (o.next != null) o.next.prev = o.prev;
        else l.tail = o.prev;
        l.qty -= o.remaining;
        l.count--;
        o.level = null;
        o.prev = o.next = null;
        if (l.count == 0) side(o.side).remove(l.price);
    }

    /** Уменьшить остаток стоящей заявки на уровне. */
    void reduce(Order o, long q) {
        o.remaining -= q;
        o.level.qty -= q;
    }

    long best(byte s) {
        TreeMap<Long, Level> t = side(s);
        return t.isEmpty() ? -1 : t.firstKey();
    }
}
