package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.cdc.Cdc;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.TsvReader;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Самопроверка вебхуков по тексту выпуска (спецификация Р3.4, §3, §5, §6): тело — как поля строки (событие, тип,
 * платёж, заказ, сумма); подпись открытым секретом сходится у всех, кроме заложенных подделок, и {@code t=} — момент
 * отправки; событие — как платёж выпуска (тип ↔ статус, сумма, заказ); {@code succeeded} — не раньше
 * {@code payments.at} и не позже трёх суток; у события — одно тело, попытки 1 … n по времени; в отказ приёмника —
 * только 5xx; дублей в {@code full} — 1,5–2,5 % доставок; {@code succeeded} раньше {@code authorized} — видно.
 */
final class RawChecks {
    private RawChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = Facts.cutoff(ctx.period());
        long o0 = RawModule.outageFrom(cutoff), o1 = o0 + RawModule.OUTAGE;
        // платежи выпуска
        int cap = 1 << 16;
        byte[] status = new byte[cap];
        int[] order = new int[cap];
        long[] at = new long[cap], kop = new long[cap];
        try (TsvReader r = TsvReader.open(dir.resolve("payments.tsv.gz"))) {
            int cId = r.col("id"), cO = r.col("order_id"), cS = r.col("status"), cAt = r.col("at"), cA = r.col("amount");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id >= cap) {
                    cap = Math.max(cap * 2, id + 1);
                    status = Arrays.copyOf(status, cap);
                    order = Arrays.copyOf(order, cap);
                    at = Arrays.copyOf(at, cap);
                    kop = Arrays.copyOf(kop, cap);
                }
                status[id] = Gateway.status(r.get(cS));
                order[id] = r.getInt(cO);
                at[id] = r.getLong(cAt);
                kop[id] = RawModule.kopecks(r.get(cA));
            }
        }
        // доставки
        int n = 0;
        long[] ev = new long[1 << 12], body = new long[1 << 12], recv = new long[1 << 12];
        int[] attempt = new int[1 << 12], pay = new int[1 << 12], code = new int[1 << 12];
        byte[] type = new byte[1 << 12];
        boolean[] valid = new boolean[1 << 12];
        List<String> shape = new ArrayList<>(), sig = new ArrayList<>(), pays = new ArrayList<>(), late = new ArrayList<>(),
                outage = new ArrayList<>();
        long nShape = 0, nForged = 0, nPays = 0, nLate = 0, nOutage = 0;
        List<String> types = List.of(RawModule.TYPES);
        try (TsvReader r = TsvReader.open(dir.resolve("payment_webhooks.tsv.gz"))) {
            int cEv = r.col("event_id"), cT = r.col("event_type"), cP = r.col("payment_id"), cO = r.col("order_id"),
                    cA = r.col("attempt"), cS = r.col("sent_at"), cR = r.col("received_at"), cRm = r.col("received_ms"),
                    cC = r.col("response_code"), cSig = r.col("signature"), cK = r.col("amount_kop"), cB = r.col("body");
            while (r.next()) {
                if (n == ev.length) {
                    int c2 = n * 2;
                    ev = Arrays.copyOf(ev, c2);
                    body = Arrays.copyOf(body, c2);
                    recv = Arrays.copyOf(recv, c2);
                    attempt = Arrays.copyOf(attempt, c2);
                    pay = Arrays.copyOf(pay, c2);
                    code = Arrays.copyOf(code, c2);
                    type = Arrays.copyOf(type, c2);
                    valid = Arrays.copyOf(valid, c2);
                }
                String eventId = r.get(cEv), b = r.get(cB), signature = r.get(cSig);
                long sent = r.getLong(cS);
                int p = r.getInt(cP);
                byte ty = (byte) types.indexOf(r.get(cT));
                ev[n] = Cdc.h64(eventId);
                body[n] = Cdc.h64(b);
                recv[n] = r.getLong(cR) * 1000 + r.getInt(cRm);
                attempt[n] = r.getInt(cA);
                pay[n] = p;
                code[n] = r.getInt(cC);
                type[n] = ty;
                Map<?, ?> m = (Map<?, ?>) Json.parse(b);
                Map<?, ?> obj = (Map<?, ?>) ((Map<?, ?>) m.get("data")).get("object");
                Map<?, ?> meta = (Map<?, ?>) obj.get("metadata");
                if ((!eventId.equals(m.get("id")) || !r.get(cT).equals(m.get("type")) || !Long.valueOf(p).equals(meta.get("payment_id"))
                        || !Long.valueOf(r.getLong(cO)).equals(meta.get("order_id")) || !Long.valueOf(r.getLong(cK)).equals(obj.get("amount"))
                        || !signature.startsWith("t=" + sent + ",v1=")) && nShape++ < 5) {
                    shape.add("доставка " + r.get(0) + ": тело или подпись не как поля строки");
                }
                valid[n] = signature.equals(RawModule.signature(RawModule.SECRET, sent, b));
                if (!valid[n]) {
                    nForged++;
                    if (ty != RawModule.E_SUCCEEDED || status[p] != Gateway.FAILED) sig.add("подпись не сходится у доставки " + r.get(0));
                } else {
                    boolean ok = order[p] == r.getLong(cO) && kop[p] == r.getLong(cK) && switch (ty) {
                        case RawModule.E_AUTHORIZED -> status[p] == Gateway.AUTHORIZED || status[p] == Gateway.SUCCEEDED;
                        case RawModule.E_SUCCEEDED -> status[p] == Gateway.SUCCEEDED;
                        case RawModule.E_FAILED -> status[p] == Gateway.FAILED;
                        case RawModule.E_REFUNDED -> status[p] == Gateway.REFUNDED;
                        default -> status[p] == Gateway.CANCELLED;
                    };
                    if (!ok && nPays++ < 5) pays.add("доставка " + r.get(0) + ": событие не как платёж " + p);
                    if (ty == RawModule.E_SUCCEEDED && (sent < at[p] || recv[n] > (at[p] + RawModule.RETRY_FOR + 60) * 1000)
                            && nLate++ < 5) {
                        late.add("доставка " + r.get(0) + ": succeeded раньше платежа или позже трёх суток");
                    }
                    if (sent >= o0 && sent < o1 && code[n] < 500 && nOutage++ < 5) outage.add("доставка " + r.get(0) + ": 2xx в отказ приёмника");
                }
                n++;
            }
        }
        long planted = ctx.planted().count("webhook_forged");
        report.expectNone("raw: тело и подпись — как поля строки", nShape, shape, "доставок " + n);
        report.expect("raw: подпись сходится у всех, кроме заложенных подделок («успех» неуспешного платежа)",
                sig.isEmpty() && nForged == planted, "не сходится " + nForged + ", заложено " + planted + (sig.isEmpty() ? "" : "; " + sig.getFirst()));
        report.expectNone("raw: событие — как платёж выпуска (тип ↔ статус, сумма, заказ)", nPays, pays, "");
        report.expectNone("raw: succeeded — не раньше payments.at и не позже трёх суток", nLate, late, "");
        report.expectNone("raw: в отказ приёмника — только 5xx", nOutage, outage, Cdc.iso(o0) + " … " + Cdc.iso(o1));

        // по событиям: одно тело, попытки 1 … n по времени; дубли — повторная доставка после 2xx
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        long[] evF = ev, recvF = recv;
        Arrays.sort(idx, Comparator.<Integer>comparingLong(i -> evF[i]).thenComparingLong(i -> recvF[i]));
        List<String> seq = new ArrayList<>();
        long nSeq = 0, dups = 0, events = 0, outOfOrder = 0;
        // первые доставки authorized и succeeded по платежу (с любым ответом: в журнале приёма видно, что пришло раньше)
        Map<Integer, long[]> firsts = new java.util.HashMap<>();
        for (int a = 0; a < n; ) {
            int b = a;
            while (b < n && ev[idx[b]] == ev[idx[a]]) b++;
            events++;
            boolean got2xx = false;
            for (int j = a; j < b; j++) {
                int i = idx[j];
                if ((attempt[i] != j - a + 1 || body[i] != body[idx[a]]) && nSeq++ < 5) {
                    seq.add("событие доставки " + i + ": попытки не 1 … n или разные тела");
                }
                if (code[i] < 300) {
                    if (got2xx) dups++;
                    got2xx = true;
                }
            }
            int i0 = idx[a];
            if (valid[i0] && (type[i0] == RawModule.E_AUTHORIZED || type[i0] == RawModule.E_SUCCEEDED)) {
                long[] f = firsts.computeIfAbsent(pay[i0], x -> new long[]{-1, -1});
                f[type[i0] == RawModule.E_AUTHORIZED ? 0 : 1] = recv[i0];
            }
            a = b;
        }
        for (long[] f : firsts.values()) if (f[0] >= 0 && f[1] >= 0 && f[1] < f[0]) outOfOrder++;
        report.expectNone("raw: у события — одно тело, попытки 1 … n по времени", nSeq, seq, "событий " + events);
        double share = n == 0 ? 0 : dups / (double) n;
        boolean full = ctx.profile() == Profile.FULL;
        report.expect("raw: дубли (повтор после 2xx) — " + (full ? "1,5–2,5 % доставок" : "есть"),
                full ? share >= 0.015 && share <= 0.025 : dups > 0,
                String.format(Locale.ROOT, "дублей %d из %d доставок (%.2f %%)", dups, n, share * 100));
        long plantedLate = ctx.planted().count("webhook_succeeded_before_authorized");
        report.expect("raw: succeeded раньше authorized — видно", outOfOrder >= plantedLate && outOfOrder > 0,
                "платежей " + outOfOrder + ", заложено " + plantedLate);
    }
}
