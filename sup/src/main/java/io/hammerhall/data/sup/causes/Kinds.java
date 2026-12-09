package io.hammerhall.data.sup.causes;

import java.util.ArrayList;
import java.util.List;

/**
 * Виды поводов обращения — событие соседа (ключ, момент) или фон: бренд, тема, доля обратившихся (базовая доля ×
 * {@link #SCALE}), задержка обращения, каналы. Задержка — минуты: равномерно от
 * {@code delayMin} до {@code delayMax}; отрицательная — обращение раньше события (звонок о краже карты).
 */
public final class Kinds {
    /**
     * Вид повода. {@code dataset} и {@code table} — где лежит ключ события, который называет клиент (столбец ключа —
     * {@link RefKeys}): у доставки, отказа оплаты и позднего возврата денег банком — номер заказа «Кременъ», у сорванного
     * рейса — бронь. {@code chan} — веса каналов: phone, chat, email, app, messenger, form.
     */
    public record Kind(int id, String code, String brand, String category, String dataset, String table, double p,
                       double delayMin, double delayMax, double[] chan, String type, boolean proactive) {
    }

    public static final List<Kind> ALL = new ArrayList<>();
    /** Масштаб набора: множитель базовых долей обратившихся (≈ 5,1 млн обращений мира за окно). */
    public static final double SCALE = 1.5;

    private static final double[] CALL = {0.55, 0.35, 0.03, 0.05, 0.02, 0.0};
    private static final double[] CHAT = {0.30, 0.50, 0.10, 0.12, 0.08, 0.0};
    private static final double[] MAIL = {0.35, 0.22, 0.32, 0.10, 0.04, 0.08};
    private static final double[] APP = {0.10, 0.30, 0.20, 0.30, 0.10, 0.0};
    private static final double[] FORM = {0.05, 0.10, 0.45, 0.05, 0.0, 0.35};

    private static int k(String code, String brand, String category, String dataset, String table, double p, double dMin,
                         double dMax, double[] chan, String type, boolean proactive) {
        double ps = p >= 0.999 ? 1.0 : Math.min(0.95, p * SCALE);
        ALL.add(new Kind(ALL.size(), code, brand, category, dataset, table, ps, dMin, dMax, chan, type, proactive));
        return ALL.size() - 1;
    }

    private static final int H = 60, D = 1440;
    // «Кременъ»
    public static final int STO_LATE = k("sto_late", "kremen", "delivery.late", "sto-data-v1", "orders", 0.18, 2 * H, 30 * H, MAIL, "question", false);
    public static final int STO_LATE_SMALL = k("sto_late_small", "kremen", "delivery.where", "sto-data-v1", "orders", 0.04, 2 * H, 20 * H, CHAT, "question", false);
    public static final int STO_LOST = k("sto_lost", "kremen", "delivery.lost", "sto-data-v1", "orders", 0.90, D, 3 * D, MAIL, "incident", false);
    public static final int STO_RETURNED = k("sto_returned", "kremen", "delivery.returned", "sto-data-v1", "orders", 0.10, D, 3 * D, MAIL, "incident", false);
    public static final int STO_PAY_FAILED = k("sto_pay_failed", "kremen", "payment.failed", "sto-data-v1", "orders", 0.06, 5, 30, CHAT, "incident", false);
    public static final int STO_CANCELLED = k("sto_cancelled", "kremen", "orders.cancelled", "sto-data-v1", "orders", 0.06, 10, 2 * D, MAIL, "question", false);
    public static final int STO_RETURN_HOW = k("sto_return_how", "kremen", "returns.how", "sto-data-v1", "returns", 0.35, -3 * D, -30, MAIL, "question", false);
    public static final int STO_RETURN_NOMONEY = k("sto_return_nomoney", "kremen", "returns.not_refunded", "sto-data-v1", "returns", 0.60, 10 * D, 14 * D, MAIL, "incident", false);
    public static final int STO_RETURN_REJECTED = k("sto_return_rejected", "kremen", "returns.rejected", "sto-data-v1", "returns", 0.50, 2 * H, 3 * D, MAIL, "incident", false);
    // «Драупнир»
    public static final int BNK_DECL_FRAUD = k("bnk_declined_fraud", "draupnir", "cards.declined_fraud", "bnk-data-v1", "card_operations", 0.25, 2, 20, CALL, "incident", false);
    public static final int BNK_DECL_BLOCKED = k("bnk_declined_blocked", "draupnir", "cards.blocked", "bnk-data-v1", "card_operations", 0.15, 2, 20, CALL, "incident", false);
    public static final int BNK_DECL_LIMIT = k("bnk_declined_limit", "draupnir", "cards.limit", "bnk-data-v1", "card_operations", 0.08, 2, 20, CHAT, "question", false);
    public static final int BNK_DECL_EXPIRED = k("bnk_declined_expired", "draupnir", "cards.expired", "bnk-data-v1", "card_operations", 0.05, 2, 20, CHAT, "question", false);
    public static final int BNK_DECL_FUNDS = k("bnk_declined_funds", "draupnir", "cards.funds", "bnk-data-v1", "card_operations", 0.005, 2, 20, CHAT, "question", false);
    public static final int BNK_SUSPEND = k("bnk_suspend", "draupnir", "fraud.suspend", "bnk-data-v1", "fraud_checks", 0.70, 1, 60, CALL, "incident", true);
    public static final int BNK_REFUSE = k("bnk_refuse", "draupnir", "fraud.refuse", "bnk-data-v1", "fraud_checks", 0.50, 5, 6 * H, CALL, "incident", false);
    public static final int BNK_CARD_LOST = k("bnk_card_lost", "draupnir", "cards.lost", "bnk-data-v1", "cards", 1.0, -12, -1, CALL, "incident", false);
    public static final int BNK_LOGIN_BLOCKED = k("bnk_login_blocked", "draupnir", "access.blocked", "bnk-data-v1", "logins", 0.20, 3, 3 * H, CALL, "incident", false);
    public static final int BNK_DOUBLE = k("bnk_double", "draupnir", "disputes.double", "bnk-data-v1", "card_operations", 0.60, H, 5 * D, MAIL, "incident", false);
    public static final int BNK_LATE_REFUND = k("bnk_late_refund", "draupnir", "disputes.late_refund", "sto-data-v1", "orders", 0.60, D, 10 * D, MAIL, "incident", false);
    public static final int AIR_FLIGHT = k("air_flight_disrupted", "draupnir", "disputes.flight", "air-data-v1", "bookings", 0.40, D, 20 * D, MAIL, "incident", false);
    // «Гротти»
    public static final int CRP_DISPUTE = k("crp_p2p_dispute", "grotti", "p2p.dispute", "crp-data-v1", "p2p_orders", 1.0, 0, 0, CHAT, "incident", true);
    public static final int CRP_KYC = k("crp_kyc_rejected", "grotti", "kyc.rejected", "crp-data-v1", "kyc_checks", 0.45, 30, 3 * D, APP, "question", false);
    public static final int CRP_WITHDRAW = k("crp_withdrawal_rejected", "grotti", "withdrawals.rejected", "crp-data-v1", "withdrawals", 0.55, 10, D, CHAT, "incident", false);
    public static final int CRP_FIAT = k("crp_fiat_rejected", "grotti", "rubles.rejected", "crp-data-v1", "fiat_transfers", 0.50, 10, D, CHAT, "incident", false);
    public static final int CRP_AML = k("crp_aml_blocked", "grotti", "aml.blocked", "crp-data-v1", "aml_alerts", 0.90, 30, 2 * D, MAIL, "incident", false);
    public static final int CRP_DEPOSIT = k("crp_deposit_waiting", "grotti", "deposits.waiting", "crp-data-v1", "deposits", 0.10, 60, 6 * H, CHAT, "question", false);
    // «Вигрид»
    public static final int GAM_APPEAL = k("gam_appeal", "vigrid", "sanctions.appeal", "gam-data-v1", "sanctions", 1.0, 0, 0, FORM, "question", true);
    public static final int GAM_BAN = k("gam_ban", "vigrid", "sanctions.ban_question", "gam-data-v1", "sanctions", 0.06, 30, 2 * D, FORM, "question", false);
    public static final int GAM_FAILED = k("gam_purchase_failed", "vigrid", "purchases.failed", "gam-data-v1", "purchases", 0.05, 5, 3 * H, APP, "incident", false);
    public static final int GAM_REFUNDED = k("gam_purchase_refunded", "vigrid", "purchases.refund", "gam-data-v1", "purchases", 0.30, -2 * D, -10, APP, "question", false);
    public static final int GAM_CHARGEBACK = k("gam_chargeback", "vigrid", "purchases.chargeback", "gam-data-v1", "purchases", 0.60, 60, 3 * D, MAIL, "incident", false);
    public static final int GAM_OUTAGE = k("gam_outage", "vigrid", "tech.outage", "gam-data-v1", "incidents", 0.01, 2, 90, APP, "incident", false);
    public static final int GAM_REPORT = k("gam_report", "vigrid", "cheaters.report", "gam-data-v1", "reports", 0.015, 5, 2 * H, FORM, "task", false);
    // «Дом Одина»
    public static final int AUC_REG = k("auc_registration_rejected", "odin", "registration.rejected", "auc-data-v1", "registrations", 0.30, 30, D, MAIL, "question", false);
    public static final int AUC_OVERDUE = k("auc_invoice_overdue", "odin", "invoices.overdue", "auc-data-v1", "invoices", 0.25, H, 5 * D, MAIL, "question", false);
    public static final int AUC_PAY_FAILED = k("auc_payment_failed", "odin", "payments.failed", "auc-data-v1", "payments", 0.20, 10, D, MAIL, "incident", false);
    public static final int AUC_PAYOUT_LATE = k("auc_payout_late", "odin", "settlements.late", "auc-data-v1", "settlements", 0.40, 0, 5 * D, MAIL, "incident", false);
    public static final int AUC_NOTIF = k("auc_notification_failed", "odin", "notifications.not_delivered", "auc-data-v1", "notifications", 0.015, H, 2 * D, FORM, "question", false);
    // «Девять миров»
    public static final int SPT_DECLINED = k("spt_order_declined", "nine", "tickets.declined", "spt-data-v1", "ticket_orders", 0.08, 5, 3 * H, CHAT, "incident", false);
    public static final int SPT_REFUNDED = k("spt_order_refunded", "nine", "tickets.refund", "spt-data-v1", "ticket_orders", 0.25, -3 * D, -30, MAIL, "question", false);
    public static final int SPT_POSTPONED = k("spt_match_postponed", "nine", "schedule.postponed", "spt-data-v1", "schedule_changes", 0.04, 10, 2 * D, MAIL, "question", false);
    public static final int SPT_WEATHER = k("spt_match_weather", "nine", "schedule.weather", "spt-data-v1", "schedule_changes", 0.04, 10, 2 * D, MAIL, "question", false);
    public static final int SPT_ENTRY = k("spt_entry_refused", "nine", "entry.invalid", "spt-data-v1", "entries", 0.30, 1, 3 * H, CALL, "incident", false);
    // «Свартальвхейм»
    public static final int MOV_PAY_FAILED = k("mov_payment_failed", "svartalfheim", "payments.failed", "mov-data-v1", "payments", 0.10, 5, 6 * H, APP, "incident", false);
    public static final int MOV_REFUNDED = k("mov_payment_refunded", "svartalfheim", "payments.refund", "mov-data-v1", "payments", 0.20, -2 * D, -10, MAIL, "question", false);
    public static final int MOV_SUB_CANCEL = k("mov_subscription_cancelled", "svartalfheim", "subscription.cancelled", "mov-data-v1", "subscriptions", 0.25, 30, 2 * D, APP, "incident", false);
    public static final int MOV_CODE = k("mov_code_failed", "svartalfheim", "codes.not_accepted", "mov-data-v1", "activation_attempts", 0.40, 2, 2 * H, APP, "incident", false);
    // «Хвергельмир»: сбой на краю — жалоба бренду клиента провайдера
    public static final int NET_EDGE = k("net_edge_error", "svartalfheim", "playback.not_playing", "net-data-v1", "http_requests", 0.03, 0, 60, APP, "incident", false);
    public static final int NET_PROBLEM = k("net_problem", "hvergelmir", "incident.problem", "net-data-v1", "incidents", 1.0, 0, 0, MAIL, "problem", true);
    // фон
    public static final int BG = k("background", null, null, null, null, 1.0, 0, 0, MAIL, "question", false);

    private Kinds() {
    }

    public static Kind get(int id) {
        return ALL.get(id);
    }
}
