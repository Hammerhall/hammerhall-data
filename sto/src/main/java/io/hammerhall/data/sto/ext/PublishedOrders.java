package io.hammerhall.data.sto.ext;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;

/**
 * Заказы и их строки — как их опубликовал модуль {@code orders} в этом прогоне ({@code orders.tsv.gz},
 * {@code order_items.tsv.gz} из папки выпуска): компактно, в массивах по id заказа (id — с 1, по времени создания,
 * без пропусков). Моменты — секунды Unix в {@code int}; пустой момент — 0. Только чтение.
 */
public final class PublishedOrders {
    public static final byte WEB = 0, APP = 1, PHONE = 2;

    /** Наибольший id заказа; массивы — длины {@code n + 1}, индекс — id. */
    public final int n;
    public final int[] customer, session, created, delivered;
    public final byte[] channel;
    /** Строки заказа {@code o} — {@code [itemStart[o], itemStart[o + 1])}; номер строки — смещение + 1. */
    public final int[] itemStart;
    public final int[] itemProduct, itemSeller;

    private PublishedOrders(int n, int[] customer, int[] session, int[] created, int[] delivered, byte[] channel,
                            int[] itemStart, int[] itemProduct, int[] itemSeller) {
        this.n = n;
        this.customer = customer;
        this.session = session;
        this.created = created;
        this.delivered = delivered;
        this.channel = channel;
        this.itemStart = itemStart;
        this.itemProduct = itemProduct;
        this.itemSeller = itemSeller;
    }

    /** Прочитать заказы и строки из папки выпуска. */
    public static PublishedOrders load(Path dir) throws IOException {
        int cap = 1 << 16, n = 0;
        int[] customer = new int[cap], session = new int[cap], created = new int[cap], delivered = new int[cap];
        byte[] channel = new byte[cap];
        try (TsvReader r = TsvReader.open(dir.resolve("orders.tsv.gz"))) {
            int cId = r.col("id"), cCust = r.col("customer_id"), cSess = r.col("session_id"), cCh = r.col("channel"),
                    cCr = r.col("created_at"), cDel = r.col("delivered_at");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id != n + 1) throw new IllegalStateException("orders: id " + id + " после " + n + " — ждали без пропусков");
                if (id >= cap) {
                    cap *= 2;
                    customer = Arrays.copyOf(customer, cap);
                    session = Arrays.copyOf(session, cap);
                    created = Arrays.copyOf(created, cap);
                    delivered = Arrays.copyOf(delivered, cap);
                    channel = Arrays.copyOf(channel, cap);
                }
                customer[id] = r.getInt(cCust);
                session[id] = r.getInt(cSess, 0);
                created[id] = r.getInt(cCr);
                delivered[id] = r.getInt(cDel, 0);
                channel[id] = r.is(cCh, "web") ? WEB : r.is(cCh, "app") ? APP : PHONE;
                n = id;
            }
        }
        int[] start = new int[n + 2];
        int icap = Math.max(16, n * 2 + 16), m = 0;
        int[] product = new int[icap], seller = new int[icap];
        int last = 0;
        try (TsvReader r = TsvReader.open(dir.resolve("order_items.tsv.gz"))) {
            int cO = r.col("order_id"), cP = r.col("product_id"), cS = r.col("seller_id");
            while (r.next()) {
                int o = r.getInt(cO);
                if (o < last || o > n) throw new IllegalStateException("order_items: заказ " + o + " не по порядку");
                while (last < o) start[++last] = m;
                if (m == icap) {
                    icap = icap + (icap >> 1);
                    product = Arrays.copyOf(product, icap);
                    seller = Arrays.copyOf(seller, icap);
                }
                product[m] = r.getInt(cP);
                seller[m] = r.getInt(cS, 0);
                m++;
            }
        }
        while (last <= n) start[++last] = m;
        return new PublishedOrders(n, Arrays.copyOf(customer, n + 1), Arrays.copyOf(session, n + 1),
                Arrays.copyOf(created, n + 1), Arrays.copyOf(delivered, n + 1), Arrays.copyOf(channel, n + 1), start,
                Arrays.copyOf(product, m), Arrays.copyOf(seller, m));
    }

    /** Строк в заказе. */
    public int lines(int o) {
        return itemStart[o + 1] - itemStart[o];
    }

    /** Товар строки {@code line} (с 1). */
    public int product(int o, int line) {
        return itemProduct[itemStart[o] + line - 1];
    }

    /** Номер строки заказа с этим товаром (с 1); 0 — товара в заказе нет. */
    public int lineOf(int o, int productId) {
        for (int i = itemStart[o]; i < itemStart[o + 1]; i++) if (itemProduct[i] == productId) return i - itemStart[o] + 1;
        return 0;
    }

    /** Первый заказ, созданный не раньше {@code t} ({@code n + 1} — таких нет). */
    public int firstCreatedAtOrAfter(long t) {
        int lo = 1, hi = n + 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (created[mid] < t) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
