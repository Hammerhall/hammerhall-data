package io.hammerhall.data.hld.model;

import java.util.LinkedHashMap;
import java.util.Map;

/** Виды документов: код ({@code documents.kind}) → префикс номера в серии юрлица. */
public final class Kinds {
    private Kinds() {
    }

    public static final Map<String, String> DOCS = new LinkedHashMap<>();

    static {
        String[][] k = {
                {"opening", "ВО"}, {"sale", "РЛ"}, {"sale_b2b", "УПД"}, {"payment_in", "ПО"}, {"refund", "ВД"},
                {"customer_return", "ВП"}, {"acquiring", "ЭК"}, {"goods_receipt", "ПТ"}, {"service_receipt", "ПУ"},
                {"payment_out", "СП"}, {"agent_report", "ОА"}, {"consignor_report", "ОК"}, {"auction_invoice", "СА"},
                {"writeoff", "СТ"}, {"revenue_recognition", "ПВ"}, {"code_report", "ОКД"}, {"royalty", "РО"},
                {"production_cost", "ЗК"}, {"asset_commissioning", "ВЭ"}, {"game_sale", "ПИ"}, {"platform_report", "ОП"},
                {"ticket_order", "ЗБ"}, {"bank_day", "БД"}, {"bank_mirror", "БЮ"}, {"bank_interest", "БП"},
                {"bank_reserve", "БР"}, {"exchange_day", "БК"}, {"exchange_fiat", "БФ"}, {"ic_sale", "АВ"},
                {"ic_purchase", "ПВГ"}, {"payroll", "НЗ"}, {"payroll_payment", "ВЗ"}, {"gph_act", "АГ"},
                {"advance_report", "АО"}, {"tax_payment", "УН"}, {"depreciation", "АМ"}, {"fx_revaluation", "ПВЛ"},
                {"vat_close", "НДС"}, {"month_close", "ЗМ"}, {"year_close", "РБ"}, {"dividend", "ДВ"}, {"loan", "ЗЙ"},
                {"loan_interest", "ПЗ"}, {"manual", "ОР"}, {"correction", "КР"},
                {"currency_purchase", "ПКВ"}};
        for (String[] x : k) DOCS.put(x[0], x[1]);
    }

    public static String[] docKinds() {
        return DOCS.keySet().toArray(new String[0]);
    }

    public static String prefix(String kind) {
        String p = DOCS.get(kind);
        if (p == null) throw new IllegalArgumentException("нет вида документа " + kind);
        return p;
    }

    /** Массовые виды — у профиля по одному или сводно за сутки. */
    public static boolean mass(String kind) {
        return switch (kind) {
            case "sale", "sale_b2b", "payment_in", "payment_out", "refund", "customer_return", "auction_invoice", "consignor_report",
                 "game_sale", "ticket_order" -> true;
            default -> false;
        };
    }
}
