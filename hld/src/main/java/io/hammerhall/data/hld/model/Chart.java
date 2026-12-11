package io.hammerhall.data.hld.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * План счетов группы — один на всех юрлиц (и на банк): приказ Минфина № 94н, разделы I–VIII и забалансовые, с
 * субсчетами, как в типовой конфигурации; банковские счета — субсчетами внутри плана (средства клиентов — счёт 47,
 * свободный в 94н; корреспондентский счёт — 55.31; кредиты — 58.31 и 58.32; резервы — 59.31).
 */
public final class Chart {
    private Chart() {
    }

    /**
     * Счёт плана.
     *
     * @param code    код ({@code 62.01})
     * @param parent  родитель ({@code 62}) или {@code null}
     * @param nature  active, passive, active_passive
     * @param section раздел плана: I … VIII, off_balance
     * @param sub     виды субконто 1–3 (может быть меньше)
     */
    public record Account(String code, String parent, String name, String nature, String section, List<String> sub,
                          boolean currency, boolean quantity, boolean bank, boolean postable) {
    }

    // код | название | вид (A, P, AP) | раздел | субконто через запятую | флаги: v — валютный, q — количественный, b — банк
    private static final String TEXT = """
            01|Основные средства|A|I|asset|
            01.01|Основные средства в организации|A|I|asset,cfo|
            01.09|Выбытие основных средств|A|I|asset|
            02|Амортизация основных средств|P|I|asset|
            02.01|Амортизация основных средств, учитываемых на счёте 01|P|I|asset|
            04|Нематериальные активы|A|I|asset|
            04.01|Нематериальные активы организации|A|I|asset,cfo|
            05|Амортизация нематериальных активов|P|I|asset|
            07|Оборудование к установке|A|I|prod|q
            08|Вложения во внеоборотные активы|A|I|asset|
            08.04|Приобретение основных средств|A|I|asset,cp|
            08.05|Создание нематериальных активов (собственное кино)|A|I|asset,item|
            10|Материалы|A|II|prod|q
            10.01|Сырьё и материалы|A|II|prod,cfo|q
            10.06|Прочие материалы|A|II|prod,cfo|q
            10.09|Инвентарь и хозяйственные принадлежности|A|II|prod,cfo|q
            19|НДС по приобретённым ценностям|A|II|cp,doc|
            19.01|НДС при приобретении основных средств|A|II|cp,doc|
            19.03|НДС по приобретённым материально-производственным запасам|A|II|cp,doc|
            19.04|НДС по приобретённым услугам|A|II|cp,doc|
            20|Основное производство|A|III|cfo,item|
            20.01|Основное производство|A|III|cfo,item|
            26|Общехозяйственные расходы|A|III|cfo,item|
            41|Товары|A|IV|prod|q
            41.01|Товары на складах|A|IV|prod,cfo|q
            41.02|Товары в розничной торговле|A|IV|prod,cfo|q
            44|Расходы на продажу|A|IV|cfo,item|
            44.01|Издержки обращения|A|IV|cfo,item|
            44.31|Кешбэк клиентам (банк)|A|IV|item|b
            47|Средства клиентов банка|P|V||b
            47.01|Средства клиентов — текущие счета физических лиц|P|V|item|b
            47.02|Средства клиентов — накопительные счета и вклады|P|V|item|b
            47.03|Средства клиентов — счета юрлиц группы|P|V|cp|b
            47.04|Средства клиентов — валютные счета физических лиц|P|V|item|vb
            50|Касса|A|V|item|
            50.01|Касса организации|A|V|item|
            50.31|Касса и банкоматы (банк)|A|V|item|b
            51|Расчётные счета|A|V|item|
            52|Валютные счета|A|V|item|v
            55|Специальные счета в банках|A|V|item|
            55.31|Корреспондентский счёт (банк)|A|V|item|b
            55.41|Специальный счёт биржи — рубли клиентов|A|V|item|
            57|Переводы в пути|A|V|item|
            57.03|Продажи по платёжным картам|A|V|cp|
            57.31|Внутрибанковские переводы в пути (банк)|A|V|item|b
            58|Финансовые вложения|A|V|cp|
            58.01|Паи и акции|A|V|cp|
            58.03|Предоставленные займы|A|V|cp,ct|
            58.31|Кредиты физическим лицам (банк)|A|V|item|b
            58.32|Задолженность по кредитным картам (банк)|A|V|item|b
            58.41|Цифровая валюта (собственная)|A|V|item|vq
            59|Резервы под обесценение финансовых вложений|P|V|cp|
            59.31|Резерв на возможные потери по ссудам (банк)|P|V|item|b
            60|Расчёты с поставщиками и подрядчиками|AP|VI|cp,ct,doc|
            60.01|Расчёты с поставщиками и подрядчиками|P|VI|cp,ct,doc|
            60.02|Расчёты по авансам выданным|A|VI|cp,ct,doc|
            60.21|Расчёты с поставщиками и подрядчиками (в валюте)|P|VI|cp,ct,doc|v
            62|Расчёты с покупателями и заказчиками|AP|VI|cp,ct,doc|
            62.01|Расчёты с покупателями и заказчиками|A|VI|cp,ct,doc|
            62.02|Расчёты по авансам полученным|P|VI|cp,ct,doc|
            62.21|Расчёты с покупателями и заказчиками (в валюте)|A|VI|cp,ct,doc|v
            66|Расчёты по краткосрочным кредитам и займам|P|VI|cp,ct|
            66.03|Краткосрочные займы|P|VI|cp,ct|
            66.04|Проценты по краткосрочным займам|P|VI|cp,ct|
            67|Расчёты по долгосрочным кредитам и займам|P|VI|cp,ct|
            67.03|Долгосрочные займы|P|VI|cp,ct|
            67.04|Проценты по долгосрочным займам|P|VI|cp,ct|
            68|Расчёты по налогам и сборам|AP|VI|item|
            68.01|Налог на доходы физических лиц|AP|VI|item|
            68.02|Налог на добавленную стоимость|AP|VI|item|
            68.04|Налог на прибыль|AP|VI|item|
            68.90|Единый налоговый счёт|AP|VI|item|
            69|Расчёты по социальному страхованию и обеспечению|AP|VI|item|
            69.01|Расчёты по страхованию от несчастных случаев и профзаболеваний|AP|VI|item|
            69.30|Страховые взносы по единому тарифу|AP|VI|item|
            70|Расчёты с персоналом по оплате труда|P|VI|emp|
            71|Расчёты с подотчётными лицами|AP|VI|emp|
            75|Расчёты с учредителями|AP|VI|cp|
            75.02|Расчёты по выплате доходов|P|VI|cp|
            76|Расчёты с разными дебиторами и кредиторами|AP|VI|cp,ct,doc|
            76.09|Прочие расчёты с разными дебиторами и кредиторами|AP|VI|cp,ct,doc|
            76.10|Расчёты по договорам гражданско-правового характера|P|VI|emp,ct|
            76.41|Средства клиентов биржи в рублях|P|VI|item|
            80|Уставный капитал|P|VII|cp|
            84|Нераспределённая прибыль (непокрытый убыток)|AP|VII|item|
            84.01|Прибыль, подлежащая распределению|P|VII|item|
            84.02|Убыток, подлежащий покрытию|A|VII|item|
            90|Продажи|AP|VIII|item|
            90.01|Выручка|P|VIII|item|
            90.01.1|Выручка от продажи товаров|P|VIII|item,cfo|
            90.01.2|Выручка от услуг и вознаграждения|P|VIII|item,cfo|
            90.01.3|Процентные доходы (банк)|P|VIII|item|b
            90.01.4|Комиссионные доходы|P|VIII|item,cfo|
            90.02|Себестоимость продаж|A|VIII|item|
            90.02.1|Себестоимость товаров|A|VIII|item,cfo|
            90.02.2|Себестоимость услуг|A|VIII|item,cfo|
            90.02.3|Процентные расходы (банк)|A|VIII|item|b
            90.03|Налог на добавленную стоимость|A|VIII|item|
            90.07|Расходы на продажу|A|VIII|item|
            90.08|Управленческие расходы|A|VIII|item|
            90.09|Прибыль / убыток от продаж|AP|VIII|item|
            91|Прочие доходы и расходы|AP|VIII|item|
            91.01|Прочие доходы|P|VIII|item|
            91.02|Прочие расходы|A|VIII|item|
            91.09|Сальдо прочих доходов и расходов|AP|VIII|item|
            94|Недостачи и потери от порчи ценностей|A|VIII|cfo|
            98|Доходы будущих периодов|P|VIII|cp|
            98.01|Доходы, полученные в счёт будущих периодов|P|VIII|cp|
            99|Прибыли и убытки|AP|VIII|item|
            99.01|Прибыли и убытки (кроме налога на прибыль)|AP|VIII|item|
            99.02|Налог на прибыль|AP|VIII|item|
            001|Арендованные основные средства|A|off_balance|cp|
            002|Товарно-материальные ценности, принятые на ответственное хранение|A|off_balance|cp|q
            004|Товары, принятые на комиссию|A|off_balance|cp|q
            007|Списанная в убыток задолженность неплатёжеспособных дебиторов|A|off_balance|cp|
            """;

    private static final List<Account> ALL;
    private static final Map<String, Account> BY_CODE = new HashMap<>();
    private static final Map<String, Integer> INDEX = new HashMap<>();

    static {
        List<Account> out = new ArrayList<>();
        java.util.Set<String> parents = new java.util.HashSet<>();
        List<String[]> rows = new ArrayList<>();
        for (String line : TEXT.strip().split("\n")) {
            String[] p = line.strip().split("\\|", -1);
            rows.add(p);
            String c = p[0];
            int dot = c.lastIndexOf('.');
            if (dot > 0) parents.add(c.substring(0, dot));
        }
        for (String[] p : rows) {
            String c = p[0];
            int dot = c.lastIndexOf('.');
            String parent = dot > 0 ? c.substring(0, dot) : null;
            String nature = switch (p[2]) {
                case "A" -> "active";
                case "P" -> "passive";
                default -> "active_passive";
            };
            List<String> sub = p[4].isEmpty() ? List.of() : List.of(p[4].split(","));
            String fl = p[5];
            boolean off = p[3].equals("off_balance");
            out.add(new Account(c, parent, p[1], nature, p[3], sub, fl.contains("v"), fl.contains("q"), fl.contains("b"),
                    !parents.contains(c) && !off));
        }
        ALL = Collections.unmodifiableList(out);
        for (int i = 0; i < ALL.size(); i++) {
            BY_CODE.put(ALL.get(i).code(), ALL.get(i));
            INDEX.put(ALL.get(i).code(), i);
        }
    }

    public static List<Account> all() {
        return ALL;
    }

    public static Account get(String code) {
        Account a = BY_CODE.get(code);
        if (a == null) throw new IllegalArgumentException("нет счёта " + code);
        return a;
    }

    /** Номер счёта в плане (для компактного хранения строк книги). */
    public static int index(String code) {
        Integer i = INDEX.get(code);
        if (i == null) throw new IllegalArgumentException("нет счёта " + code);
        if (!ALL.get(i).postable()) throw new IllegalArgumentException("счёт " + code + " — не для проводок (есть субсчета)");
        return i;
    }

    public static String code(int index) {
        return ALL.get(index).code();
    }

    public static int size() {
        return ALL.size();
    }

    /** Счёт результата (обнуляется закрытием): 90.xx, 91.xx, 99.xx. */
    public static boolean result(String code) {
        return code.startsWith("90") || code.startsWith("91") || code.startsWith("99");
    }

    /** Подсчёт счетов по разделам (для SOURCE.md). */
    public static Map<String, Integer> bySection() {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (Account a : ALL) m.merge(a.section(), 1, Integer::sum);
        return m;
    }
}
