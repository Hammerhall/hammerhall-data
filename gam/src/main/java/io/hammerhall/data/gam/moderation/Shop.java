package io.hammerhall.data.gam.moderation;

import io.hammerhall.data.gam.chat.Tsv;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Покупки выпуска для дел «платежи» и проверок чеков: покупки (по id − 1), предложения, из журнала кошелька — начисления
 * покупок (сколько раз и когда второе: чек, погашенный дважды), оспаривания и подарки рун. Только чтение папки выпуска.
 */
final class Shop {
    static final String[] STATUSES = {"succeeded", "failed", "refunded", "chargeback"};
    static final int SUCCEEDED = 0, FAILED = 1, REFUNDED = 2, CHARGEBACK = 3;

    int n;
    int[] player, offer;
    byte[] status;
    long[] created, completed, refunded;
    String[] number, currency, amount, method, receipt, channel;
    /** Начислений по покупке (строк журнала purchase) и момент второго (0 — нет). */
    int[] grants;
    long[] secondGrant;
    // предложения
    String[] offerKind;
    int[] offerRunes;
    /** Оспаривания по игроку: покупка, момент, остаток рун после. */
    final Map<Integer, List<long[]>> chargebacks = new HashMap<>();
    /** Подарки рун от игрока: кому, сколько, когда. */
    final Map<Integer, List<long[]>> giftsOut = new HashMap<>();
    /** Покупки игрока (номера, по id). */
    final Map<Integer, List<Integer>> byPlayer = new HashMap<>();

    static Shop read(Path dir) throws IOException {
        Shop s = new Shop();
        s.load(dir);
        return s;
    }

    private void load(Path dir) throws IOException {
        List<String[]> o = Tsv.all(dir, "offers", List.of("id", "kind", "runes"));
        offerKind = new String[o.size()];
        offerRunes = new int[o.size()];
        for (String[] x : o) {
            int k = Integer.parseInt(x[0]) - 1;
            offerKind[k] = x[1];
            offerRunes[k] = Integer.parseInt(x[2]);
        }
        List<String[]> rows = new ArrayList<>();
        List<long[]> nums = new ArrayList<>();
        Tsv.read(dir, "purchases", List.of("id", "number", "player_id", "offer_id", "channel", "currency", "amount", "method",
                "platform_receipt", "status", "created_at", "completed_at", "refunded_at"), r -> {
            if (r.num(0) != rows.size() + 1) throw new IOException("purchases: id не по порядку");
            rows.add(new String[]{r.str(1), r.str(4), r.str(5), r.str(6), r.str(7), r.isNull(8) ? null : r.str(8)});
            nums.add(new long[]{r.num(2), r.num(3), r.index(9, STATUSES), r.num(10), r.num(11), r.num(12, 0)});
        });
        n = rows.size();
        player = new int[n];
        offer = new int[n];
        status = new byte[n];
        created = new long[n];
        completed = new long[n];
        refunded = new long[n];
        number = new String[n];
        channel = new String[n];
        currency = new String[n];
        amount = new String[n];
        method = new String[n];
        receipt = new String[n];
        for (int k = 0; k < n; k++) {
            String[] f = rows.get(k);
            long[] x = nums.get(k);
            number[k] = f[0];
            channel[k] = f[1];
            currency[k] = f[2];
            amount[k] = f[3];
            method[k] = f[4];
            receipt[k] = f[5];
            player[k] = (int) x[0];
            offer[k] = (int) x[1];
            status[k] = (byte) x[2];
            created[k] = x[3];
            completed[k] = x[4];
            refunded[k] = x[5];
            byPlayer.computeIfAbsent(player[k], q -> new ArrayList<>()).add(k);
        }
        grants = new int[n];
        secondGrant = new long[n];
        Tsv.read(dir, "ledger", List.of("player_id", "currency", "amount", "reason", "ref_id", "at", "balance_after"), r -> {
            if (r.is(3, "purchase")) {
                int k = Math.toIntExact(r.num(4)) - 1;
                if (++grants[k] == 2) secondGrant[k] = r.num(5);
            } else if (r.is(3, "chargeback")) {
                chargebacks.computeIfAbsent(r.i(0), q -> new ArrayList<>()).add(new long[]{r.num(4) - 1, r.num(5), r.num(6)});
            } else if (r.is(3, "gift") && r.num(2) < 0 && r.is(1, "runes")) {
                giftsOut.computeIfAbsent(r.i(0), q -> new ArrayList<>()).add(new long[]{r.num(4), -r.num(2), r.num(5)});
            }
        });
    }

    /** Код товара платформы по предложению. */
    String product(int k, boolean camel) {
        int o = offer[k] - 1;
        String base = offerKind[o].equals("runes") ? "runes" : offerKind[o];
        String tail = offerKind[o].equals("runes") ? String.valueOf(offerRunes[o]) : String.valueOf(o + 1);
        return camel ? "vg." + base + "." + tail : "vg_" + base + "_" + tail;
    }
}
