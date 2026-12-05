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

    /** Учёт стоит в мире набора; первый вызов — создаёт. */
    public static LinkedStats of(GenContext ctx) {
        if (!ctx.has(KEY)) ctx.put(KEY, new LinkedStats());
        return ctx.get(KEY);
    }

    long[] fresh(long clientId) {
        long[] a = new long[SIZE];
        byClient.put(clientId, a);
        problems.remove(clientId);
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
        report.expectNone("linked: оплаты и возвраты «Кременъ», Movie и авиа — в банке ровно на сумму и в момент источника",
                t[EXPECTED_OK] - t[PLACED_OK], examples,
                t[PLACED_OK] + " из " + t[EXPECTED_OK] + " (пополнений перед платежом " + t[TOP_UPS] + ")");
        report.expectNone("linked: неудачные оплаты картой источника — отклонённые операции",
                t[EXPECTED_DECLINED] - t[PLACED_DECLINED], examples, t[PLACED_DECLINED] + " из " + t[EXPECTED_DECLINED]);
        report.ok("linked: не в банке по правилам",
                "вне окна или жизни клиента " + t[OUTSIDE] + ", неудачных по СБП " + t[FAILED_SBP]
                        + ", возвратов без оплаты " + t[ORPHAN_REFUND] + ", без счёта " + t[NO_ACCOUNT]);
    }
}
