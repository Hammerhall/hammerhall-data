package io.hammerhall.data.crp.changes;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Запросы наблюдателя биржи к своим узлам — по выпущенным {@code chains}, {@code assets}, {@code addresses},
 * {@code blocks}, {@code block_seen}, {@code deposits} и {@code withdrawals}; правило одно у генератора и у
 * самопроверки. Узел биржи — московский ({@code block_seen.node = msk}: по нему биржа считает подтверждения).
 * <ul>
 *   <li>депозит — запрос в момент, когда набрано N подтверждений ({@code confirmed_at}: ответ — N подтверждений, блок
 *       депозита, у ветки-сироты — её блок); не набрано к «сейчас» — последний опрос (раз в минуту) до «сейчас:
 *       подтверждений сколько есть, не в блоке — 0;</li>
 *   <li>депозит, побывавший в блоке-сироте ({@code orphaned_block_id}), — ещё запрос через секунду после того, как узел
 *       увидел сироту: 1 подтверждение в выпавшем блоке;</li>
 *   <li>отправленный вывод ({@code txid} есть) — так же: в момент подтверждения или последний опрос.</li>
 * </ul>
 * Подтверждения: у биткоина — высота последнего блока основной цепи, увиденного узлом, − высота блока + 1 (при
 * подтверждении — ровно N); у эфира — {@code eth_blockNumber} по расписанию слотов (12 с) − {@code blockNumber} + 1.
 */
final class Polls {
    static final byte DEP = 0, ORPHAN = 1, WD = 2;
    static final long NONE = Long.MIN_VALUE;

    /** Сеть: код, подтверждений, первая высота и её момент, длина слота. */
    record ChainDef(String code, int confirmations, long firstHeight, long firstAt, long blockSeconds) {
    }

    /** Блок биткоина: высота, хеш, момент, транзакций, основная цепь, когда увидел узел биржи (мс). */
    record Block(long id, long height, String hash, long minedAt, int txCount, boolean main, long seenMs) {
    }

    /** Операция: депозит или отправленный вывод (поля выпуска). */
    static final class Op {
        boolean deposit;
        long id, address, from = NONE, height = NONE, block = NONE, orphan = NONE, start, confirmed = NONE;
        String asset, chain, txid, amount, networkFee;
    }

    /** Запрос: операция, вид, момент (мс), время ответа. */
    record Poll(Op op, byte kind, long atMs, int latency) {
    }

    final Map<String, ChainDef> chains = new HashMap<>();
    final Map<String, String> assetChain = new HashMap<>();
    final Map<Long, String> addresses = new HashMap<>();
    final Map<String, String> hot = new HashMap<>();
    final Map<Long, Block> blocks = new HashMap<>();
    /** Основная цепь биткоина по моменту, когда её блок увидел узел: моменты (мс) и высоты, по возрастанию момента. */
    long[] tipAt = new long[0], tipHeight = new long[0];
    final List<Op> ops = new ArrayList<>();

    private final Map<String, String> strings = new HashMap<>();

    private Polls() {
    }

    /** Одна строка на код актива (операций — миллионы). */
    private String intern(String s) {
        return strings.computeIfAbsent(s, x -> x);
    }

    static Polls load(Path dir) throws IOException {
        Polls p = new Polls();
        try (TsvReader r = TsvReader.open(dir.resolve("chains.tsv.gz"))) {
            int cC = r.col("code"), cN = r.col("confirmations"), cH = r.col("first_height"), cA = r.col("first_block_at"),
                    cB = r.col("block_seconds");
            while (r.next()) {
                p.chains.put(r.get(cC), new ChainDef(r.get(cC), r.getInt(cN), r.getLong(cH), r.getLong(cA), r.getLong(cB)));
            }
        }
        try (TsvReader r = TsvReader.open(dir.resolve("assets.tsv.gz"))) {
            int cC = r.col("code"), cCh = r.col("chain");
            while (r.next()) if (!r.isNull(cCh)) p.assetChain.put(r.get(cC), r.get(cCh));
        }
        try (TsvReader r = TsvReader.open(dir.resolve("addresses.tsv.gz"))) {
            int cId = r.col("id"), cCh = r.col("chain"), cA = r.col("address"), cO = r.col("owner");
            while (r.next()) {
                p.addresses.put(r.getLong(cId), r.get(cA));
                if (r.is(cO, "hot")) p.hot.putIfAbsent(r.get(cCh), r.get(cA));
            }
        }
        Map<Long, Long> seen = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("block_seen.tsv.gz"))) {
            int cB = r.col("block_id"), cN = r.col("node"), cS = r.col("seen_at"), cMs = r.col("seen_ms");
            while (r.next()) if (r.is(cN, "msk")) seen.put(r.getLong(cB), r.getLong(cS) * 1000 + r.getInt(cMs));
        }
        List<Block> mains = new ArrayList<>();
        try (TsvReader r = TsvReader.open(dir.resolve("blocks.tsv.gz"))) {
            int cId = r.col("id"), cH = r.col("height"), cHash = r.col("hash"), cM = r.col("mined_at"), cT = r.col("tx_count"),
                    cMain = r.col("is_main");
            while (r.next()) {
                long id = r.getLong(cId);
                Long s = seen.get(id);
                if (s == null) throw new IllegalStateException("block_seen: узел msk не видел блок " + id);
                Block b = new Block(id, r.getLong(cH), r.get(cHash), r.getLong(cM), r.getInt(cT), r.getBool(cMain), s);
                p.blocks.put(id, b);
                if (b.main()) mains.add(b);
            }
        }
        mains.sort((a, b) -> Long.compare(a.seenMs(), b.seenMs()));
        p.tipAt = new long[mains.size()];
        p.tipHeight = new long[mains.size()];
        long best = Long.MIN_VALUE;
        for (int i = 0; i < mains.size(); i++) {
            best = Math.max(best, mains.get(i).height());
            p.tipAt[i] = mains.get(i).seenMs();
            p.tipHeight[i] = best;
        }
        try (TsvReader r = TsvReader.open(dir.resolve("deposits.tsv.gz"))) {
            int cId = r.col("id"), cAs = r.col("asset"), cA = r.col("address_id"), cF = r.col("from_address_id"),
                    cAm = r.col("amount"), cTx = r.col("txid"), cH = r.col("height"), cB = r.col("block_id"),
                    cO = r.col("orphaned_block_id"), cS = r.col("seen_at"), cC = r.col("confirmed_at");
            while (r.next()) {
                Op o = new Op();
                o.deposit = true;
                o.id = r.getLong(cId);
                o.asset = p.intern(r.get(cAs));
                o.chain = p.assetChain.get(o.asset);
                o.address = r.getLong(cA);
                o.from = r.getLong(cF);
                if (o.chain.equals("bitcoin")) o.amount = r.get(cAm);
                o.txid = r.get(cTx);
                if (!r.isNull(cH)) o.height = r.getLong(cH);
                if (!r.isNull(cB)) o.block = r.getLong(cB);
                if (!r.isNull(cO)) o.orphan = r.getLong(cO);
                o.start = r.getLong(cS);
                if (!r.isNull(cC)) o.confirmed = r.getLong(cC);
                p.ops.add(o);
            }
        }
        try (TsvReader r = TsvReader.open(dir.resolve("withdrawals.tsv.gz"))) {
            int cId = r.col("id"), cAs = r.col("asset"), cTo = r.col("to_address_id"), cAm = r.col("amount"),
                    cNf = r.col("network_fee"), cS = r.col("sent_at"), cTx = r.col("txid"), cH = r.col("height"),
                    cB = r.col("block_id"), cC = r.col("confirmed_at");
            while (r.next()) {
                if (r.isNull(cTx)) continue;
                Op o = new Op();
                o.id = r.getLong(cId);
                o.asset = p.intern(r.get(cAs));
                o.chain = p.assetChain.get(o.asset);
                o.address = r.getLong(cTo);
                if (o.chain.equals("bitcoin")) {
                    o.amount = r.get(cAm);
                    o.networkFee = r.isNull(cNf) ? null : r.get(cNf);
                }
                o.txid = r.get(cTx);
                if (!r.isNull(cH)) o.height = r.getLong(cH);
                if (!r.isNull(cB)) o.block = r.getLong(cB);
                o.start = r.getLong(cS);
                if (!r.isNull(cC)) o.confirmed = r.getLong(cC);
                p.ops.add(o);
            }
        }
        return p;
    }

    /** Запросы по правилу, по моменту (затем вид, депозит раньше вывода, id). */
    List<Poll> schedule(long cutoff, RandomStreams.Stream st) {
        List<Poll> out = new ArrayList<>();
        for (Op o : ops) {
            Rng r = st.at(o.deposit ? 0 : 1, o.id);
            long at = o.confirmed != NONE ? o.confirmed : Math.max(o.start, cutoff - 1 - r.nextInt(60));
            out.add(new Poll(o, o.deposit ? DEP : WD, at * 1000 + r.nextInt(1000), 3 + r.nextInt(78)));
            if (o.orphan != NONE) {
                long t = Math.floorDiv(blocks.get(o.orphan).seenMs(), 1000) + 1;
                if (t < cutoff && (o.confirmed == NONE || t < o.confirmed)) {
                    out.add(new Poll(o, ORPHAN, t * 1000 + r.nextInt(1000), 3 + r.nextInt(78)));
                }
            }
        }
        out.sort((x, y) -> {
            int c = Long.compare(x.atMs(), y.atMs());
            if (c == 0) c = Byte.compare(x.kind(), y.kind());
            if (c == 0) c = Long.compare(x.op().id, y.op().id);
            return c;
        });
        return out;
    }

    /** Что ответил узел: подтверждений, высота и хеш блока ({@code NONE}/null — не в блоке), момент блока. */
    record State(int confirmations, long height, String hash, long blockTime, Block block) {
    }

    /** Высота последнего блока основной цепи биткоина, увиденного узлом к моменту {@code ms}. */
    long tip(long ms) {
        int i = Arrays.binarySearch(tipAt, ms);
        i = i >= 0 ? i : -i - 2;
        while (i + 1 < tipAt.length && tipAt[i + 1] == ms) i++;
        return i < 0 ? NONE : tipHeight[i];
    }

    State state(Poll q, Fakes fakes) {
        Op o = q.op();
        ChainDef ch = chains.get(o.chain);
        if (o.chain.equals("bitcoin")) {
            if (q.kind() == ORPHAN) {
                Block b = blocks.get(o.orphan);
                return new State(1, b.height(), b.hash(), b.minedAt(), b);
            }
            if (o.block == NONE || blocks.get(o.block).seenMs() > q.atMs()) return new State(0, NONE, null, NONE, null);
            Block b = blocks.get(o.block);
            int conf = q.atMs() / 1000 == o.confirmed ? ch.confirmations()
                    : (int) Math.max(1, tip(q.atMs()) - b.height() + 1);
            return new State(conf, b.height(), b.hash(), b.minedAt(), b);
        }
        long latest = latest(ch, q.atMs() / 1000);
        if (o.height == NONE || o.height > latest) return new State(0, NONE, null, NONE, null);
        return new State((int) (latest - o.height + 1), o.height, fakes.ethBlock(o.height), ch.firstAt() + (o.height - ch.firstHeight())
                * ch.blockSeconds(), null);
    }

    /** Последний блок эфира по расписанию слотов к моменту {@code t}. */
    static long latest(ChainDef ch, long t) {
        return ch.firstHeight() + Math.floorDiv(t - ch.firstAt(), ch.blockSeconds());
    }

    static String hex(long v) {
        return "0x" + Long.toHexString(v);
    }

    /** Тело запроса: объект (биткоин) или пачка из двух вызовов (эфир). */
    Object request(Poll q, long rowId) {
        Op o = q.op();
        if (o.chain.equals("bitcoin")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("jsonrpc", "1.0");
            m.put("id", rowId);
            m.put("method", "gettransaction");
            m.put("params", List.of(o.txid));
            return m;
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("jsonrpc", "2.0");
        a.put("id", 1L);
        a.put("method", "eth_getTransactionReceipt");
        a.put("params", List.of(o.txid));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("jsonrpc", "2.0");
        b.put("id", 2L);
        b.put("method", "eth_blockNumber");
        b.put("params", List.of());
        return List.of(a, b);
    }

    static BigDecimal btc(String s) {
        return new BigDecimal(s).setScale(8, java.math.RoundingMode.UNNECESSARY);
    }

    /** Тело ответа; {@code st} — поток {@code raw.chain_body} (номер в блоке, газ). */
    Object response(Poll q, long rowId, State s, Fakes fakes, RandomStreams.Stream st) {
        Op o = q.op();
        Rng r = st.at(o.deposit ? 0 : 1, o.id, q.kind());
        if (o.chain.equals("bitcoin")) {
            BigDecimal amount = btc(o.amount);
            BigDecimal fee = o.deposit || o.networkFee == null ? null : btc(o.networkFee).negate();
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("amount", o.deposit ? amount : amount.negate());
            if (fee != null) res.put("fee", fee);
            res.put("confirmations", (long) s.confirmations());
            if (s.hash() != null) {
                res.put("blockhash", s.hash());
                res.put("blockheight", s.height());
                res.put("blockindex", (long) (1 + r.nextInt(Math.max(1, s.block().txCount() - 1))));
                res.put("blocktime", s.blockTime());
            }
            res.put("txid", o.txid);
            res.put("time", o.start);
            res.put("timereceived", o.start);
            res.put("bip125-replaceable", s.confirmations() > 0 ? "no" : "unknown");
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("address", addresses.get(o.address));
            d.put("category", o.deposit ? "receive" : "send");
            d.put("amount", o.deposit ? amount : amount.negate());
            d.put("vout", (long) r.nextInt(2));
            if (fee != null) d.put("fee", fee);
            res.put("details", List.of(d));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("result", res);
            m.put("error", null);
            m.put("id", rowId);
            return m;
        }
        ChainDef ch = chains.get(o.chain);
        boolean token = !o.asset.equals("ETH");
        Map<String, Object> receipt = null;
        if (s.hash() != null) {
            long gas = token ? 46_000 + r.nextInt(19_000) : 21_000;
            receipt = new LinkedHashMap<>();
            receipt.put("transactionHash", o.txid);
            receipt.put("transactionIndex", hex(r.nextInt(220)));
            receipt.put("blockHash", s.hash());
            receipt.put("blockNumber", hex(s.height()));
            receipt.put("from", o.deposit ? addresses.get(o.from) : hot.get(o.chain));
            receipt.put("to", token ? fakes.contract(o.asset) : addresses.get(o.address));
            receipt.put("cumulativeGasUsed", hex(gas + r.nextInt(15_000_000)));
            receipt.put("gasUsed", hex(gas));
            receipt.put("effectiveGasPrice", hex(1_000_000_000L * (2 + r.nextInt(58)) + r.nextInt(1_000_000_000)));
            receipt.put("contractAddress", null);
            receipt.put("status", "0x1");
            receipt.put("type", "0x2");
        }
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("jsonrpc", "2.0");
        a.put("id", 1L);
        a.put("result", receipt);
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("jsonrpc", "2.0");
        b.put("id", 2L);
        b.put("result", hex(latest(ch, q.atMs() / 1000)));
        return List.of(a, b);
    }

    static String method(Op o) {
        return o.chain.equals("bitcoin") ? ChangesTables.METHODS[0] : ChangesTables.METHODS[1];
    }
}
