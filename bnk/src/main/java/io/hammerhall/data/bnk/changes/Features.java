package io.hammerhall.data.bnk.changes;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Проверки антифрода и признаки их переводов — по выпущенным {@code fraud_checks}, {@code transfers},
 * {@code accounts}, {@code clients}, {@code banks} и {@code account_entries}; правило одно у генератора тел и у
 * самопроверки, его повторяет запрос по таблицам выпуска ({@code pg-check.sql}). Момент запроса {@code T} —
 * {@code transfers.created_at}; счёт — счёт отправителя:
 * <ul>
 *   <li>{@code balance} — остаток счёта до запроса: {@code balance_after} последней проводки счёта с моментом раньше
 *       {@code T} (нет — 0);</li>
 *   <li>{@code incoming_p2p_24h} — исполненных входящих переводов людей ({@code kind = p2p}) на счёт с зачислением в
 *       {@code [T − 24 ч, T)};</li>
 *   <li>{@code outgoing_24h} — переводов со счёта, запрошенных в {@code [T − 24 ч, T)}, любых;</li>
 *   <li>{@code self_income_24h} — сумма исполненных поступлений ({@code kind = income}) на счёт с зачислением в
 *       {@code [T − 24 ч, T)} от самого себя: {@code external_name} = имя клиента и первая буква фамилии с точкой;</li>
 *   <li>{@code recipient_known} — был ли раньше {@code T} исполненный перевод со счёта тому же получателю
 *       ({@code external_bank} и {@code external_name});</li>
 *   <li>{@code avg_p2p_out_90d} — средняя сумма исполненных переводов людям со счёта, запрошенных в
 *       {@code [T − 90 сут, T)}, до сотых (половина — от нуля); нет таких — NULL;</li>
 *   <li>{@code account_age_days}, {@code client_tenure_days} — сутки по Москве от {@code accounts.opened_on} и
 *       {@code clients.joined_on} до суток запроса.</li>
 * </ul>
 */
final class Features {
    static final long DAY = 86_400L;

    /** Проверка и её перевод. */
    static final class Check {
        long id, transfer, client;
        String rule, decision, outcome;
        long decidedAt;
        // перевод
        String kind, rail, extBank, extName, currency, status;
        long account = -1, amount, createdAt, completedAt = -1;
        // признаки
        long balance, selfIncome, avgOut = -1;
        int incoming, outgoing, accountAge, tenure;
        boolean known;
        String bankCode;
    }

    /** Перевод, касающийся счёта проверки. */
    private record Tr(long id, boolean out, String kind, String status, long created, long completed, long amount,
                      String party) {
    }

    private Features() {
    }

    static String party(String bank, String name) {
        return bank + "|" + name;
    }

    /** Проверки выпуска {@code dir} с признаками — по возрастанию id проверки. */
    static List<Check> load(Path dir) throws IOException {
        List<Check> checks = new ArrayList<>();
        Map<Long, Check> byTransfer = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("fraud_checks.tsv.gz"))) {
            int cId = r.col("id"), cT = r.col("transfer_id"), cC = r.col("client_id"), cR = r.col("rule"),
                    cD = r.col("decision"), cAt = r.col("decided_at"), cO = r.col("outcome");
            while (r.next()) {
                Check c = new Check();
                c.id = r.getLong(cId);
                c.transfer = r.getLong(cT);
                c.client = r.getLong(cC);
                c.rule = r.get(cR);
                c.decision = r.get(cD);
                c.decidedAt = r.getLong(cAt);
                c.outcome = r.get(cO);
                checks.add(c);
                if (byTransfer.put(c.transfer, c) != null) throw new IllegalStateException("fraud_checks: перевод " + c.transfer + " дважды");
            }
        }
        checks.sort((a, b) -> Long.compare(a.id, b.id));
        if (checks.isEmpty()) return checks;
        // переводы проверок
        try (TsvReader r = TsvReader.open(dir.resolve("transfers.tsv.gz"))) {
            int cId = r.col("id"), cK = r.col("kind"), cR = r.col("rail"), cS = r.col("sender_account_id"),
                    cB = r.col("external_bank"), cN = r.col("external_name"), cA = r.col("amount"), cCur = r.col("currency"),
                    cSt = r.col("status"), cCr = r.col("created_at"), cCo = r.col("completed_at");
            while (r.next()) {
                Check c = byTransfer.get(r.getLong(cId));
                if (c == null) continue;
                c.kind = r.get(cK);
                c.rail = r.get(cR);
                c.account = r.isNull(cS) ? -1 : r.getLong(cS);
                c.extBank = r.isNull(cB) ? null : r.get(cB);
                c.extName = r.isNull(cN) ? null : r.get(cN);
                c.amount = r.getMinor(cA);
                c.currency = r.get(cCur);
                c.status = r.get(cSt);
                c.createdAt = r.getLong(cCr);
                c.completedAt = r.isNull(cCo) ? -1 : r.getLong(cCo);
            }
        }
        Map<Long, List<Check>> byAccount = new HashMap<>();
        for (Check c : checks) {
            if (c.account < 0) throw new IllegalStateException("fraud_checks " + c.id + ": у перевода нет счёта отправителя");
            byAccount.computeIfAbsent(c.account, k -> new ArrayList<>()).add(c);
        }
        // счета, клиенты, банки
        Map<Long, Integer> opened = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("accounts.tsv.gz"))) {
            int cId = r.col("id"), cO = r.col("opened_on");
            while (r.next()) {
                long id = r.getLong(cId);
                if (byAccount.containsKey(id)) opened.put(id, (int) LocalDate.parse(r.get(cO)).toEpochDay());
            }
        }
        Map<Long, Check> byClient = new HashMap<>();
        for (Check c : checks) byClient.putIfAbsent(c.client, c);
        Map<Long, String[]> client = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("clients.tsv.gz"))) {
            int cId = r.col("id"), cB = r.col("bank_id"), cJ = r.col("joined_on"), cF = r.col("first_name"), cL = r.col("last_name");
            while (r.next()) {
                long id = r.getLong(cId);
                if (!byClient.containsKey(id)) continue;
                String last = r.get(cL);
                client.put(id, new String[]{r.get(cB), r.get(cJ), r.get(cF) + " " + last.substring(0, last.offsetByCodePoints(0, 1)) + "."});
            }
        }
        Map<String, String> bankCode = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("banks.tsv.gz"))) {
            int cId = r.col("id"), cC = r.col("code");
            while (r.next()) bankCode.put(r.get(cId), r.get(cC));
        }
        // переводы счетов проверок
        Map<Long, List<Tr>> trs = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("transfers.tsv.gz"))) {
            int cId = r.col("id"), cK = r.col("kind"), cS = r.col("sender_account_id"), cRcp = r.col("recipient_account_id"),
                    cB = r.col("external_bank"), cN = r.col("external_name"), cA = r.col("amount"), cRa = r.col("recipient_amount"),
                    cSt = r.col("status"), cCr = r.col("created_at"), cCo = r.col("completed_at");
            while (r.next()) {
                long s = r.isNull(cS) ? -1 : r.getLong(cS), t = r.isNull(cRcp) ? -1 : r.getLong(cRcp);
                boolean out = byAccount.containsKey(s), in = byAccount.containsKey(t);
                if (!out && !in) continue;
                String p = party(r.isNull(cB) ? "" : r.get(cB), r.isNull(cN) ? "" : r.get(cN));
                long created = r.getLong(cCr), completed = r.isNull(cCo) ? -1 : r.getLong(cCo);
                if (out) trs.computeIfAbsent(s, k -> new ArrayList<>()).add(new Tr(r.getLong(cId), true, r.get(cK), r.get(cSt),
                        created, completed, r.getMinor(cA), p));
                if (in) trs.computeIfAbsent(t, k -> new ArrayList<>()).add(new Tr(r.getLong(cId), false, r.get(cK), r.get(cSt),
                        created, completed, r.isNull(cRa) ? r.getMinor(cA) : r.getMinor(cRa), p));
            }
        }
        // проводки счетов проверок: остаток до запроса
        Map<Long, long[]> lastBefore = new HashMap<>();
        for (Check c : checks) lastBefore.put(c.id, new long[]{Long.MIN_VALUE, 0});
        try (TsvReader r = TsvReader.open(dir.resolve("account_entries.tsv.gz"))) {
            int cAcc = r.col("account_id"), cAt = r.col("posted_at"), cBal = r.col("balance_after");
            while (r.next()) {
                List<Check> cs = byAccount.get(r.getLong(cAcc));
                if (cs == null) continue;
                long at = r.getLong(cAt);
                for (Check c : cs) {
                    long[] lb = lastBefore.get(c.id);
                    if (at < c.createdAt && at >= lb[0]) {
                        lb[0] = at;
                        lb[1] = r.getMinor(cBal);
                    }
                }
            }
        }
        for (Check c : checks) {
            c.balance = lastBefore.get(c.id)[1];
            String[] cl = client.get(c.client);
            c.bankCode = bankCode.get(cl[0]);
            int dayT = Balances.day(c.createdAt);
            c.tenure = dayT - (int) LocalDate.parse(cl[1]).toEpochDay();
            c.accountAge = dayT - opened.get(c.account);
            String self = cl[2], target = party(c.extBank == null ? "" : c.extBank, c.extName == null ? "" : c.extName);
            long t = c.createdAt, sumOut = 0;
            int nOut = 0;
            for (Tr x : trs.getOrDefault(c.account, List.of())) {
                if (x.id() == c.transfer) continue;
                boolean done = x.status().equals("completed");
                if (x.out()) {
                    if (x.created() >= t - DAY && x.created() < t) c.outgoing++;
                    if (done && x.created() < t && x.party().equals(target) && c.extName != null) c.known = true;
                    if (done && x.kind().equals("p2p") && x.created() >= t - 90 * DAY && x.created() < t) {
                        sumOut += x.amount();
                        nOut++;
                    }
                } else if (done && x.completed() >= t - DAY && x.completed() < t) {
                    if (x.kind().equals("p2p")) c.incoming++;
                    if (x.kind().equals("income") && x.party().endsWith("|" + self)) c.selfIncome += x.amount();
                }
            }
            c.avgOut = nOut == 0 ? -1 : BigDecimal.valueOf(sumOut).divide(BigDecimal.valueOf(nOut), 0, RoundingMode.HALF_UP).longValueExact();
        }
        return checks;
    }

    /** Сигналы ответа — по признакам, в постоянном порядке. */
    static List<String> signals(Check c) {
        List<String> s = new ArrayList<>();
        if (!c.known) s.add("new_recipient");
        if (c.selfIncome > 0) s.add("self_transfer_before");
        if (c.incoming >= 3) s.add("many_incoming");
        if (c.avgOut < 0) s.add("no_p2p_history");
        else if (c.amount >= 3 * c.avgOut) s.add("large_amount");
        if (c.balance > 0 && c.amount * 2 >= c.balance) s.add("drains_balance");
        return s;
    }

    /** Диапазон оценки правила: отказ — 900 и выше, приостановка — ниже. */
    static int[] scoreBand(String rule) {
        return switch (rule) {
            case "cb_base" -> new int[]{960, 1000};
            case "dropper_pattern" -> new int[]{900, 979};
            case "new_recipient_after_self", "social_engineering" -> new int[]{720, 899};
            default -> new int[]{600, 849};
        };
    }
}
