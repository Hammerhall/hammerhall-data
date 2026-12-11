package io.hammerhall.data.auc.history;

import io.hammerhall.data.core.io.Json;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * События outbox за окно {@code [from, to)} — из опубликованных таблиц: события лотов ({@code lot_events}), ставки
 * ({@code bids}: принятые — {@code BidPlaced}, отклонённые — {@code BidRejected}), счета ({@code invoices}: выставлен,
 * оплачен, отменён), платежи ({@code payments}: по виду и итогу). Тело — поля строки на момент события (camelCase);
 * момент события — момент строки (у лотов и ставок — с миллисекундой).
 */
final class OutboxFacts {
    static final byte LOT = 0, BID = 1, INVOICE = 2, PAYMENT = 3;
    static final List<String> TYPES = List.of(HistoryTables.EVENT_TYPES);
    static final Map<String, String> LOT_TYPES = Map.of("published", "LotPublished", "opened", "LotOpened", "reserve_met",
            "LotReserveMet", "extended", "LotExtended", "extension_capped", "LotExtensionCapped", "fair_warning", "LotFairWarning",
            "sold", "LotSold", "bought_in", "LotBoughtIn", "withdrawn", "LotWithdrawn", "after_sale", "LotSoldAfterSale");

    /** Событие: агрегат, его id, вид события, момент (секунды), миллисекунда (−1 — у строки её нет), тело JSON. */
    record Fact(byte agg, long aggId, byte type, long at, int ms, String payload) {
    }

    private OutboxFacts() {
    }

    static String iso(long sec) {
        return Instant.ofEpochSecond(sec).toString();
    }

    static String isoMs(long sec, int ms) {
        String t = Instant.ofEpochSecond(sec).toString();
        return t.substring(0, t.length() - 1) + String.format(Locale.ROOT, ".%03dZ", ms);
    }

    private static Object num(String s) {
        return s.isEmpty() ? null : (Object) Long.parseLong(s);
    }

    private static Object str(String s) {
        return s.isEmpty() ? null : s;
    }

    private static Object moment(String s) {
        return s.isEmpty() ? null : iso(Long.parseLong(s));
    }

    private static Object bool(String s) {
        return s.isEmpty() ? null : (Object) s.equals("t");
    }

    static List<Fact> load(Path dir, long from, long to) throws IOException {
        List<Fact> out = new ArrayList<>();
        // события лотов в окне — и лоты, которых они касаются
        List<String[]> lotEvents = new ArrayList<>();
        List<String> leHeader = new ArrayList<>();
        Set<Long> lots = new HashSet<>();
        ClientHistory.lines(dir.resolve("lot_events.tsv.gz"), (h, f) -> {
            long at = Long.parseLong(f[h.indexOf("at")]);
            if (at < from || at >= to) return;
            if (leHeader.isEmpty()) leHeader.addAll(h);
            lotEvents.add(f);
            lots.add(Long.parseLong(f[h.indexOf("lot_id")]));
        });
        Map<Long, String[]> lotRow = new HashMap<>();
        List<String> lotHeader = new ArrayList<>();
        ClientHistory.lines(dir.resolve("lots.tsv.gz"), (h, f) -> {
            long id = Long.parseLong(f[h.indexOf("id")]);
            if (!lots.contains(id)) return;
            if (lotHeader.isEmpty()) lotHeader.addAll(h);
            lotRow.put(id, new String[]{f[h.indexOf("sale_id")], f[h.indexOf("lot_label")]});
        });
        for (String[] f : lotEvents) {
            List<String> h = leHeader;
            long lot = Long.parseLong(f[h.indexOf("lot_id")]);
            String[] l = lotRow.get(lot);
            long at = Long.parseLong(f[h.indexOf("at")]);
            int ms = Integer.parseInt(f[h.indexOf("at_ms")]);
            String kind = f[h.indexOf("kind")];
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("lotId", lot);
            p.put("saleId", Long.parseLong(l[0]));
            p.put("lotLabel", l[1]);
            p.put("seq", Long.parseLong(f[h.indexOf("seq")]));
            p.put("event", kind);
            p.put("at", isoMs(at, ms));
            p.put("bidId", num(f[h.indexOf("bid_id")]));
            p.put("price", str(f[h.indexOf("price")]));
            String nc = f[h.indexOf("new_close_at")];
            p.put("newCloseAt", nc.isEmpty() ? null : isoMs(Long.parseLong(nc), Integer.parseInt(f[h.indexOf("new_close_ms")])));
            p.put("staffId", num(f[h.indexOf("staff_id")]));
            out.add(new Fact(LOT, lot, (byte) TYPES.indexOf(LOT_TYPES.get(kind)), at, ms, Json.compact(p)));
        }
        ClientHistory.lines(dir.resolve("bids.tsv.gz"), (h, f) -> {
            long at = Long.parseLong(f[h.indexOf("placed_at")]);
            if (at < from || at >= to) return;
            int ms = Integer.parseInt(f[h.indexOf("placed_ms")]);
            long id = Long.parseLong(f[h.indexOf("id")]);
            boolean ok = f[h.indexOf("accepted")].equals("t");
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("bidId", id);
            p.put("lotId", Long.parseLong(f[h.indexOf("lot_id")]));
            p.put("seq", Long.parseLong(f[h.indexOf("seq")]));
            p.put("registrationId", num(f[h.indexOf("registration_id")]));
            p.put("channel", f[h.indexOf("channel")]);
            p.put("kind", f[h.indexOf("kind")]);
            p.put("bidOrderId", num(f[h.indexOf("bid_order_id")]));
            p.put("amount", f[h.indexOf("amount")]);
            p.put("accepted", ok);
            p.put("rejectReason", str(f[h.indexOf("reject_reason")]));
            p.put("extendedClose", bool(f[h.indexOf("extended_close")]));
            p.put("placedAt", isoMs(at, ms));
            out.add(new Fact(BID, id, (byte) TYPES.indexOf(ok ? "BidPlaced" : "BidRejected"), at, ms, Json.compact(p)));
        });
        ClientHistory.lines(dir.resolve("invoices.tsv.gz"), (h, f) -> {
            long id = Long.parseLong(f[h.indexOf("id")]);
            String[][] moments = {{"issued_at", "InvoiceIssued"}, {"paid_at", "InvoicePaid"}, {"cancelled_at", "InvoiceCancelled"}};
            for (String[] m : moments) {
                String v = f[h.indexOf(m[0])];
                if (v.isEmpty()) continue;
                long at = Long.parseLong(v);
                if (at < from || at >= to) continue;
                Map<String, Object> p = new LinkedHashMap<>();
                p.put("invoiceId", id);
                p.put("number", f[h.indexOf("number")]);
                p.put("clientId", Long.parseLong(f[h.indexOf("client_id")]));
                switch (m[1]) {
                    case "InvoiceIssued" -> {
                        p.put("saleId", Long.parseLong(f[h.indexOf("sale_id")]));
                        p.put("registrationId", Long.parseLong(f[h.indexOf("registration_id")]));
                        p.put("kind", f[h.indexOf("kind")]);
                        p.put("total", f[h.indexOf("total")]);
                        p.put("dueAt", moment(f[h.indexOf("due_at")]));
                        p.put("relatedInvoiceId", num(f[h.indexOf("related_invoice_id")]));
                    }
                    case "InvoiceCancelled" -> p.put("reason", str(f[h.indexOf("cancel_reason")]));
                    default -> p.put("total", f[h.indexOf("total")]);
                }
                p.put(m[0].equals("issued_at") ? "issuedAt" : m[0].equals("paid_at") ? "paidAt" : "cancelledAt", iso(at));
                out.add(new Fact(INVOICE, id, (byte) TYPES.indexOf(m[1]), at, -1, Json.compact(p)));
            }
        });
        ClientHistory.lines(dir.resolve("payments.tsv.gz"), (h, f) -> {
            long at = Long.parseLong(f[h.indexOf("at")]);
            if (at < from || at >= to) return;
            long id = Long.parseLong(f[h.indexOf("id")]);
            String kind = f[h.indexOf("kind")], status = f[h.indexOf("status")];
            String type = status.equals("failed") ? "PaymentFailed" : switch (kind) {
                case "invoice" -> "PaymentReceived";
                case "deposit" -> "DepositReceived";
                case "deposit_applied" -> "DepositApplied";
                case "deposit_refund" -> "DepositRefunded";
                case "deposit_forfeit" -> "DepositForfeited";
                case "refund" -> "RefundIssued";
                default -> "PayoutSent";
            };
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("paymentId", id);
            p.put("clientId", Long.parseLong(f[h.indexOf("client_id")]));
            p.put("kind", kind);
            p.put("method", f[h.indexOf("method")]);
            p.put("invoiceId", num(f[h.indexOf("invoice_id")]));
            p.put("registrationId", num(f[h.indexOf("registration_id")]));
            p.put("settlementId", num(f[h.indexOf("settlement_id")]));
            p.put("amount", f[h.indexOf("amount")]);
            p.put("status", status);
            p.put("failureReason", str(f[h.indexOf("failure_reason")]));
            p.put("at", iso(at));
            out.add(new Fact(PAYMENT, id, (byte) TYPES.indexOf(type), at, -1, Json.compact(p)));
        });
        return out;
    }
}
