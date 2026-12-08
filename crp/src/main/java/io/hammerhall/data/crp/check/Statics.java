package io.hammerhall.data.crp.check;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Planted;
import io.hammerhall.data.crp.CrpInputs;
import io.hammerhall.data.crp.world.FakeIds;
import io.hammerhall.data.crp.world.RealFormats;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Проверки по таблицам выпуска без повтора во времени: одна основная цепь, сирота — от основной, наблюдение не раньше
 * блока; депозит — в основной цепи после N подтверждений (E8); адреса и хеши — с {@code hammerhall} и не проходят
 * проверку настоящих форматов; индекс — без пропусков, рубли = доллары × курс банка; связанные сделки P2P — ровно
 * переводы банка (сумма, момент, маски); P2P по валютам — реквизиты в валюте сделки, доллары и евро — только банки мира,
 * рублёвый эквивалент — по курсу банка, доли BTC и ETH и долларов с евро — в коридорах ориентира владельца; заложенное —
 * есть каждое; ничего после «сейчас»; узоры людей — в коридорах.
 */
final class Statics {
    private Statics() {
    }

    static void run(Path dir, Config cfg, Planted planted, Ref ref, CheckReport report) throws IOException {
        long now = cfg.period().nowEpoch();
        Violations v = new Violations();
        blocks(dir, v);
        Map<String, long[]> chains = chains(dir);
        deposits(dir, planted, chains, v, now);
        formats(dir, v);
        index(dir, ref, cfg, v);
        linked(dir, cfg, planted, v);
        p2pFiat(dir, cfg, v, report);
        people(dir, ref, v);
        v.report(report, "правила по таблицам (цепь, E8, адреса, индекс, связь с банком, P2P по валютам, люди)");
        planted(planted, report);
    }

    // ---------------------------------------------------------------- цепь

    private static Map<Long, long[]> blockInfo;
    private static Map<Long, Long> mainByHeight;

    private static void blocks(Path dir, Violations v) throws IOException {
        blockInfo = new HashMap<>();
        mainByHeight = new HashMap<>();
        List<long[]> rows = new ArrayList<>();
        try (Tsv t = new Tsv(dir, "blocks")) {
            int id = t.col("id"), h = t.col("height"), p = t.col("parent_id"), m = t.col("mined_at"), mn = t.col("is_main");
            while (t.next()) {
                long[] b = {t.l(id), t.l(h), t.lOr(p, 0), t.l(m), t.s(mn).equals("t") ? 1 : 0, 0};
                blockInfo.put(b[0], b);
                rows.add(b);
                if (b[4] == 1 && mainByHeight.put(b[1], b[0]) != null) v.add("цепь: два основных блока на высоте", "высота " + b[1]);
            }
        }
        long orphans = 0;
        for (long[] b : rows) {
            if (b[2] == 0) continue;
            long[] p = blockInfo.get(b[2]);
            if (p[1] != b[1] - 1) v.add("цепь: высота родителя не на 1 меньше", "блок " + b[0]);
            if (b[4] == 1 && p[4] != 1) v.add("цепь: родитель основного — сирота", "блок " + b[0]);
            if (b[4] == 0) {
                orphans++;
                long[] root = b;
                while (root[2] != 0 && blockInfo.get(root[2])[4] == 0) root = blockInfo.get(root[2]);
                if (root[2] == 0) v.add("цепь: ветка сирот без корня в основной", "блок " + b[0]);
            }
            if (p[3] > b[3]) v.add("цепь: блок раньше родителя", "блок " + b[0]);
        }
        double share = orphans / (double) rows.size();
        if (share < 0.003 || share > 0.012) v.add("цепь: доля сирот вне коридора 0,3–1,2 %", String.valueOf(share));
        try (Tsv t = new Tsv(dir, "block_seen")) {
            int b = t.col("block_id"), node = t.col("node"), s = t.col("seen_at"), ms = t.col("seen_ms");
            while (t.next()) {
                long[] bi = blockInfo.get(t.l(b));
                long seen = t.l(s) * 1000 + t.l(ms);
                if (seen < bi[3] * 1000) v.add("наблюдение блока раньше блока", "блок " + bi[0]);
                if (seen > bi[3] * 1000 + 8_000 || seen < bi[3] * 1000 + 200) v.add("наблюдение блока вне 0,2–8 с", "блок " + bi[0]);
                if (t.s(node).equals("msk")) bi[5] = t.l(s);
            }
        }
    }

    private static Map<String, long[]> chains(Path dir) throws IOException {
        Map<String, long[]> out = new HashMap<>();
        try (Tsv t = new Tsv(dir, "chains")) {
            int c = t.col("code"), bs = t.col("block_seconds"), cf = t.col("confirmations"), fh = t.col("first_height"),
                    fa = t.col("first_block_at");
            while (t.next()) out.put(t.s(c), new long[]{t.l(bs), t.l(cf), t.l(fh), t.l(fa)});
        }
        return out;
    }

    /** E8: депозит — в основной цепи, зачислен после N подтверждений (биткоин — по узлу msk, эфир — по слотам). */
    private static void deposits(Path dir, Planted planted, Map<String, long[]> chains, Violations v, long now) throws IOException {
        long[] btc = chains.get("bitcoin"), eth = chains.get("ethereum");
        Map<String, Integer> credits = new HashMap<>();
        try (Tsv t = new Tsv(dir, "deposits")) {
            int id = t.col("id"), as = t.col("asset"), h = t.col("height"), b = t.col("block_id"), cf = t.col("confirmed_at"),
                    cr = t.col("credited_at"), tx = t.col("txid"), seen = t.col("seen_at");
            while (t.next()) {
                long dep = t.l(id);
                if (t.l(seen) >= now) v.add("депозит после «сейчас»", "депозит " + dep);
                if (t.nul(cr)) continue;
                if (credits.merge(t.s(tx), 1, Integer::sum) > 1 && !planted.has("reorg_double_credit", dep)) {
                    v.add("один txid — два зачисления (вне заложенного)", "депозит " + dep);
                }
                long conf = t.l(cf), credited = t.l(cr);
                if (credited < conf) v.add("депозит зачислен раньше подтверждений", "депозит " + dep);
                long height = t.l(h);
                if (t.s(as).equals("BTC")) {
                    long[] bi = blockInfo.get(t.l(b));
                    boolean main = bi != null && bi[4] == 1 && bi[1] == height;
                    if (!main && !planted.has("reorg_double_credit_orphan", dep)) v.add("депозит биткоина не в основной цепи", "депозит " + dep);
                    if (main) {
                        Long nth = mainByHeight.get(height + btc[1] - 1);
                        if (nth == null || conf < blockInfo.get(nth)[5]) v.add("депозит биткоина: меньше N подтверждений (E8)", "депозит " + dep);
                    }
                } else {
                    long slotTime = eth[3] + (height + eth[1] - 1 - eth[2]) * eth[0];
                    if (conf < slotTime) v.add("депозит эфира: меньше N подтверждений (E8)", "депозит " + dep);
                }
            }
        }
    }

    // ---------------------------------------------------------------- адреса и хеши

    private static void formats(Path dir, Violations v) throws IOException {
        long n = 0;
        String[][] cols = {{"addresses", "address"}, {"deposits", "txid"}, {"withdrawals", "txid"}, {"custody_moves", "txid"},
                {"blocks", "hash"}};
        for (String[] tc : cols) {
            try (Tsv t = new Tsv(dir, tc[0])) {
                int c = t.col(tc[1]);
                while (t.next()) {
                    if (t.nul(c)) continue;
                    String s = t.s(c);
                    n++;
                    if (!s.contains(FakeIds.MARK)) v.add("адрес или хеш без hammerhall", tc[0] + "." + tc[1] + " " + s);
                    if (RealFormats.anyReal(s)) v.add("адрес или хеш проходит проверку настоящего формата", tc[0] + "." + tc[1] + " " + s);
                }
            }
        }
        if (n == 0) v.add("адресов и хешей нет", "");
    }

    // ---------------------------------------------------------------- индекс

    private static void index(Path dir, Ref ref, Config cfg, Violations v) throws IOException {
        Map<LocalDate, Long> rate = CrpInputs.load(cfg).usdRate;
        for (int a = 0; a < ref.assetCodes.size(); a++) {
            if (ref.assetCodes.get(a).equals("RUB")) continue;
            for (int k = 0; k < ref.points; k++) {
                long sec = ref.start + k * 300L;
                boolean listed = sec >= ref.listedAt[a] && sec < ref.delistedAt[a];
                if (listed != (ref.usd[a][k] != 0)) {
                    v.add("индекс: пропуск или лишняя точка", ref.assetCodes.get(a) + " " + sec);
                    continue;
                }
                if (!listed) continue;
                long r = rate.get(Ref.mskDate(sec));
                long want = new BigDecimal(BigInteger.valueOf(ref.usd[a][k]).multiply(BigInteger.valueOf(r)))
                        .divide(BigDecimal.valueOf(1_000_000L), 0, RoundingMode.HALF_UP).longValueExact();
                if (want != ref.rub[a][k]) v.add("индекс: рубли ≠ доллары × курс банка", ref.assetCodes.get(a) + " " + sec);
            }
        }
    }

    // ---------------------------------------------------------------- связь с банком

    /**
     * Сделка P2P, где у стороны реквизиты «Драупнира», — перевод банка: тот же момент (оплата = создание перевода), та же
     * сумма, счёт с той же маской, другая сторона — банк и «Имя Ф.» перевода. Кроме заложенного.
     */
    private static void linked(Path dir, Config cfg, Planted planted, Violations v) throws IOException {
        CrpInputs.Loaded in = CrpInputs.load(cfg);
        Map<Long, String[]> details = new HashMap<>();
        try (Tsv t = new Tsv(dir, "bank_details")) {
            int id = t.col("id"), b = t.col("bank_name"), m = t.col("account_mask"), h = t.col("holder_name");
            while (t.next()) details.put(t.l(id), new String[]{t.s(b), t.s(m), t.s(h)});
        }
        Map<Long, String> accMask = new HashMap<>();
        for (List<CrpInputs.Account> l : in.accounts.values()) for (CrpInputs.Account a : l) accMask.put(a.id(), a.mask());
        for (CrpInputs.Dropper d : in.droppers) for (CrpInputs.Account a : d.accounts().values()) accMask.put(a.id(), a.mask());
        Map<String, List<CrpInputs.Transfer>> byKey = new HashMap<>();
        List<CrpInputs.Transfer> all = new ArrayList<>();
        for (List<CrpInputs.Transfer> l : in.transfers.values()) all.addAll(l);
        for (CrpInputs.Dropper d : in.droppers) all.addAll(d.incoming());
        for (CrpInputs.Transfer t : all) byKey.computeIfAbsent(t.createdAt() + "|" + t.amountKop(), k -> new ArrayList<>()).add(t);
        long linked = 0, plantedSkip = 0;
        try (Tsv t = new Tsv(dir, "p2p_orders")) {
            int id = t.col("id"), bd = t.col("buyer_detail_id"), sd = t.col("seller_detail_id"), paid = t.col("paid_at"),
                    amt = t.col("amount"), fi = t.col("fiat"), as = t.col("asset");
            while (t.next()) {
                String[] b = details.get(t.l(bd)), s = details.get(t.l(sd));
                boolean homeBuyer = b[0].equals(in.homeBankName), homeSeller = s[0].equals(in.homeBankName);
                if (!homeBuyer && !homeSeller) continue;
                long dealId = t.l(id);
                if (!t.s(fi).equals("RUB") || !t.s(as).equals("USDT")) {
                    v.add("сделка с реквизитами «Драупнира» не USDT за рубли", "сделка P2P " + dealId);
                    continue;
                }
                if (planted.has("cb_base_payment", dealId) || planted.has("foreign_details", dealId)) {
                    plantedSkip++;
                    continue;
                }
                linked++;
                if (t.nul(paid)) {
                    v.add("связанная сделка без оплаты", "сделка P2P " + dealId);
                    continue;
                }
                List<CrpInputs.Transfer> cands = byKey.getOrDefault(t.l(paid) + "|" + t.u(amt, 2, 0), List.of());
                boolean found = false;
                for (CrpInputs.Transfer tr : cands) {
                    String[] home = tr.outgoing() ? b : s, ext = tr.outgoing() ? s : b;
                    boolean side = tr.outgoing() ? homeBuyer : homeSeller;
                    if (side && home[1].equals(accMask.get(tr.accountId())) && ext[0].equals(tr.externalBank())
                            && ext[2].equals(tr.externalName())) {
                        found = true;
                    }
                }
                if (!found) v.add("связанная сделка P2P ≠ переводу банка (сумма, момент, маски)", "сделка P2P " + dealId);
            }
        }
        if (linked == 0) v.add("связанных с банком сделок P2P нет", "");
        if (plantedSkip == 0) v.add("заложенных сделок с банком (cb_base_payment, foreign_details) нет", "");
    }

    // ---------------------------------------------------------------- P2P по валютам

    /**
     * Ориентир владельца 07.12 («≈»): доля сделок P2P с BTC и ETH ≈ 10–15 %, долларов с евро ≈ 5–10 %; самопроверка —
     * с допуском ±1 п. п. (перевыпуск банка сдвигает доли на десятые; вышло — README набора).
     */
    static final double[] COIN_SHARE = {9, 16}, FX_SHARE = {4, 11};

    /**
     * P2P по валютам: монета — USDT, BTC или ETH, валюта — RUB, USD или EUR (пар монета/монета нет); реквизиты — валюта
     * банка: банк мира — его валюта (banks.currency банка), иначе — рубли; объявление — реквизиты мерчанта в валюте
     * объявления; сделка — монета и валюта объявления, реквизиты сторон — в валюте сделки; рублёвый эквивалент долларов и
     * евро = сумма × курс банка дня создания по Москве (половина — вверх). Доли — в коридорах ориентира.
     */
    private static void p2pFiat(Path dir, Config cfg, Violations v, CheckReport report) throws IOException {
        CrpInputs.Loaded in = CrpInputs.load(cfg);
        Map<String, String> worldCur = new HashMap<>();
        for (CrpInputs.WorldBank b : in.worldBanks) worldCur.put(b.name(), b.currency());
        Map<Long, Long> detUser = new HashMap<>();
        Map<Long, String> detCur = new HashMap<>();
        try (Tsv t = new Tsv(dir, "bank_details")) {
            int id = t.col("id"), u = t.col("user_id"), b = t.col("bank_name"), c = t.col("currency");
            while (t.next()) {
                String cur = t.s(c), want = worldCur.getOrDefault(t.s(b), "RUB");
                if (!cur.equals(want)) v.add("реквизиты: валюта ≠ валюте банка", "реквизиты " + t.l(id));
                detUser.put(t.l(id), t.l(u));
                detCur.put(t.l(id), cur);
            }
        }
        Map<Long, String> adLine = new HashMap<>();
        try (Tsv t = new Tsv(dir, "p2p_ads")) {
            int id = t.col("id"), m = t.col("merchant_id"), as = t.col("asset"), fi = t.col("fiat"), d = t.col("bank_detail_id");
            while (t.next()) {
                String ex = "объявление P2P " + t.l(id), asset = t.s(as), fiat = t.s(fi);
                if (!coin(asset) || !fiat(fiat)) v.add("P2P: объявление не монета (USDT, BTC, ETH) за рубли, доллары или евро", ex);
                if (detUser.get(t.l(d)) != t.l(m)) v.add("P2P: реквизиты объявления — не мерчанта", ex);
                if (!fiat.equals(detCur.get(t.l(d)))) v.add("P2P: реквизиты объявления не в его валюте", ex);
                adLine.put(t.l(id), asset + "/" + fiat);
            }
        }
        long n = 0, coins = 0, fx = 0;
        try (Tsv t = new Tsv(dir, "p2p_orders")) {
            int id = t.col("id"), ad = t.col("ad_id"), as = t.col("asset"), fi = t.col("fiat"), bd = t.col("buyer_detail_id"),
                    sd = t.col("seller_detail_id"), am = t.col("amount"), ar = t.col("amount_rub"), cr = t.col("created_at");
            while (t.next()) {
                String ex = "сделка P2P " + t.l(id), asset = t.s(as), fiat = t.s(fi);
                n++;
                if (!asset.equals("USDT")) coins++;
                if (!fiat.equals("RUB")) fx++;
                if (!(asset + "/" + fiat).equals(adLine.get(t.l(ad)))) v.add("P2P: монета или валюта ≠ объявлению", ex);
                if (!fiat.equals(detCur.get(t.l(bd))) || !fiat.equals(detCur.get(t.l(sd)))) v.add("P2P: реквизиты сторон не в валюте сделки", ex);
                if (fiat.equals("RUB")) continue;
                Long rate = (fiat.equals("USD") ? in.usdRate : in.eurRate).get(Ref.mskDate(t.l(cr)));
                if (rate == null || Ref.mulDivHalfUp(t.u(am, 2, 0), rate, 1_000_000L) != t.u(ar, 2, 0)) {
                    v.add("P2P: рублёвый эквивалент ≠ сумма × курс банка дня", ex);
                }
            }
        }
        double cs = 100.0 * coins / Math.max(1, n), fs = 100.0 * fx / Math.max(1, n);
        report.expect("P2P: доля сделок с BTC и ETH — " + (int) COIN_SHARE[0] + "–" + (int) COIN_SHARE[1] + " % (ориентир владельца ±1 п. п.)",
                cs >= COIN_SHARE[0] && cs <= COIN_SHARE[1], String.format(java.util.Locale.ROOT, "%.2f %% из %d", cs, n));
        report.expect("P2P: доля сделок в долларах и евро — " + (int) FX_SHARE[0] + "–" + (int) FX_SHARE[1] + " % (ориентир владельца ±1 п. п.)",
                fs >= FX_SHARE[0] && fs <= FX_SHARE[1], String.format(java.util.Locale.ROOT, "%.2f %% из %d", fs, n));
    }

    private static boolean coin(String a) {
        return a.equals("USDT") || a.equals("BTC") || a.equals("ETH");
    }

    private static boolean fiat(String f) {
        return f.equals("RUB") || f.equals("USD") || f.equals("EUR");
    }

    // ---------------------------------------------------------------- люди

    private static void people(Path dir, Ref ref, Violations v) throws IOException {
        long persons = 0, men = 0, young = 0;
        try (Tsv t = new Tsv(dir, "users")) {
            int k = t.col("kind"), s = t.col("sex"), b = t.col("birth_date");
            while (t.next()) {
                if (!t.s(k).equals("person")) continue;
                persons++;
                if (t.s(s).equals("m")) men++;
                int age = 2026 - LocalDate.parse(t.s(b)).getYear();
                if (age >= 20 && age <= 40) young++;
            }
        }
        double m = men / (double) persons, y = young / (double) persons;
        if (m < 0.68 || m > 0.82) v.add("люди: доля мужчин вне коридора 68–82 %", String.valueOf(m));
        if (y < 0.6 || y > 0.8) v.add("люди: доля 20–40 лет вне коридора 60–80 %", String.valueOf(y));
        if (ref.users == 0) v.add("нет пользователей", "");
    }

    // ---------------------------------------------------------------- заложенное

    static final String[] PLANTED = {"wash_ring", "spoofing", "pump_dump", "limit_split", "limit_breach", "structuring",
            "foreign_details", "cb_base_payment", "fast_in_out", "reorg_double_credit", "duplicate_key", "trade_through",
            "stale_index", "depeg"};

    private static void planted(Planted p, CheckReport report) {
        List<String> missing = new ArrayList<>();
        for (String c : PLANTED) if (p.count(c) == 0) missing.add(c);
        report.expect("заложенное: каждое есть в выпуске", missing.isEmpty(), missing.isEmpty() ? "все " + PLANTED.length
                + " видов" : "нет: " + missing);
    }
}
