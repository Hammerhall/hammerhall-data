package io.hammerhall.data.net.traffic;

import io.hammerhall.data.net.world.Addresses;

/** Запрос на краю до записи: строка {@code http_requests} и то, что о ней надо журналам и проверкам. */
public final class Req {
    public long at;
    public int ms;
    public int delay;
    public int site;
    public int route;
    public long ref;
    public int status;
    public int dur;
    public int bytes;
    public Addresses.Addr addr;
    public String ua;
    public int waf;
    public int cache;
    public int attempt;
    public int weight;
    public long key;
    /** Деловое событие соседа, к которому строка — итоговая: вид (1 — просмотр, 2 — заказ, 3 — оплата, 4 — возврат и отмена, 5 — вход). */
    public int business;

    static final String[] WAF = {"pass", "block", "challenge", "rate_limit"};
    static final String[] CACHE = {null, "hit", "miss", "bypass"};
}
