package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.ext.TsvReader;
import io.hammerhall.data.sto.orders.OrderModule;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;
import static io.hammerhall.data.core.check.Aggregate.sum;

/**
 * Вебхуки платёжного шлюза «Кременъ» за 90 суток до «сейчас» ({@code payment_webhooks}) — журнал приёма: каждая
 * доставка события шлюза с ответом приёмника. Модуль расширения: идёт после {@code orders}, берёт опубликованные
 * {@code payments} и {@code orders} из папки выпуска, потоки — {@code raw.*}.
 *
 * <ul>
 *   <li>События — по платежам карты, СБП и рассрочки ({@link Gateway}): {@code payment.authorized} и
 *       {@code payment.succeeded} у двухшаговых, {@code payment.failed}, {@code payment.refunded} (строка возврата),
 *       {@code payment.cancelled}; {@code created} тела — момент платежа.</li>
 *   <li>Доставка — через 1–3 с; ответ не 2xx — повтор через 1 мин, 5 мин, 30 мин, 2 ч, 5 ч, 10 ч … до трёх суток.
 *       Подпись — HMAC-SHA256 открытым учебным секретом {@link #SECRET} от {@code "<t>.<тело>"}, заголовок
 *       {@code t=<sent_at>,v1=<hex>}; у повтора — новая {@code t}, тело то же.</li>
 *   <li>Заложено: дубли (событие доставлено ещё раз после 2xx), {@code succeeded} раньше {@code authorized}, отказ
 *       приёмника 5xx (у полного окна — 26.08.2027 14:00–14:40 UTC), поддельные запросы — «успех» неуспешного платежа
 *       с подписью не тем ключом.</li>
 * </ul>
 */
public final class RawModule implements Module {
    public static final String NAME = "raw";
    public static final List<String> TABLES = List.of("payment_webhooks");
    /** Учебный секрет подписи вебхуков — открыт (README, SOURCE.md): им проверяют подпись. */
    public static final String SECRET = "kremen-webhook-training-secret";
    static final int WINDOW_DAYS = 90;
    static final long[] BACKOFF = {60, 300, 1800, 7200, 18_000, 36_000};
    static final long RETRY_FOR = 3 * Facts.DAY;
    static final String[] TYPES = io.hammerhall.data.sto.StoSchema.WEBHOOK_TYPES;
    static final byte E_AUTHORIZED = 0, E_SUCCEEDED = 1, E_FAILED = 2, E_REFUNDED = 3, E_CANCELLED = 4;
    static final String[] CARD_FAILS = {"card_declined", "insufficient_funds", "expired_card", "do_not_honor",
            "authentication_required"};
    static final String[] SBP_FAILS = {"bank_unavailable", "timeout", "rejected_by_bank"};

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(OrderModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    static long windowStart(long cutoff) {
        return cutoff - WINDOW_DAYS * Facts.DAY;
    }

    /** Отказ приёмника: 40 минут 5xx (у полного окна — 26.08.2027 14:00–14:40 UTC). */
    static long outageFrom(long cutoff) {
        return cutoff - 6 * Facts.DAY + 14 * Facts.HOUR;
    }

    static final long OUTAGE = 40 * Facts.MIN;

    /** Платёж через шлюз в окне. */
    record Pay(int id, int order, byte method, byte status, long amountKop, int installments, long at, long auth) {
    }

    /** Событие шлюза: платёж, тип, момент, номер события в окне, подделка. */
    record Event(Pay pay, byte type, long created, String id, boolean forged) {
    }

    /** Доставка: событие, попытка, отправлено, получено (мс), ответ. */
    record Delivery(Event ev, int attempt, long sent, long receivedMs, int code) {
    }

    static String hex(Rng r, int n) {
        StringBuilder sb = new StringBuilder(n);
        while (sb.length() < n) sb.append(String.format(java.util.Locale.ROOT, "%016x", r.nextLong()));
        return sb.substring(0, n);
    }

    static String signature(String key, long t, String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] d = mac.doFinal((t + "." + body).getBytes(StandardCharsets.UTF_8));
            return "t=" + t + ",v1=" + HexFormat.of().formatHex(d);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static long kopecks(String money) {
        return Math.abs(new java.math.BigDecimal(money).movePointRight(2).longValueExact());
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = Facts.cutoff(ctx.period()), w0 = windowStart(cutoff);
        long o0 = outageFrom(cutoff), o1 = o0 + OUTAGE;
        Gateway gw = new Gateway(ctx);
        int[] created = new int[1 << 16];
        try (TsvReader r = TsvReader.open(dir.resolve("orders.tsv.gz"))) {
            int cId = r.col("id"), cCr = r.col("created_at");
            while (r.next()) {
                int id = r.getInt(cId);
                if (id >= created.length) created = Arrays.copyOf(created, Math.max(id + 1, created.length * 2));
                created[id] = r.getInt(cCr);
            }
        }
        RandomStreams.Stream stId = ctx.stream("raw.ids"), stDel = ctx.stream("raw.delivery"), stForge = ctx.stream("raw.forged");
        List<Event> events = new ArrayList<>();
        List<Pay> failed = new ArrayList<>();
        try (TsvReader r = TsvReader.open(dir.resolve("payments.tsv.gz"))) {
            int cId = r.col("id"), cO = r.col("order_id"), cM = r.col("method"), cS = r.col("status"), cAt = r.col("at"),
                    cA = r.col("amount"), cI = r.col("installments");
            while (r.next()) {
                byte method = Gateway.method(r.get(cM));
                if (!Gateway.viaGateway(method)) continue;
                long at = r.getLong(cAt);
                if (at < w0 - Facts.HOUR || at >= cutoff) continue;
                int id = r.getInt(cId), o = r.getInt(cO);
                byte status = Gateway.status(r.get(cS));
                Pay p = new Pay(id, o, method, status, kopecks(r.get(cA)), r.getInt(cI, 0), at,
                        gw.authAt(id, method, status, at, created[o]));
                byte[] kinds = switch (status) {
                    case Gateway.SUCCEEDED -> p.auth() >= 0 ? new byte[]{E_AUTHORIZED, E_SUCCEEDED} : new byte[]{E_SUCCEEDED};
                    case Gateway.FAILED -> new byte[]{E_FAILED};
                    case Gateway.REFUNDED -> new byte[]{E_REFUNDED};
                    case Gateway.CANCELLED -> new byte[]{E_CANCELLED};
                    default -> new byte[]{E_AUTHORIZED};
                };
                for (byte k : kinds) {
                    long t = k == E_AUTHORIZED && p.auth() >= 0 ? p.auth() : at;
                    if (t < w0 || t >= cutoff) continue;
                    events.add(new Event(p, k, t, "evt_" + hex(stId.at(id, k), 24), false));
                }
                if (status == Gateway.FAILED && at >= w0) failed.add(p);
            }
        }
        // подделки: «успех» неуспешного платежа, ≈ 0,05 % доставок, не меньше трёх
        int want = Math.max(3, (int) Math.round(events.size() * 1.08 * 0.0005));
        failed.sort(Comparator.comparingLong(p -> stForge.at(p.id()).nextLong()));
        for (int i = 0; i < Math.min(want, failed.size()); i++) {
            Pay p = failed.get(i);
            Rng r = stForge.at(p.id(), 1);
            long t = p.at() + r.between(120, 1800);
            if (t >= cutoff) continue;
            events.add(new Event(p, E_SUCCEEDED, t, "evt_" + hex(r, 24), true));
            ctx.planted().add("webhook_forged", p.id());
        }

        // доставки
        List<Delivery> out = new ArrayList<>();
        int nDup = 0, nLate = 0, nOutage = 0;
        for (Event e : events) {
            Pay p = e.pay();
            Rng r = stDel.at(p.id(), e.type(), e.forged() ? 1 : 0);
            long sent = e.created() + r.between(1, 3);
            if (!e.forged() && e.type() == E_AUTHORIZED && p.status() == Gateway.SUCCEEDED && p.auth() >= 0 && r.chance(0.01)
                    && p.at() + 700 < cutoff) {
                // авторизация застряла в очереди шлюза — приходит после списания
                sent = p.at() + r.between(30, 600);
                nLate++;
                ctx.planted().add("webhook_succeeded_before_authorized", p.id());
            }
            for (int attempt = 1; ; attempt++) {
                long recv = sent * 1000 + r.between(20, 900);
                if (recv >= cutoff * 1000) break;
                int code = 200;
                if (!e.forged()) {
                    if (sent >= o0 && sent < o1) {
                        code = 503;
                        nOutage++;
                    } else if (r.chance(0.004)) {
                        code = new int[]{500, 502, 504}[r.nextInt(3)];
                    }
                }
                out.add(new Delivery(e, attempt, sent, recv, code));
                if (code == 200) {
                    if (!e.forged() && r.chance(0.02)) {
                        // шлюз не дождался подтверждения и доставил ещё раз
                        long again = sent + r.between(1, 90);
                        long recv2 = again * 1000 + r.between(20, 900);
                        if (recv2 < cutoff * 1000) {
                            out.add(new Delivery(e, attempt + 1, again, recv2, 200));
                            nDup++;
                            ctx.planted().add("webhook_duplicate", ((long) p.id() << 3) | e.type());
                        }
                    }
                    break;
                }
                long next = sent + BACKOFF[Math.min(attempt - 1, BACKOFF.length - 1)] + r.between(0, 30);
                if (next > e.created() + RETRY_FOR) break;
                sent = next;
            }
        }
        out.sort(Comparator.comparingLong(Delivery::receivedMs).thenComparing(d -> d.ev().id()).thenComparingInt(Delivery::attempt));

        TableSink sink = ctx.streamSink("payment_webhooks");
        int id = 0;
        for (Delivery d : out) {
            Event e = d.ev();
            String body = Json.compact(body(e, stDel));
            String sig = signature(e.forged() ? "test-" + SECRET : SECRET, d.sent(), body);
            sink.add(++id, e.id(), TYPES[e.type()], e.pay().id(), e.pay().order(), (short) d.attempt(), d.sent(),
                    Math.floorDiv(d.receivedMs(), 1000), (short) Math.floorMod(d.receivedMs(), 1000), (short) d.code(), sig,
                    e.pay().amountKop(), body);
        }
        ctx.close("payment_webhooks");
        ran = true;
        ctx.log("raw: платежей через шлюз — событий " + events.size() + ", доставок " + out.size() + " (дублей " + nDup
                + ", авторизация после списания " + nLate + ", 5xx в отказ приёмника " + nOutage + ")");
    }

    /** Тело события: как у шлюза — событие и объект платежа (или возврата) с метаданными магазина. */
    static Map<String, Object> body(Event e, RandomStreams.Stream st) {
        Pay p = e.pay();
        Map<String, Object> obj = new LinkedHashMap<>();
        Rng r = st.at(p.id(), 77);
        obj.put("id", (e.type() == E_REFUNDED ? "re_" : "pay_") + hex(r, 20));
        obj.put("object", e.type() == E_REFUNDED ? "refund" : "payment");
        obj.put("amount", p.amountKop());
        obj.put("currency", "rub");
        obj.put("method", Gateway.METHODS[p.method()]);
        obj.put("installments", p.installments() > 0 ? (Object) (long) p.installments() : null);
        obj.put("status", switch (e.type()) {
            case E_AUTHORIZED -> "authorized";
            case E_SUCCEEDED -> "succeeded";
            case E_FAILED -> "failed";
            case E_REFUNDED -> "refunded";
            default -> "cancelled";
        });
        if (e.type() == E_FAILED) {
            String[] codes = p.method() == Gateway.SBP ? SBP_FAILS : CARD_FAILS;
            obj.put("failure_code", codes[r.nextInt(codes.length)]);
        }
        obj.put("created", p.auth() >= 0 && e.type() != E_REFUNDED ? p.auth() : p.at());
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("payment_id", (long) p.id());
        meta.put("order_id", (long) p.order());
        obj.put("metadata", meta);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("object", obj);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("object", "event");
        m.put("type", TYPES[e.type()]);
        m.put("created", e.created());
        m.put("livemode", true);
        m.put("api_version", "2027-03-01");
        m.put("data", data);
        return m;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("raw: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            RawChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("raw: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(countEq("payment_webhooks", "event_type", "payment.succeeded"),
                countEq("payment_webhooks", "event_type", "payment.authorized"),
                countEq("payment_webhooks", "event_type", "payment.refunded"),
                countEq("payment_webhooks", "response_code", "200"), countEq("payment_webhooks", "response_code", "503"),
                max("payment_webhooks", "attempt"), sum("payment_webhooks", "amount_kop"),
                min("payment_webhooks", "received_at"), max("payment_webhooks", "received_at"));
    }
}
