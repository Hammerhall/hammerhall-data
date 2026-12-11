package io.hammerhall.data.bnk.changes;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.Json;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Самопроверка {@code fraud_payloads} по тексту выпуска (спецификация Р3.4, §3, §6): 1 : 1 с {@code fraud_checks};
 * столбцы — как поля тел ({@code request_id}, момент, оценка, время ответа); в запросе — перевод выпуска (вид, путь,
 * сумма, валюта, получатель), клиент и счёт отправителя, признаки — пересчёт по выпущенным таблицам ({@link Features});
 * в ответе — решение и правило проверки, оценка в диапазоне правила (отказ ⇔ 900 и выше), сигналы — по признакам,
 * срок удержания — у приостановки через двое суток после запроса, у отказа — нет.
 */
final class RawChecks {
    private RawChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        List<Features.Check> checks = Features.load(dir);
        Map<Long, Features.Check> byId = new HashMap<>();
        for (Features.Check c : checks) byId.put(c.id, c);
        List<String> cols = new ArrayList<>(), req = new ArrayList<>(), resp = new ArrayList<>();
        long nCols = 0, nReq = 0, nResp = 0, rows = 0;
        java.util.Set<Long> seen = new java.util.HashSet<>();
        try (TsvReader r = TsvReader.open(dir.resolve("fraud_payloads.tsv.gz"))) {
            int cId = r.col("fraud_check_id"), cT = r.col("transfer_id"), cR = r.col("request_id"), cAt = r.col("requested_at"),
                    cMs = r.col("requested_ms"), cL = r.col("latency_ms"), cS = r.col("score"), cQ = r.col("request"),
                    cP = r.col("response");
            while (r.next()) {
                rows++;
                long id = r.getLong(cId);
                Features.Check c = byId.get(id);
                seen.add(id);
                if (c == null) {
                    if (nCols++ < 5) cols.add("строка " + id + ": нет такой проверки");
                    continue;
                }
                Map<?, ?> q = (Map<?, ?>) Json.parse(r.get(cQ)), p = (Map<?, ?>) Json.parse(r.get(cP));
                String rid = r.get(cR);
                RawModule.Draw d = new RawModule.Draw(rid, r.getInt(cMs), r.getInt(cL), r.getInt(cS));
                if ((r.getLong(cT) != c.transfer || r.getLong(cAt) != c.createdAt || c.decidedAt != c.createdAt
                        || !rid.equals(q.get("request_id")) || !rid.equals(p.get("request_id"))
                        || !Long.valueOf(d.score()).equals(p.get("score")) || !Long.valueOf(d.latency()).equals(p.get("latency_ms")))
                        && nCols++ < 5) {
                    cols.add("проверка " + id + ": столбцы не как тела или перевод проверки");
                }
                if (!Json.compact(RawModule.request(c, d)).equals(r.get(cQ)) && nReq++ < 5) {
                    req.add("проверка " + id + ": запрос ≠ перевод, клиент, счёт и признаки выпуска");
                }
                int[] band = Features.scoreBand(c.rule);
                boolean ok = Json.compact(RawModule.response(c, d)).equals(r.get(cP)) && d.score() >= band[0]
                        && d.score() <= band[1] && (d.score() >= 900) == c.decision.equals("refuse");
                if (!ok && nResp++ < 5) resp.add("проверка " + id + ": ответ не как решение проверки (правило, оценка, сигналы, удержание)");
            }
        }
        long missing = checks.stream().filter(c -> !seen.contains(c.id)).count();
        report.expect("raw: ответ антифрода — у каждой проверки ровно один", missing == 0 && rows == checks.size(),
                "проверок " + checks.size() + ", строк " + rows + ", без ответа " + missing);
        report.expectNone("raw: столбцы — как поля тел; запрос — в момент запроса перевода (= decided_at)", nCols, cols, "");
        report.expectNone("raw: запрос — перевод, клиент, счёт выпуска и признаки — пересчёт по выпущенным таблицам", nReq, req, "");
        report.expectNone("raw: ответ — решение и правило проверки, оценка в диапазоне правила (отказ ⇔ 900+), сигналы по "
                + "признакам, удержание приостановки — двое суток", nResp, resp, "");
    }
}
