package io.hammerhall.data.hld.payroll;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Аванс и выплата за месяц и самопроверка начислений: по каждому сотруднику и месяцу «к выплате» = начислено − НДФЛ −
 * аванс (как запрос {@code pg-check.sql}), аванс не отрицателен. Начислено — все строки, кроме НДФЛ, взносов, взноса от
 * несчастных случаев, аванса и выплаты; исправление прошлого месяца — тоже начисление (со знаком).
 */
final class Payouts {
    /** Не начисление: удержание, взносы работодателя, аванс, выплата. */
    static final Set<String> NOT_ACCRUAL = Set.of("ndfl", "contributions", "injury", "advance", "payout");

    private Payouts() {
    }

    /**
     * Аванс 20-го — 40 % оклада (часов) и ночных за месяц; не отрицателен: в месяце без работы, где есть только исправление
     * переплаты прошлого месяца (база меньше нуля), аванса нет.
     */
    static long advance(long base, long nightPay, boolean due) {
        return due ? Math.max(0, Math.round((base + nightPay) * 0.4)) : 0;
    }

    /** Строки начислений сотрудника за месяц — по ходу записи (строка — как у {@code payroll_lines}). */
    static final class Check {
        // сотрудник × месяц → {начислено, НДФЛ, аванс, выплата, есть выплата, отрицательный аванс}
        private final Map<Long, long[]> sums = new HashMap<>();

        /** Строка {@code payroll_lines}: [1] сотрудник, [2] месяц, [3] вид, [7] сумма в копейках. */
        void add(Object[] line) {
            long key = ((long) (Integer) line[1] << 20) | (((LocalDate) line[2]).toEpochDay() & 0xFFFFF);
            long[] v = sums.computeIfAbsent(key, k -> new long[6]);
            String kind = (String) line[3];
            long amount = (Long) line[7];
            switch (kind) {
                case "ndfl" -> v[1] += amount;
                case "advance" -> {
                    v[2] += amount;
                    if (amount < 0) v[5] = 1;
                }
                case "payout" -> {
                    v[3] += amount;
                    v[4] = 1;
                }
                default -> {
                    if (!NOT_ACCRUAL.contains(kind)) v[0] += amount;
                }
            }
        }

        int months() {
            return sums.size();
        }

        /** Нарушения: выплата ≠ начислено − НДФЛ − аванс, отрицательный аванс (первые примеры и число). */
        List<String> violations() {
            List<String> out = new ArrayList<>();
            sums.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
                long[] v = e.getValue();
                boolean bad = (v[4] == 1 && v[3] != v[0] - v[1] - v[2]) || v[5] == 1;
                if (bad) {
                    long emp = e.getKey() >>> 20;
                    LocalDate month = LocalDate.ofEpochDay(e.getKey() & 0xFFFFF);
                    out.add("сотрудник " + emp + " " + month + ": начислено " + v[0] + ", НДФЛ " + v[1] + ", аванс " + v[2]
                            + ", к выплате " + v[3]);
                }
            });
            return out;
        }
    }
}
