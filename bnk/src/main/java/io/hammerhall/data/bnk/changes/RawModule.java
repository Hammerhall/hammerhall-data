package io.hammerhall.data.bnk.changes;

import io.hammerhall.data.bnk.life.LifeModule;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.money.Money;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.io.IOException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;
import static io.hammerhall.data.core.check.Aggregate.sum;

/**
 * Запросы к антифроду и его ответы ({@code fraud_payloads}) — 1 : 1 с {@code fraud_checks}. Модуль расширения: идёт
 * после {@code life}, берёт опубликованные таблицы прогона из папки выпуска, потоки — {@code raw.*}.
 *
 * <p>Запрос уходит в момент запроса перевода ({@code transfers.created_at}, он же {@code fraud_checks.decided_at}):
 * перевод (вид, путь, сумма, валюта, получатель вне банка), клиент (банк, сколько суток клиент), счёт отправителя
 * (сколько суток счёту, остаток до запроса) и признаки по выпущенным таблицам ({@link Features}). Ответ — решение
 * проверки, сработавшее правило, оценка 0–1000 в диапазоне правила (отказ — 900 и выше), сигналы по признакам, срок
 * удержания у приостановки (двое суток), время ответа. Ключевые поля тел продублированы столбцами.
 */
public final class RawModule implements Module {
    public static final String NAME = "raw";
    public static final List<String> TABLES = List.of("fraud_payloads");
    static final String RULESET = "161fz-2025.10";
    static final long HOLD = 2 * Features.DAY;

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(LifeModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    static String hex(Rng r, int n) {
        StringBuilder sb = new StringBuilder(n);
        while (sb.length() < n) sb.append(String.format(Locale.ROOT, "%016x", r.nextLong()));
        return sb.substring(0, n);
    }

    /** Момент ISO 8601 UTC с миллисекундами. */
    static String iso(long epochSecond, int ms) {
        String s = Instant.ofEpochSecond(epochSecond).toString();
        return s.substring(0, s.length() - 1) + String.format(Locale.ROOT, ".%03dZ", ms);
    }

    /** Случайное в строке проверки: номер запроса, миллисекунды, время ответа, оценка в диапазоне правила. */
    record Draw(String requestId, int ms, int latency, int score) {
    }

    static Draw draw(Features.Check c, RandomStreams.Stream st) {
        Rng r = st.at(c.id);
        String requestId = "afr-" + hex(r, 20);
        int ms = r.nextInt(1000);
        int latency = (int) Math.max(25, Math.min(1500, Math.round(r.logNormal(120, 0.5))));
        int[] band = Features.scoreBand(c.rule);
        return new Draw(requestId, ms, latency, band[0] + r.nextInt(band[1] - band[0] + 1));
    }

    /** Тело запроса: перевод, клиент, счёт, признаки. */
    static Map<String, Object> request(Features.Check c, Draw d) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("bank", c.extBank);
        recipient.put("name", c.extName);
        Map<String, Object> transfer = new LinkedHashMap<>();
        transfer.put("id", c.transfer);
        transfer.put("kind", c.kind);
        transfer.put("rail", c.rail);
        transfer.put("amount", Money.format(c.amount));
        transfer.put("currency", c.currency);
        transfer.put("recipient", recipient);
        Map<String, Object> client = new LinkedHashMap<>();
        client.put("id", c.client);
        client.put("bank", c.bankCode);
        client.put("tenure_days", (long) c.tenure);
        Map<String, Object> account = new LinkedHashMap<>();
        account.put("id", c.account);
        account.put("age_days", (long) c.accountAge);
        account.put("balance", Money.format(c.balance));
        Map<String, Object> features = new LinkedHashMap<>();
        features.put("incoming_p2p_24h", (long) c.incoming);
        features.put("outgoing_24h", (long) c.outgoing);
        features.put("self_income_24h", Money.format(c.selfIncome));
        features.put("recipient_known", c.known);
        features.put("avg_p2p_out_90d", c.avgOut < 0 ? null : Money.format(c.avgOut));
        Map<String, Object> req = new LinkedHashMap<>();
        req.put("request_id", d.requestId());
        req.put("sent_at", iso(c.createdAt, d.ms()));
        req.put("transfer", transfer);
        req.put("client", client);
        req.put("account", account);
        req.put("features", features);
        return req;
    }

    /** Тело ответа: решение, оценка, правило, сигналы, срок удержания, набор правил, время ответа. */
    static Map<String, Object> response(Features.Check c, Draw d) {
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("code", c.rule);
        rule.put("action", c.decision);
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("request_id", d.requestId());
        resp.put("decision", c.decision);
        resp.put("score", (long) d.score());
        resp.put("rules", List.of(rule));
        resp.put("signals", Features.signals(c));
        resp.put("hold_until", c.decision.equals("suspend") ? iso(c.createdAt + HOLD, d.ms()) : null);
        resp.put("ruleset", RULESET);
        resp.put("latency_ms", (long) d.latency());
        return resp;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        List<Features.Check> checks = Features.load(ctx.config().out());
        RandomStreams.Stream st = ctx.stream("raw.fraud");
        TableSink out = ctx.streamSink("fraud_payloads");
        for (Features.Check c : checks) {
            Draw d = draw(c, st);
            out.add(c.id, c.transfer, d.requestId(), c.createdAt, (short) d.ms(), d.latency(), (short) d.score(), request(c, d),
                    response(c, d));
        }
        ctx.close("fraud_payloads");
        ran = true;
        ctx.log("raw: проверок антифрода " + checks.size());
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
        return List.of(sum("fraud_payloads", "score"), sum("fraud_payloads", "latency_ms"), min("fraud_payloads", "requested_at"),
                max("fraud_payloads", "requested_at"), countEq("fraud_payloads", "score", "1000"));
    }
}
