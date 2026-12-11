package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.sto.StoSchema;
import io.hammerhall.data.sto.ext.TsvReader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Строки {@code orders}, {@code payments} и {@code shipments} выпуска и их история — для журнала изменений: какая строка
 * когда и какой была. Всё — из опубликованных таблиц прогона (папка выпуска); моменты, которых в выпуске нет
 * (вставка отгрузки, «в пути», возврат и утрата отгрузки, авторизация платежа), — свои и только между выпущенными.
 *
 * <ul>
 *   <li><b>Заказ</b> — вставка в {@code created_at}; статус на момент — последний переход {@code order_status_log} не
 *       позже момента; поле-момент ({@code paid_at} …) — выпущенное значение с его момента, а до него — момент
 *       последнего такого же перехода журнала (откат и повтор: «собран» дважды) или пусто; прочие поля — как в выпуске
 *       с вставки.</li>
 *   <li><b>Платёж</b> — строка-проводка: вставка в {@code at} со статусом выпуска; карта и рассрочка с
 *       {@code succeeded} — в два шага ({@link Gateway#authAt}).</li>
 *   <li><b>Отгрузка</b> — вставка {@code planned}, когда заказ ушёл в работу (первый переход «оплачен» или «сборка»,
 *       не позже плана); {@code shipped} — в {@code shipped_at}; {@code in_transit} — через 20 мин – 6 ч; {@code delivered}
 *       — в {@code delivered_at}; {@code returned} (не забрали — возврат на склад) и {@code lost} — в отмену заказа
 *       или позже.</li>
 * </ul>
 * Строки, которые журнал окна не трогает (закрытые до окна и не менявшиеся в нём), не хранятся.
 */
final class CdcRows {
    static final byte ORDERS = 0, PAYMENTS = 1, SHIPMENTS = 2;
    static final String[] TABLES = {"orders", "payments", "shipments"};
    static final List<String> ORDER_STATUSES = List.of(StoSchema.ORDER_STATUSES);
    static final List<String> SHIP_STATUSES = List.of("planned", "shipped", "in_transit", "delivered", "returned", "lost");
    static final byte S_PLANNED = 0, S_SHIPPED = 1, S_TRANSIT = 2, S_DELIVERED = 3, S_RETURNED = 4, S_LOST = 5;
    /** Переходы заказа и поля-моменты, которые они заполняют. */
    static final String[] MOMENT_FIELDS = {"paid_at", "assembled_at", "shipped_at", "delivered_at", "cancelled_at"};
    static final String[] MOMENT_STATUS = {"paid", "assembled", "shipped", "delivered", "cancelled"};

    final long w0, cutoff;
    final Table orders, payments, shipments;
    final int oStatus;
    final int[] oMoment = new int[MOMENT_FIELDS.length];
    final byte[] momentStatus = new byte[MOMENT_FIELDS.length];

    // все заказы: индекс — id
    int nOrders;
    int[] created, cancelled, fulfil;
    boolean[] openAtW0;
    /** Индекс заказа среди хранимых или −1. */
    int[] rel;

    // хранимые заказы
    int nRel;
    int[] relId, logStart;
    byte[][] relLine;
    int[] logAt;
    byte[] logStatus;

    // хранимые платежи
    int nPay;
    int[] payId, payOrder, payAt, payAuth;
    byte[][] payLine;

    // хранимые отгрузки
    int nShip;
    int[] shipId, shipOrder, sC, sS, sTr, sD, sF;
    byte[] sFinal;
    byte[][] shipLine;

    CdcRows(Schema schema, long w0, long cutoff) {
        this.w0 = w0;
        this.cutoff = cutoff;
        this.orders = schema.table("orders");
        this.payments = schema.table("payments");
        this.shipments = schema.table("shipments");
        this.oStatus = orders.indexOf("status");
        for (int i = 0; i < MOMENT_FIELDS.length; i++) {
            oMoment[i] = orders.indexOf(MOMENT_FIELDS[i]);
            momentStatus[i] = (byte) ORDER_STATUSES.indexOf(MOMENT_STATUS[i]);
        }
    }

    static boolean closed(byte status) {
        String s = StoSchema.ORDER_STATUSES[status];
        return s.equals("delivered") || s.equals("cancelled") || s.equals("returned");
    }

    // ---------------------------------------------------------------- чтение

    void load(Path dir, Gateway gw, RandomStreams.Stream shipStream) throws IOException {
        loadOrders(dir);
        loadPayments(dir, gw);
        loadShipments(dir, shipStream);
    }

    private static byte[] line(TsvReader r, int width) {
        StringBuilder sb = new StringBuilder(160);
        for (int i = 0; i < width; i++) {
            if (i > 0) sb.append('\t');
            sb.append(r.get(i));
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    static String[] fields(byte[] line, int width) {
        String[] f = new String(line, StandardCharsets.UTF_8).split("\t", -1);
        if (f.length != width) throw new IllegalStateException("полей " + f.length + ", ждали " + width);
        return f;
    }

    private void loadOrders(Path dir) throws IOException {
        // журнал статусов (по заказу, в порядке переходов): открыт ли заказ к началу окна, есть ли переходы в окне, когда
        // ушёл в работу; переходы хранимых заказов — подряд по заказу
        int cap = 1 << 16;
        boolean[] open = new boolean[cap];
        fulfil = new int[cap];
        int maxId = 0;
        int nLog = 0, curN = 0, cur = 0;
        int[] lAt = new int[1 << 16], curAt = new int[64];
        byte[] lSt = new byte[1 << 16], curSt = new byte[64];
        int[] ids = new int[1 << 12], starts = new int[1 << 12];
        byte paid = (byte) ORDER_STATUSES.indexOf("paid"), assembling = (byte) ORDER_STATUSES.indexOf("assembling");
        try (TsvReader r = TsvReader.open(dir.resolve("order_status_log.tsv.gz"))) {
            int cO = r.col("order_id"), cAt = r.col("at"), cS = r.col("status");
            boolean more = r.next();
            while (more || curN > 0) {
                int o = more ? r.getInt(cO) : -1;
                if (o != cur && curN > 0) {
                    // заказ cur прочитан целиком
                    byte atW0 = -1;
                    boolean inWin = false;
                    for (int i = 0; i < curN; i++) {
                        if (curAt[i] < w0) atW0 = curSt[i];
                        else if (curAt[i] < cutoff) inWin = true;
                    }
                    open[cur] = atW0 >= 0 && !closed(atW0);
                    if (open[cur] || inWin) {
                        if (nRel == ids.length) {
                            ids = Arrays.copyOf(ids, nRel * 2);
                            starts = Arrays.copyOf(starts, nRel * 2);
                        }
                        ids[nRel] = cur;
                        starts[nRel] = nLog;
                        nRel++;
                        if (nLog + curN > lAt.length) {
                            lAt = Arrays.copyOf(lAt, Math.max(lAt.length * 2, nLog + curN));
                            lSt = Arrays.copyOf(lSt, lAt.length);
                        }
                        System.arraycopy(curAt, 0, lAt, nLog, curN);
                        System.arraycopy(curSt, 0, lSt, nLog, curN);
                        nLog += curN;
                    }
                    curN = 0;
                }
                if (!more) break;
                if (o < cur) throw new IllegalStateException("order_status_log: заказ " + o + " после " + cur);
                if (o >= cap) {
                    cap = Math.max(cap * 2, o + 1);
                    open = Arrays.copyOf(open, cap);
                    fulfil = Arrays.copyOf(fulfil, cap);
                }
                cur = o;
                maxId = Math.max(maxId, o);
                long at = r.getLong(cAt);
                byte st = (byte) ORDER_STATUSES.indexOf(r.get(cS));
                if (fulfil[o] == 0 && (st == paid || st == assembling)) fulfil[o] = (int) at;
                if (curN == curAt.length) {
                    curAt = Arrays.copyOf(curAt, curN * 2);
                    curSt = Arrays.copyOf(curSt, curN * 2);
                }
                curAt[curN] = (int) at;
                curSt[curN] = st;
                curN++;
                more = r.next();
            }
        }
        nOrders = maxId;
        openAtW0 = Arrays.copyOf(open, maxId + 1);
        rel = new int[maxId + 1];
        Arrays.fill(rel, -1);
        for (int k = 0; k < nRel; k++) rel[ids[k]] = k;
        relId = Arrays.copyOf(ids, nRel);
        logStart = Arrays.copyOf(starts, nRel + 1);
        logStart[nRel] = nLog;
        logAt = Arrays.copyOf(lAt, nLog);
        logStatus = Arrays.copyOf(lSt, nLog);
        created = new int[maxId + 1];
        cancelled = new int[maxId + 1];
        relLine = new byte[nRel][];
        try (TsvReader r = TsvReader.open(dir.resolve("orders.tsv.gz"))) {
            int cId = r.col("id"), cCr = r.col("created_at"), cCa = r.col("cancelled_at");
            while (r.next()) {
                int o = r.getInt(cId);
                if (o > maxId) throw new IllegalStateException("заказ " + o + " без журнала статусов");
                created[o] = r.getInt(cCr);
                cancelled[o] = r.getInt(cCa, 0);
                if (rel[o] >= 0) relLine[rel[o]] = line(r, orders.width());
            }
        }
        if (fulfil.length > maxId + 1) fulfil = Arrays.copyOf(fulfil, maxId + 1);
    }

    private void loadPayments(Path dir, Gateway gw) throws IOException {
        int cap = 1 << 12;
        payId = new int[cap];
        payOrder = new int[cap];
        payAt = new int[cap];
        payAuth = new int[cap];
        payLine = new byte[cap][];
        try (TsvReader r = TsvReader.open(dir.resolve("payments.tsv.gz"))) {
            int cId = r.col("id"), cO = r.col("order_id"), cM = r.col("method"), cS = r.col("status"), cAt = r.col("at");
            while (r.next()) {
                int id = r.getInt(cId), o = r.getInt(cO);
                long at = r.getLong(cAt);
                long auth = gw.authAt(id, Gateway.method(r.get(cM)), Gateway.status(r.get(cS)), at, created[o]);
                long first = auth >= 0 ? auth : at;
                boolean inWin = (first >= w0 && first < cutoff) || (at >= w0 && at < cutoff);
                boolean snap = first < w0 && openAtW0[o];
                if (!inWin && !snap) continue;
                if (nPay == cap) {
                    cap *= 2;
                    payId = Arrays.copyOf(payId, cap);
                    payOrder = Arrays.copyOf(payOrder, cap);
                    payAt = Arrays.copyOf(payAt, cap);
                    payAuth = Arrays.copyOf(payAuth, cap);
                    payLine = Arrays.copyOf(payLine, cap);
                }
                payId[nPay] = id;
                payOrder[nPay] = o;
                payAt[nPay] = (int) at;
                payAuth[nPay] = (int) auth;
                payLine[nPay] = line(r, payments.width());
                nPay++;
            }
        }
    }

    private void loadShipments(Path dir, RandomStreams.Stream st) throws IOException {
        int cap = 1 << 12;
        shipId = new int[cap];
        shipOrder = new int[cap];
        sC = new int[cap];
        sS = new int[cap];
        sTr = new int[cap];
        sD = new int[cap];
        sF = new int[cap];
        sFinal = new byte[cap];
        shipLine = new byte[cap][];
        try (TsvReader r = TsvReader.open(dir.resolve("shipments.tsv.gz"))) {
            int cId = r.col("id"), cO = r.col("order_id"), cP = r.col("planned_at"), cS = r.col("shipped_at"),
                    cD = r.col("delivered_at"), cSt = r.col("status");
            while (r.next()) {
                int id = r.getInt(cId), o = r.getInt(cO);
                byte fin = (byte) SHIP_STATUSES.indexOf(r.get(cSt));
                long planned = r.getLong(cP);
                long s = r.isNull(cS) ? 0 : r.getLong(cS), d = r.isNull(cD) ? 0 : r.getLong(cD);
                long[] t = schedule(st.at(id), created[o], fulfil[o], cancelled[o], planned, s, d, fin);
                boolean inWin = false;
                for (long x : t) if (x >= w0 && x < cutoff) inWin = true;
                boolean snap = t[0] < w0 && openAtW0[o];
                if (!inWin && !snap) continue;
                if (nShip == cap) {
                    cap *= 2;
                    shipId = Arrays.copyOf(shipId, cap);
                    shipOrder = Arrays.copyOf(shipOrder, cap);
                    sC = Arrays.copyOf(sC, cap);
                    sS = Arrays.copyOf(sS, cap);
                    sTr = Arrays.copyOf(sTr, cap);
                    sD = Arrays.copyOf(sD, cap);
                    sF = Arrays.copyOf(sF, cap);
                    sFinal = Arrays.copyOf(sFinal, cap);
                    shipLine = Arrays.copyOf(shipLine, cap);
                }
                shipId[nShip] = id;
                shipOrder[nShip] = o;
                sC[nShip] = (int) t[0];
                sS[nShip] = (int) t[1];
                sTr[nShip] = (int) t[2];
                sD[nShip] = (int) t[3];
                sF[nShip] = (int) t[4];
                sFinal[nShip] = fin;
                shipLine[nShip] = line(r, shipments.width());
                nShip++;
            }
        }
    }

    /**
     * Моменты отгрузки: вставка, отгружено, «в пути», доставлено, возврат или утрата (0 — нет). Все — не позже
     * «сейчас» и в порядке; выпущенные ({@code shipped_at}, {@code delivered_at}) — как есть.
     */
    long[] schedule(Rng r, long created, long fulfil, long cancelledAt, long planned, long s, long d, byte fin) {
        long c = Math.min(Math.max(created, fulfil > 0 ? fulfil : created), planned);
        if (s > 0) c = Math.min(c, s);
        long tr = 0, f = 0;
        if (fin == S_RETURNED || fin == S_LOST) {
            long after = fin == S_RETURNED ? d : s;
            if (after <= 0) throw new IllegalStateException("отгрузка " + SHIP_STATUSES.get(fin) + " без момента");
            long base = cancelledAt > after + 1 ? cancelledAt
                    : after + (fin == S_RETURNED ? r.between(86_400, 3 * 86_400) : r.between(5 * 86_400, 15 * 86_400));
            f = Math.min(base, cutoff - 1);
            if (f <= after) f = after + 1;
        }
        if (s > 0 && fin != S_SHIPPED && fin != S_PLANNED) {
            long limit = d > 0 ? d : f > 0 ? f : cutoff;
            tr = s + r.between(20 * 60, 6 * 3600);
            if (tr >= limit) tr = s + (limit - s) / 2;
            if (tr <= s) tr = fin == S_TRANSIT ? s : 0;
        }
        if (fin != S_PLANNED && s <= 0) throw new IllegalStateException("отгрузка " + SHIP_STATUSES.get(fin) + " без shipped_at");
        if ((fin == S_DELIVERED || fin == S_RETURNED) && d <= 0) {
            throw new IllegalStateException("отгрузка " + SHIP_STATUSES.get(fin) + " без delivered_at");
        }
        return new long[]{c, s, tr, d, f};
    }

    // ---------------------------------------------------------------- состояние строки на момент

    /** Строка заказа {@code k} (индекс хранимых) на момент {@code t} включительно. */
    String[] order(int k, long t) {
        String[] f = fields(relLine[k], orders.width());
        int a = logStart[k], b = logStart[k + 1];
        int st = -1;
        for (int i = a; i < b; i++) if (logAt[i] <= t) st = logStatus[i];
        if (st < 0) throw new IllegalStateException("заказ " + relId[k] + " до создания: " + t);
        f[oStatus] = StoSchema.ORDER_STATUSES[st];
        for (int m = 0; m < MOMENT_FIELDS.length; m++) {
            int col = oMoment[m];
            long v = f[col].isEmpty() ? Long.MAX_VALUE : Long.parseLong(f[col]);
            if (v <= t) continue;
            long last = -1;
            for (int i = a; i < b; i++) if (logStatus[i] == momentStatus[m] && logAt[i] <= t && logAt[i] < v) last = logAt[i];
            f[col] = last < 0 ? "" : Long.toString(last);
        }
        return f;
    }

    /** Строка платежа {@code k} на момент {@code t}: до списания (в два шага) — авторизация. */
    String[] payment(int k, long t) {
        String[] f = fields(payLine[k], payments.width());
        if (payAuth[k] >= 0 && t < payAt[k]) {
            f[payments.indexOf("status")] = "authorized";
            f[payments.indexOf("at")] = Integer.toString(payAuth[k]);
        }
        return f;
    }

    /** Строка отгрузки {@code k} на момент {@code t}. */
    String[] shipment(int k, long t) {
        String[] f = fields(shipLine[k], shipments.width());
        byte st = S_PLANNED;
        if (sS[k] > 0 && sS[k] <= t) st = S_SHIPPED;
        if (sTr[k] > 0 && sTr[k] <= t) st = S_TRANSIT;
        if (sD[k] > 0 && sD[k] <= t) st = S_DELIVERED;
        if (sF[k] > 0 && sF[k] <= t) st = sFinal[k];
        if (sS[k] > t) f[shipments.indexOf("shipped_at")] = "";
        if (sD[k] > t) f[shipments.indexOf("delivered_at")] = "";
        f[shipments.indexOf("status")] = SHIP_STATUSES.get(st);
        return f;
    }

    /** Строка таблицы {@code type} хранимой сущности {@code k} на момент {@code t}. */
    String[] row(byte type, int k, long t) {
        return switch (type) {
            case ORDERS -> order(k, t);
            case PAYMENTS -> payment(k, t);
            default -> shipment(k, t);
        };
    }

    Table table(byte type) {
        return switch (type) {
            case ORDERS -> orders;
            case PAYMENTS -> payments;
            default -> shipments;
        };
    }

    int id(byte type, int k) {
        return switch (type) {
            case ORDERS -> relId[k];
            case PAYMENTS -> payId[k];
            default -> shipId[k];
        };
    }

    int orderOf(byte type, int k) {
        return switch (type) {
            case ORDERS -> relId[k];
            case PAYMENTS -> payOrder[k];
            default -> shipOrder[k];
        };
    }

    /** Моменты изменений хранимой сущности (вставка — первым), по возрастанию, без повторов. */
    long[] changes(byte type, int k) {
        long[] t;
        switch (type) {
            case ORDERS -> {
                int a = logStart[k], b = logStart[k + 1];
                String[] f = fields(relLine[k], orders.width());
                long[] x = new long[b - a + MOMENT_FIELDS.length + 1];
                int n = 0;
                x[n++] = created[relId[k]];
                for (int i = a; i < b; i++) x[n++] = logAt[i];
                for (int col : oMoment) if (!f[col].isEmpty()) x[n++] = Long.parseLong(f[col]);
                t = Arrays.copyOf(x, n);
            }
            case PAYMENTS -> t = payAuth[k] >= 0 ? new long[]{payAuth[k], payAt[k]} : new long[]{payAt[k]};
            default -> {
                long[] x = {sC[k], sS[k], sTr[k], sD[k], sF[k]};
                int n = 0;
                for (long v : x) if (v > 0) x[n++] = v;
                t = Arrays.copyOf(x, n);
            }
        }
        Arrays.sort(t);
        int n = 0;
        for (int i = 0; i < t.length; i++) if (n == 0 || t[i] != t[n - 1]) t[n++] = t[i];
        return Arrays.copyOf(t, n);
    }
}
