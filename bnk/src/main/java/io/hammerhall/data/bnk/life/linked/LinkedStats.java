package io.hammerhall.data.bnk.life.linked;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Учёт связанных платежей для самопроверки: по клиенту — сколько платежей источника, сколько легло в банк ровно (сумма и
 * момент источника), сколько не легло и почему. Запись клиента создаётся при планировании и перезаписывается в каждом
 * проходе — в итоге остаётся проход 2. Порядок {@code HashMap} на выдачу не влияет: только суммы и отсортированные
 * примеры.
 *
 * <p>Платежи игры и лиги («Вигрид», «Девять миров») сверяются ещё и по строкам выпуска: при планировании — какая строка
 * должна лечь (счёт, точка, вид, статус, сумма и момент источника, ключ), при записи прохода 2 — какие строки легли в
 * точках «Вигрида» и клубов лиги (их выбирают только связанные платежи); списки обязаны совпасть строка в строку.
 */
public final class LinkedStats {
    public static final Key<LinkedStats> KEY = Key.of("bnk.life.linked");

    /** Номера счётчиков клиента. */
    static final int EXPECTED_OK = 0;      // оплаты и возвраты источника в жизни клиента — должны лечь в банк
    static final int PLACED_OK = 1;        // легли одобренными (сумма и момент источника)
    static final int EXPECTED_DECLINED = 2; // неудачные оплаты картой источника — должны лечь отклонёнными
    static final int PLACED_DECLINED = 3;
    static final int OUTSIDE = 4;          // вне окна или жизни клиента — в банк не идут
    static final int FAILED_SBP = 5;       // неудачная оплата по СБП — в банке следа нет
    static final int ORPHAN_REFUND = 6;    // возврат без оплаты в банке
    static final int NO_ACCOUNT = 7;       // у клиента нет счёта
    static final int TOP_UPS = 8;          // пополнений перед платежом
    static final int SIZE = 9;

    private final Map<Long, long[]> byClient = new HashMap<>();
    private final Map<Long, List<String>> problems = new HashMap<>();
    /** Игра и лига: строки, которые должны лечь (по клиенту, последний проход), и легшие в их точках (проход 2). */
    private final Map<Long, List<String>> expected = new HashMap<>();
    private final List<String> written = new ArrayList<>();

    /** Учёт стоит в мире набора; первый вызов — создаёт. */
    public static LinkedStats of(GenContext ctx) {
        if (!ctx.has(KEY)) ctx.put(KEY, new LinkedStats());
        return ctx.get(KEY);
    }

    long[] fresh(long clientId) {
        long[] a = new long[SIZE];
        byClient.put(clientId, a);
        problems.remove(clientId);
        expected.remove(clientId);
        return a;
    }

    void problem(long clientId, String what) {
        List<String> l = problems.computeIfAbsent(clientId, k -> new ArrayList<>());
        if (l.size() < 3) l.add(what);
    }

    /** Итог по всем клиентам. */
    public long[] totals() {
        long[] t = new long[SIZE];
        for (long[] a : byClient.values()) for (int i = 0; i < SIZE; i++) t[i] += a[i];
        return t;
    }

    /** Строка операции по карте в сверке игры и лиги (сумма — в сотых валюты {@code currency}). */
    public static String opRow(long accountId, long merchantId, String kind, String status, long amount, String currency,
                               String origCurrency, long at, String reference) {
        return "операция " + reference + ": счёт " + accountId + ", точка " + merchantId + ", " + kind + " " + status + ", "
                + amount + " сотых " + currency + (origCurrency == null ? "" : " (из " + origCurrency + ")") + ", в " + at;
    }

    /** Строка перевода (C2B по СБП и его возврат) в сверке игры и лиги. */
    public static String transferRow(long accountId, long merchantId, String kind, String status, long amount,
                                     String currency, long createdAt, Long completedAt, String reference) {
        return "перевод " + reference + ": счёт " + accountId + ", точка " + merchantId + ", " + kind + " " + status + ", "
                + amount + " сотых " + currency + ", в " + createdAt
                + (completedAt == null ? " (не исполнен)" : completedAt == createdAt ? "" : " (исполнен в " + completedAt + ")");
    }

    void expect(long clientId, String row) {
        expected.computeIfAbsent(clientId, k -> new ArrayList<>()).add(row);
    }

    /** Строка выпуска в точке «Вигрида» или клуба лиги (проход 2). */
    public void written(String row) {
        written.add(row);
    }

    /** Проверки для {@code LifeModule.check}. */
    public static void check(GenContext ctx, CheckReport report) {
        if (!ctx.has(KEY)) {
            report.ok("linked: связанные платежи", "у клиентов профиля связанных платежей нет");
            return;
        }
        LinkedStats s = ctx.get(KEY);
        long[] t = s.totals();
        List<String> examples = new ArrayList<>();
        for (var e : new TreeMap<>(s.problems).entrySet()) {
            for (String p : e.getValue()) if (examples.size() < 5) examples.add("клиент " + e.getKey() + ": " + p);
        }
        report.expectNone("linked: оплаты и возвраты «Кременъ», Movie, авиа, «Вигрида» и «Девяти миров» — в банке ровно "
                        + "на сумму и в момент источника",
                t[EXPECTED_OK] - t[PLACED_OK], examples,
                t[PLACED_OK] + " из " + t[EXPECTED_OK] + " (пополнений перед платежом " + t[TOP_UPS] + ")");
        report.expectNone("linked: неудачные оплаты картой источника — отклонённые операции",
                t[EXPECTED_DECLINED] - t[PLACED_DECLINED], examples, t[PLACED_DECLINED] + " из " + t[EXPECTED_DECLINED]);
        report.ok("linked: не в банке по правилам",
                "вне окна или жизни клиента " + t[OUTSIDE] + ", неудачных по СБП " + t[FAILED_SBP]
                        + ", возвратов без оплаты " + t[ORPHAN_REFUND] + ", без счёта " + t[NO_ACCOUNT]);
        // игра и лига: строки выпуска в точках «Вигрида» и клубов = ожидаемые строки связанных платежей, каждая ровно раз
        Map<String, Integer> left = new HashMap<>();
        long expectedRows = 0;
        for (List<String> l : s.expected.values()) {
            for (String x : l) {
                left.merge(x, 1, Integer::sum);
                expectedRows++;
            }
        }
        long extra = 0;
        List<String> bad = new ArrayList<>();
        List<String> extraExamples = new ArrayList<>();
        for (String w : s.written) {
            Integer k = left.get(w);
            if (k == null) {
                extra++;
                extraExamples.add(w);
            } else if (k == 1) {
                left.remove(w);
            } else {
                left.put(w, k - 1);
            }
        }
        long missing = 0;
        for (int k : left.values()) missing += k;
        java.util.Collections.sort(extraExamples);
        for (String x : extraExamples) if (bad.size() < 3) bad.add("лишняя или не такая: " + x);
        for (String x : new TreeMap<>(left).keySet()) if (bad.size() < 6) bad.add("не легла: " + x);
        report.expectNone("linked: «Вигрид» и «Девять миров» — каждая оплата, отказ и возврат источника — ровно одна строка "
                        + "в банке с суммой и моментом источника; других строк в их точках нет (платят только клиенты банка)",
                missing + extra, bad, "строк " + s.written.size() + " из " + expectedRows);
    }

    /** Сверка игры и лиги для тестов: сколько строк ожидалось и сколько легло в точках «Вигрида» и клубов. */
    public long[] auditSizes() {
        long e = 0;
        for (List<String> l : expected.values()) e += l.size();
        return new long[]{e, written.size()};
    }
}
