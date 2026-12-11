package io.hammerhall.data.hld.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Строки отчётности: РСБУ (баланс и отчёт о финансовых результатах — коды строк 1110 … 2400), МСФО группы (баланс,
 * прибыль и убыток), налоговые формы (НДС, прибыль, 6-НДФЛ, РСВ — итоговыми строками); сопоставление счёт → строка.
 */
public final class Reports {
    private Reports() {
    }

    /** Строка: id, рамка, код, родитель (0 — корень), название, итог (сумма детей). */
    public record Line(int id, String framework, String code, int parent, String name, boolean total) {
    }

    // рамка | код | код родителя | название | t — итог
    private static final String TEXT = """
            ras_bs|1600||Баланс: актив|t
            ras_bs|1100|1600|Внеоборотные активы|t
            ras_bs|1110|1100|Нематериальные активы|
            ras_bs|1150|1100|Основные средства|
            ras_bs|1170|1100|Финансовые вложения|
            ras_bs|1190|1100|Прочие внеоборотные активы|
            ras_bs|1200|1600|Оборотные активы|t
            ras_bs|1210|1200|Запасы|
            ras_bs|1220|1200|НДС по приобретённым ценностям|
            ras_bs|1230|1200|Дебиторская задолженность|
            ras_bs|1240|1200|Финансовые вложения (кроме денежных эквивалентов)|
            ras_bs|1250|1200|Денежные средства и денежные эквиваленты|
            ras_bs|1260|1200|Прочие оборотные активы|
            ras_bs|1700||Баланс: пассив|t
            ras_bs|1300|1700|Капитал и резервы|t
            ras_bs|1310|1300|Уставный капитал|
            ras_bs|1370|1300|Нераспределённая прибыль (непокрытый убыток)|
            ras_bs|1400|1700|Долгосрочные обязательства|t
            ras_bs|1410|1400|Заёмные средства|
            ras_bs|1500|1700|Краткосрочные обязательства|t
            ras_bs|1510|1500|Заёмные средства|
            ras_bs|1520|1500|Кредиторская задолженность|
            ras_bs|1530|1500|Доходы будущих периодов|
            ras_bs|1550|1500|Прочие обязательства|
            ras_pl|2400||Чистая прибыль (убыток)|t
            ras_pl|2300|2400|Прибыль (убыток) до налогообложения|t
            ras_pl|2200|2300|Прибыль (убыток) от продаж|t
            ras_pl|2100|2200|Валовая прибыль (убыток)|t
            ras_pl|2110|2100|Выручка|
            ras_pl|2120|2100|Себестоимость продаж|
            ras_pl|2210|2200|Коммерческие расходы|
            ras_pl|2220|2200|Управленческие расходы|
            ras_pl|2320|2300|Проценты к получению|
            ras_pl|2330|2300|Проценты к уплате|
            ras_pl|2340|2300|Прочие доходы|
            ras_pl|2350|2300|Прочие расходы|
            ras_pl|2410|2400|Налог на прибыль|
            ifrs_bs|A||Активы|t
            ifrs_bs|A.NC|A|Внеоборотные активы|t
            ifrs_bs|A10|A.NC|Основные средства|
            ifrs_bs|A11|A.NC|Активы в форме права пользования|
            ifrs_bs|A12|A.NC|Нематериальные активы|
            ifrs_bs|A13|A.NC|Инвестиции в дочерние организации|
            ifrs_bs|A20|A.NC|Кредиты клиентам банка|
            ifrs_bs|A21|A.NC|Займы выданные|
            ifrs_bs|A.C|A|Оборотные активы|t
            ifrs_bs|A22|A.C|Цифровые активы|
            ifrs_bs|A30|A.C|Запасы|
            ifrs_bs|A31|A.C|Торговая и прочая дебиторская задолженность|
            ifrs_bs|A32|A.C|НДС к возмещению|
            ifrs_bs|A33|A.C|Налоги к возмещению|
            ifrs_bs|A40|A.C|Денежные средства|
            ifrs_bs|LE||Капитал и обязательства|t
            ifrs_bs|E|LE|Капитал|t
            ifrs_bs|E10|E|Уставный капитал|
            ifrs_bs|E20|E|Нераспределённая прибыль|
            ifrs_bs|E30|E|Неконтролирующие доли|
            ifrs_bs|L|LE|Обязательства|t
            ifrs_bs|L10|L|Средства клиентов банка|
            ifrs_bs|L11|L|Средства клиентов биржи|
            ifrs_bs|L20|L|Кредиты и займы|
            ifrs_bs|L21|L|Обязательства по аренде|
            ifrs_bs|L30|L|Торговая и прочая кредиторская задолженность|
            ifrs_bs|L31|L|Обязательства по договорам с покупателями|
            ifrs_bs|L32|L|Задолженность перед персоналом|
            ifrs_bs|L33|L|Налоги к уплате|
            ifrs_bs|L34|L|Дивиденды к уплате|
            ifrs_pl|P||Прибыль за период|t
            ifrs_pl|P10|P|Выручка|
            ifrs_pl|P20|P|Себестоимость|
            ifrs_pl|P21|P|Процентные расходы банка|
            ifrs_pl|P30|P|Коммерческие расходы|
            ifrs_pl|P31|P|Административные расходы|
            ifrs_pl|P32|P|Амортизация активов в форме права пользования|
            ifrs_pl|P40|P|Прочие доходы|
            ifrs_pl|P41|P|Прочие расходы|
            ifrs_pl|P42|P|Финансовые расходы|
            ifrs_pl|P50|P|Налог на прибыль|
            ifrs_pl|P60|P|Прибыль, приходящаяся на неконтролирующие доли|
            tax_vat|VAT||Декларация по НДС (итоги)|t
            tax_vat|VAT.010|VAT|Налоговая база по реализации|
            tax_vat|VAT.020|VAT|НДС начисленный|
            tax_vat|VAT.030|VAT|НДС к вычету|
            tax_vat|VAT.040|VAT|НДС к уплате|
            tax_profit|PRF||Декларация по налогу на прибыль (итоги)|t
            tax_profit|PRF.010|PRF|Доходы|
            tax_profit|PRF.020|PRF|Расходы|
            tax_profit|PRF.060|PRF|Налоговая база|
            tax_profit|PRF.180|PRF|Налог исчисленный|
            tax_ndfl|N6||Форма 6-НДФЛ (итоги)|t
            tax_ndfl|N6.110|N6|Начисленный доход|
            tax_ndfl|N6.140|N6|Исчисленный налог|
            tax_ndfl|N6.160|N6|Удержанный налог|
            tax_rsv|RSV||Расчёт по страховым взносам (итоги)|t
            tax_rsv|RSV.030|RSV|Выплаты в пользу физических лиц|
            tax_rsv|RSV.050|RSV|База в пределах единой предельной величины|
            tax_rsv|RSV.060|RSV|Взносы исчисленные|
            """;

    private static final List<Line> ALL;
    private static final Map<String, Line> BY_KEY = new HashMap<>();

    static {
        List<Line> out = new ArrayList<>();
        int id = 0;
        for (String l : TEXT.strip().split("\n")) {
            String[] p = l.strip().split("\\|", -1);
            id++;
            int parent = p[2].isEmpty() ? 0 : BY_KEY.get(p[0] + ":" + p[2]).id();
            Line line = new Line(id, p[0], p[1], parent, p[3], p[4].equals("t"));
            out.add(line);
            BY_KEY.put(p[0] + ":" + p[1], line);
        }
        ALL = Collections.unmodifiableList(out);
    }

    public static List<Line> all() {
        return ALL;
    }

    public static Line line(String framework, String code) {
        Line l = BY_KEY.get(framework + ":" + code);
        if (l == null) throw new IllegalArgumentException("нет строки " + framework + ":" + code);
        return l;
    }

    /** Сопоставление: счёт, рамка, при каком сальдо (debit / credit / null — при любом), строка. */
    public record Map1(String account, String framework, String balance, String line) {
    }

    /**
     * Строка РСБУ по счёту и знаку сальдо (дебет — {@code debit=true}); счета результата (90, 91, 99) — в ОФР по
     * субсчёту.
     */
    public static String ras(String acc, boolean debit) {
        if (acc.startsWith("04") || acc.startsWith("05") || acc.equals("08.05")) return "1110";
        if (acc.startsWith("01") || acc.startsWith("02") || acc.equals("08.04") || acc.equals("07")) return "1150";
        if (acc.equals("58.01") || acc.equals("58.03")) return "1170";
        if (acc.equals("58.31") || acc.equals("58.32") || acc.equals("59.31")) return "1240";
        if (acc.equals("58.41")) return "1260";
        if (acc.startsWith("10") || acc.startsWith("41") || acc.startsWith("20") || acc.startsWith("26") || acc.startsWith("44")
                || acc.equals("94")) return "1210";
        if (acc.startsWith("19")) return "1220";
        if (acc.startsWith("50") || acc.startsWith("51") || acc.startsWith("52") || acc.startsWith("55") || acc.startsWith("57")) return "1250";
        if (acc.startsWith("47")) return "1550";
        if (acc.startsWith("98")) return "1530";
        if (acc.equals("76.41")) return "1550";
        if (acc.startsWith("66")) return "1510";
        if (acc.startsWith("67")) return "1410";
        if (acc.equals("80")) return "1310";
        if (acc.startsWith("84")) return "1370";
        if (acc.startsWith("60") || acc.startsWith("62") || acc.startsWith("68") || acc.startsWith("69") || acc.equals("70")
                || acc.equals("71") || acc.startsWith("75") || acc.startsWith("76")) return debit ? "1230" : "1520";
        if (acc.startsWith("90.01.3")) return "2320";
        if (acc.startsWith("90.02.3")) return "2330";
        if (acc.startsWith("90.01") || acc.equals("90.03")) return "2110";
        if (acc.startsWith("90.02")) return "2120";
        if (acc.equals("90.07")) return "2210";
        if (acc.equals("90.08")) return "2220";
        if (acc.equals("91.01")) return "2340";
        if (acc.equals("91.02")) return "2350";
        if (acc.equals("99.02")) return "2410";
        return null;
    }

    /** Строка МСФО по счёту и знаку сальдо. */
    public static String ifrs(String acc, boolean debit) {
        if (acc.startsWith("04") || acc.startsWith("05") || acc.equals("08.05")) return "A12";
        if (acc.startsWith("01") || acc.startsWith("02") || acc.equals("08.04") || acc.equals("07")) return "A10";
        if (acc.equals("58.01")) return "A13";
        if (acc.equals("58.03")) return "A21";
        if (acc.equals("58.31") || acc.equals("58.32") || acc.equals("59.31")) return "A20";
        if (acc.equals("58.41")) return "A22";
        if (acc.startsWith("10") || acc.startsWith("41") || acc.startsWith("20") || acc.startsWith("26") || acc.startsWith("44")
                || acc.equals("94")) return "A30";
        if (acc.startsWith("19")) return "A32";
        if (acc.startsWith("50") || acc.startsWith("51") || acc.startsWith("52") || acc.startsWith("55") || acc.startsWith("57")) return "A40";
        if (acc.startsWith("47")) return "L10";
        if (acc.startsWith("98")) return "L31";
        if (acc.equals("76.41")) return "L11";
        if (acc.startsWith("66") || acc.startsWith("67")) return "L20";
        if (acc.equals("80")) return "E10";
        if (acc.startsWith("84")) return "E20";
        if (acc.equals("62.02")) return debit ? "A31" : "L31";
        if (acc.equals("70") || acc.equals("76.10")) return debit ? "A31" : "L32";
        if (acc.startsWith("68") || acc.startsWith("69")) return debit ? "A33" : "L33";
        if (acc.startsWith("75")) return debit ? "A31" : "L34";
        if (acc.startsWith("60") || acc.startsWith("62") || acc.equals("71") || acc.startsWith("76")) return debit ? "A31" : "L30";
        if (acc.startsWith("90.02.3")) return "P21";
        if (acc.startsWith("90.01") || acc.equals("90.03")) return "P10";
        if (acc.startsWith("90.02")) return "P20";
        if (acc.equals("90.07")) return "P30";
        if (acc.equals("90.08")) return "P31";
        if (acc.equals("91.01")) return "P40";
        if (acc.equals("91.02")) return "P41";
        if (acc.equals("99.02")) return "P50";
        return null;
    }

    /** Сопоставление всех счетов плана: у счетов с двусторонним сальдо — по строке на знак. */
    public static List<Map1> mapping() {
        List<Map1> out = new ArrayList<>();
        for (Chart.Account a : Chart.all()) {
            if (!a.postable() || a.code().equals("90.09") || a.code().equals("91.09") || a.code().equals("99.01")) continue;
            for (String fw : List.of("ras", "ifrs")) {
                String d = fw.equals("ras") ? ras(a.code(), true) : ifrs(a.code(), true);
                String c = fw.equals("ras") ? ras(a.code(), false) : ifrs(a.code(), false);
                if (d == null && c == null) continue;
                String f = fw.equals("ras") ? (Chart.result(a.code()) ? "ras_pl" : "ras_bs") : (Chart.result(a.code()) ? "ifrs_pl" : "ifrs_bs");
                if (d != null && d.equals(c)) out.add(new Map1(a.code(), f, null, d));
                else {
                    if (d != null) out.add(new Map1(a.code(), f, "debit", d));
                    if (c != null) out.add(new Map1(a.code(), f, "credit", c));
                }
            }
        }
        return out;
    }
}
