package io.hammerhall.data.auc.slice;

import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;

import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Особые случаи среза мира у «Дома Одина» (роли — {@code auc/slice-roles.csv}). Генератор набора эти правила не
 * зовёт: файлы выпуска не меняются.
 *
 * <ul>
 *   <li>{@code Visits} — визит клиента — его; визит без входа на устройстве, с которого входил клиент (по визитам
 *       {@code full}), — свой, если хоть один клиент этого устройства — зерно; визит без входа с устройства, на
 *       котором клиентов не было (анонимный посетитель), — жребием устройства {@code slice.auc.visitors};</li>
 *   <li>{@code VisitEvents} — событие своего визита; у визита анонимного посетителя событие с лотом — отложено
 *       ({@code deferred}): ядро берёт его после замыкания касаний, если лот уже в срезе своим или касанием (ссылка
 *       {@code if_kept} файла ролей), касания лота анонимный просмотр не тянет; счёт отброшенных — в {@code slice.json};</li>
 *   <li>{@code Outbox} — запись outbox торгов — за строкой своего агрегата: {@code aggregatetype} (lot, bid,
 *       invoice, payment) называет таблицу, {@code aggregateid} — её id текстом. Агрегат, пришедший в срез только
 *       касанием, своих записей не тянет (касание — без жизни).</li>
 * </ul>
 */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    /** Поток жребия анонимных посетителей (вне истины людей): ключ — {@code fnv64} текста {@code device_key}. */
    public static final String VISITORS = "slice.auc.visitors";

    @Override
    public Map<String, SliceRule> rules() {
        Map<String, SliceRule> m = new LinkedHashMap<>();
        m.put("Visits", new Visits());
        m.put("VisitEvents", new VisitEvents());
        m.put("Outbox", new Outbox());
        return m;
    }

    /** Ключ устройства для множеств: 16 hex → 64 бита (без знака). */
    static long device(String hex) {
        return Long.parseUnsignedLong(hex, 16);
    }

    /** Визиты: клиента — по клиенту; без входа — по клиентам устройства, а с чужого клиентам устройства — жребием. */
    static final class Visits implements SliceRule {
        private OwnKeys clients;
        private Draw visitors;
        private final LongKeys clientDevices = new LongKeys(), seedDevices = new LongKeys();
        private int client, deviceKey;

        @Override
        public void bind(RuleContext ctx) {
            clients = ctx.own("clients");
            visitors = ctx.draw(VISITORS, WorldSlice.SEED);
            client = ctx.col("client_id");
            deviceKey = ctx.col("device_key");
            ctx.scan("sessions", List.of("client_id", "device_key"), v -> {
                if (v[0] == null) return;
                long d = device(v[1]);
                clientDevices.add(d);
                if (clients.contains(Long.parseLong(v[0]))) seedDevices.add(d);
            });
        }

        @Override
        public boolean keep(Row row) {
            if (!row.isNull(client)) return clients.contains(row.asLong(client));
            String hex = row.text(deviceKey);
            long d = device(hex);
            if (clientDevices.contains(d)) return seedDevices.contains(d);
            return visitors.pick(hex);
        }
    }

    /** События визитов: своего визита; у анонимного посетителя с лотом — отложено до замыкания (лот в срезе — да). */
    static final class VisitEvents implements SliceRule {
        private OwnKeys sessions;
        private final BitSet anonymous = new BitSet();
        private int session, lot;

        @Override
        public void bind(RuleContext ctx) {
            sessions = ctx.own("sessions");
            session = ctx.col("session_id");
            lot = ctx.col("lot_id");
            LongKeys clientDevices = new LongKeys();
            long[][] anon = {new long[1 << 16], new long[1 << 16]};
            int[] n = {0};
            ctx.scan("sessions", List.of("id", "client_id", "device_key"), v -> {
                long d = device(v[2]);
                if (v[1] != null) {
                    clientDevices.add(d);
                    return;
                }
                if (n[0] == anon[0].length) {
                    anon[0] = Arrays.copyOf(anon[0], n[0] * 2);
                    anon[1] = Arrays.copyOf(anon[1], n[0] * 2);
                }
                anon[0][n[0]] = Long.parseLong(v[0]);
                anon[1][n[0]++] = d;
            });
            for (int i = 0; i < n[0]; i++) {
                if (!clientDevices.contains(anon[1][i])) anonymous.set(Math.toIntExact(anon[0][i]));
            }
        }

        @Override
        public boolean keep(Row row) {
            long s = row.asLong(session);
            if (!sessions.contains(s)) return false;
            return row.isNull(lot) || !anonymous.get(Math.toIntExact(s));
        }

        @Override
        public boolean deferred(Row row) {
            long s = row.asLong(session);
            return sessions.contains(s) && !row.isNull(lot) && anonymous.get(Math.toIntExact(s));
        }
    }

    /** Outbox торгов: по агрегату. */
    static final class Outbox implements SliceRule {
        private OwnKeys lots, bids, invoices, payments;
        private int type, id;

        @Override
        public void bind(RuleContext ctx) {
            lots = ctx.own("lots");
            bids = ctx.own("bids");
            invoices = ctx.own("invoices");
            payments = ctx.own("payments");
            type = ctx.col("aggregatetype");
            id = ctx.col("aggregateid");
        }

        @Override
        public boolean keep(Row row) {
            String t = row.text(type);
            long key = Long.parseLong(row.text(id));
            return switch (t) {
                case "lot" -> lots.contains(key);
                case "bid" -> bids.contains(key);
                case "invoice" -> invoices.contains(key);
                case "payment" -> payments.contains(key);
                default -> throw new IllegalArgumentException("outbox: вид агрегата «" + t + "» — не lot, bid, invoice, payment");
            };
        }
    }
}
