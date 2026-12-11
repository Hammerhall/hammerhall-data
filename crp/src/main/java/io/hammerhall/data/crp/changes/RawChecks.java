package io.hammerhall.data.crp.changes;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.io.RowFormat;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.crp.world.RealFormats;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Самопроверка {@code chain_payloads} по тексту выпуска (спецификация Р3.4, §3, §6): строки — ровно запросы по
 * правилу ({@link Polls}) по выпущенным депозитам, выводам и блокам; у каждого депозита — один запрос о нём, у
 * побывавшего в блоке-сироте — ещё один, в выпавшем блоке; у каждого отправленного вывода — один; в момент
 * подтверждения — ровно N подтверждений сети и блок операции; транзакция тела — как у операции; ничего раньше
 * появления операции и после «сейчас»; адреса и хеши в телах — с {@code hammerhall} и не проходят проверку настоящих
 * форматов биткоина и эфира.
 */
final class RawChecks {
    private RawChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = RawModule.cutoff(ctx);
        Polls p = Polls.load(dir);
        List<Polls.Poll> polls = p.schedule(cutoff, ctx.stream("raw.chain_polls"));
        Fakes fakes = new Fakes(ctx.stream("raw.fakes"));
        RandomStreams.Stream body = ctx.stream("raw.chain_body");
        Table t = ctx.schema().table("chain_payloads");
        List<String> rows = new ArrayList<>(), ops = new ArrayList<>(), conf = new ArrayList<>(), time = new ArrayList<>(),
                fake = new ArrayList<>();
        long nRows = 0, nOps = 0, nConf = 0, nTime = 0, nFake = 0, n = 0, strings = 0;
        Map<Long, int[]> perOp = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("chain_payloads.tsv.gz"))) {
            int cD = r.col("deposit_id"), cW = r.col("withdrawal_id"), cTx = r.col("txid"), cAt = r.col("called_at"),
                    cC = r.col("confirmations"), cH = r.col("block_hash"), cQ = r.col("request"), cP = r.col("response");
            while (r.next()) {
                Polls.Poll q = n < polls.size() ? polls.get((int) n) : null;
                n++;
                String line = line(r, t.columns().size());
                if (q != null) {
                    Object[] want = RawModule.row(p, q, n, fakes, body);
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < want.length; i++) {
                        if (i > 0) sb.append('\t');
                        RowFormat.append(sb, t, t.columns().get(i), want[i]);
                    }
                    if (!sb.toString().equals(line) && nRows++ < 5) rows.add("строка " + n + ": не как запрос по правилу");
                } else if (nRows++ < 5) {
                    rows.add("строка " + n + ": лишняя");
                }
                boolean dep = !r.isNull(cD);
                long opId = dep ? r.getLong(cD) : r.getLong(cW);
                Polls.Op o = q != null && q.op().deposit == dep && q.op().id == opId ? q.op() : null;
                int[] c = perOp.computeIfAbsent(dep ? opId : -opId - 1, x -> new int[2]);
                boolean orphanPoll = q != null && q.kind() == Polls.ORPHAN;
                c[orphanPoll ? 1 : 0]++;
                if (o != null) {
                    String req = r.get(cQ);
                    if ((!r.get(cTx).equals(o.txid) || !req.contains("[\"" + o.txid + "\"]")) && nOps++ < 5) {
                        ops.add("строка " + n + ": транзакция не как у операции");
                    }
                    long at = r.getLong(cAt);
                    if ((at < o.start || at >= cutoff) && nTime++ < 5) time.add("строка " + n + ": запрос раньше операции или после «сейчас»");
                    if (!orphanPoll && o.confirmed != Polls.NONE && at == o.confirmed) {
                        Polls.ChainDef ch = p.chains.get(o.chain);
                        String hash = o.chain.equals("bitcoin") ? p.blocks.get(o.block).hash() : fakes.ethBlock(o.height);
                        if ((r.getInt(cC) != ch.confirmations() || !hash.equals(r.get(cH))) && nConf++ < 5) {
                            conf.add("строка " + n + ": в момент подтверждения не N подтверждений или не блок операции");
                        }
                    }
                    if (orphanPoll && (r.getInt(cC) != 1 || !p.blocks.get(o.orphan).hash().equals(r.get(cH))) && nConf++ < 5) {
                        conf.add("строка " + n + ": запрос в выпавшем блоке — не 1 подтверждение в блоке-сироте");
                    }
                }
                for (String s : List.of(r.get(cQ), r.get(cP))) {
                    List<String> found = new ArrayList<>();
                    strings(Json.parse(s), found);
                    for (String v : found) {
                        strings++;
                        boolean idLike = v.startsWith("hh1") || (v.startsWith("0x") && v.length() >= 40) || v.length() == 64;
                        if ((RealFormats.anyReal(v) || (idLike && !v.contains(Fakes.MARK))) && nFake++ < 5) {
                            fake.add("строка " + n + ": «" + v + "» — похоже на настоящий адрес или хеш");
                        }
                    }
                }
            }
        }
        long expectedOps = 0, missing = 0, orphanPolls = 0;
        for (Polls.Op o : p.ops) {
            expectedOps++;
            int[] c = perOp.get(o.deposit ? o.id : -o.id - 1);
            if (c == null || c[0] != 1) missing++;
            if (c != null) orphanPolls += c[1];
        }
        report.expectNone("raw: запросы к узлам — ровно по правилу (момент, ответ, блок, подтверждения), id — по моменту",
                nRows + (n == polls.size() ? 0 : 1), rows, "запросов " + n);
        report.expect("raw: у каждого депозита и отправленного вывода — один запрос о нём (и в выпавшем блоке — ещё один)",
                missing == 0 && n == expectedOps + orphanPolls, "операций " + expectedOps + ", без запроса или с лишним " + missing
                        + ", в выпавшем блоке " + orphanPolls);
        report.expectNone("raw: транзакция запроса — как у операции", nOps, ops, "");
        report.expectNone("raw: в момент подтверждения — N подтверждений и блок операции; в выпавшем — 1 и блок-сирота", nConf,
                conf, "");
        report.expectNone("raw: запрос — не раньше появления операции и до «сейчас»", nTime, time, "");
        report.expectNone("raw: адреса и хеши тел — с hammerhall, ни один не проходит проверку настоящих форматов", nFake,
                fake, "строк в телах проверено " + strings);
    }

    /** Строка TSV как есть (поля через TAB). */
    private static String line(TsvReader r, int cols) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cols; i++) {
            if (i > 0) sb.append('\t');
            sb.append(r.get(i));
        }
        return sb.toString();
    }

    private static void strings(Object v, List<String> out) {
        if (v instanceof String s) out.add(s);
        else if (v instanceof Map<?, ?> m) for (Object x : m.values()) strings(x, out);
        else if (v instanceof List<?> l) for (Object x : l) strings(x, out);
    }
}
