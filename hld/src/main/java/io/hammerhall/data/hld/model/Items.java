package io.hammerhall.data.hld.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Статьи бюджета (БДР и БДДС) — дерево; статья — субконто строк книги ({@code gl_lines.budget_item_id}) и строка
 * бюджета. Коды стабильны, id — по порядку списка.
 */
public final class Items {
    private Items() {
    }

    /** Статья: id, родитель (0 — корень), код, название, вид (bdr_income, bdr_expense, bdds_in, bdds_out, group). */
    public record Item(int id, int parent, String code, String name, String kind) {
    }

    // код | родитель | название | вид
    private static final String TEXT = """
            BDR||Бюджет доходов и расходов|group
            BDR.I|BDR|Доходы|group
            I01|BDR.I|Выручка от продажи товаров|bdr_income
            I02|BDR.I|Вознаграждение маркетплейса|bdr_income
            I03|BDR.I|Доставка покупателям|bdr_income
            I04|BDR.I|Подписки и прокат кино|bdr_income
            I05|BDR.I|Игровые покупки|bdr_income
            I06|BDR.I|Премия покупателя и сборы аукциона|bdr_income
            I07|BDR.I|Сервисный сбор и агентское вознаграждение лиги|bdr_income
            I08|BDR.I|Права на трансляции|bdr_income
            I09|BDR.I|Процентные доходы банка|bdr_income
            I10|BDR.I|Комиссии банка: эквайринг и переводы|bdr_income
            I11|BDR.I|Комиссии биржи|bdr_income
            I12|BDR.I|Облако и доставка контента|bdr_income
            I13|BDR.I|Услуги общего центра обслуживания|bdr_income
            I14|BDR.I|Управление группой|bdr_income
            I15|BDR.I|Коды подписки «Кременъ»|bdr_income
            I16|BDR.I|Проценты, дивиденды и прочие доходы|bdr_income
            I17|BDR.I|Курсовые разницы и переоценка|bdr_income
            BDR.E|BDR|Расходы|group
            E.PAY|BDR.E|Персонал|group
            E01|E.PAY|Оклады и тарифы|bdr_expense
            E02|E.PAY|Премии|bdr_expense
            E03|E.PAY|Отпускные, больничные, компенсации|bdr_expense
            E04|E.PAY|Страховые взносы|bdr_expense
            E05|E.PAY|Договоры ГПХ|bdr_expense
            E.COST|BDR.E|Себестоимость|group
            E06|E.COST|Себестоимость товаров|bdr_expense
            E07|E.COST|Роялти и лицензии|bdr_expense
            E08|E.COST|Комиссия платформ|bdr_expense
            E09|E.COST|Хостинг и вычисления|bdr_expense
            E10|E.COST|Процентные расходы банка|bdr_expense
            E11|E.COST|Производство кино|bdr_expense
            E.OPS|BDR.E|Операционные расходы|group
            E12|E.OPS|Аренда|bdr_expense
            E13|E.OPS|Эксплуатация помещений|bdr_expense
            E14|E.OPS|Логистика: перевозчики и пункты выдачи|bdr_expense
            E15|E.OPS|Эквайринг|bdr_expense
            E16|E.OPS|Маркетинг и реклама|bdr_expense
            E17|E.OPS|Связь и программы|bdr_expense
            E18|E.OPS|Командировки|bdr_expense
            E19|E.OPS|Аудит, консалтинг, юристы|bdr_expense
            E20|E.OPS|Материалы и хозяйственные расходы|bdr_expense
            E21|E.OPS|Кешбэк клиентам банка|bdr_expense
            E22|E.OPS|Услуги общего центра обслуживания|bdr_expense
            E23|E.OPS|Управление группой|bdr_expense
            E24|E.OPS|Облако группы|bdr_expense
            E.OTH|BDR.E|Прочие|group
            E25|E.OTH|Амортизация|bdr_expense
            E26|E.OTH|Резервы под потери по ссудам|bdr_expense
            E27|E.OTH|Недостачи, списания, потери|bdr_expense
            E28|E.OTH|Проценты к уплате|bdr_expense
            E29|E.OTH|Курсовые разницы и переоценка|bdr_expense
            E30|E.OTH|Прочие расходы|bdr_expense
            E31|E.OTH|Налог на прибыль|bdr_expense
            BDDS||Бюджет движения денежных средств|group
            BDDS.IN|BDDS|Поступления|group
            C01|BDDS.IN|От покупателей и заказчиков|bdds_in
            C02|BDDS.IN|Агентские поступления (транзит)|bdds_in
            C03|BDDS.IN|Внутригрупповые поступления|bdds_in
            C04|BDDS.IN|Займы и проценты полученные|bdds_in
            C05|BDDS.IN|Дивиденды полученные|bdds_in
            BDDS.OUT|BDDS|Выплаты|group
            C11|BDDS.OUT|Поставщикам и подрядчикам|bdds_out
            C12|BDDS.OUT|Принципалам и комитентам|bdds_out
            C13|BDDS.OUT|Зарплата|bdds_out
            C14|BDDS.OUT|Налоги и взносы|bdds_out
            C15|BDDS.OUT|Внутригрупповые платежи|bdds_out
            C16|BDDS.OUT|Займы выданные и проценты уплаченные|bdds_out
            C17|BDDS.OUT|Дивиденды выплаченные|bdds_out
            C18|BDDS.OUT|Вложения во внеоборотные активы|bdds_out
            C19|BDDS.OUT|Покупка валюты|bdds_out
            """;

    private static final List<Item> ALL;
    private static final Map<String, Item> BY_CODE = new HashMap<>();

    static {
        List<Item> out = new ArrayList<>();
        Map<String, Integer> ids = new HashMap<>();
        int id = 0;
        for (String line : TEXT.strip().split("\n")) {
            String[] p = line.strip().split("\\|", -1);
            id++;
            ids.put(p[0], id);
            out.add(new Item(id, p[1].isEmpty() ? 0 : ids.get(p[1]), p[0], p[2], p[3]));
        }
        ALL = Collections.unmodifiableList(out);
        for (Item i : ALL) BY_CODE.put(i.code(), i);
    }

    public static List<Item> all() {
        return ALL;
    }

    /** id статьи по коду. */
    public static int id(String code) {
        Item i = BY_CODE.get(code);
        if (i == null) throw new IllegalArgumentException("нет статьи " + code);
        return i.id();
    }

    public static Item get(int id) {
        return ALL.get(id - 1);
    }
}
