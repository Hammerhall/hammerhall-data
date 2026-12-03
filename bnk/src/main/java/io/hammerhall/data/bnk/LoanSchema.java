package io.hammerhall.data.bnk;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

final class LoanSchema {
    private LoanSchema() {
    }

    static void addTo(Schema schema) {
        schema.group("loans", "Потребительские кредиты и графики");
        schema.add(Table.of("consumer_loans", "loans", "Учебные рублёвые потребительские кредиты").title("Потребкредиты")
                .col("id", INT, "Кредит")
                .col("client_id", INT, "Заёмщик").ref("clients")
                .col("bank_id", INT, "Банк").ref("banks")
                .col("issued_at", MOMENT, "Время выдачи кредита")
                .col("matures_at", MOMENT, "Срок последнего взноса по договору")
                .col("closed_at", MOMENT, "Момент полного погашения").nullable()
                .col("term_months", INT, "Срок в месяцах")
                .col("annual_rate_bps", INT, "Ставка годовых в базисных пунктах")
                .col("principal_kop", BIGINT, "Выданная сумма, копейки")
                .col("regular_payment_kop", BIGINT, "Аннуитетный взнос до корректировки последнего месяца, копейки")
                .col("principal_outstanding_kop", BIGINT, "Непогашенный основной долг, копейки")
                .col("overdue_kop", BIGINT, "Непогашенная сумма взносов со сроком до среза, копейки")
                .col("status", TEXT, "Статус кредита").values("active", "overdue", "repaid")
                .pk("id").unique("client_id")
                .check("terms", "term_months > 0 AND annual_rate_bps >= 0 AND principal_kop > 0 AND regular_payment_kop > 0")
                .check("dates", "issued_at < matures_at AND (closed_at IS NULL OR closed_at >= issued_at)")
                .check("balance", "principal_outstanding_kop BETWEEN 0 AND principal_kop AND overdue_kop >= 0")
                .check("settlement", """
                        (status = 'repaid' AND closed_at IS NOT NULL AND principal_outstanding_kop = 0 AND overdue_kop = 0) OR
                        (status = 'active' AND closed_at IS NULL AND principal_outstanding_kop > 0 AND overdue_kop = 0) OR
                        (status = 'overdue' AND closed_at IS NULL AND principal_outstanding_kop > 0 AND overdue_kop > 0)
                        """.strip()));

        schema.add(Table.of("loan_installments", "loans", "Договорной график и его исполнение на срезе").title("Взносы по графику")
                .col("loan_id", INT, "Кредит").ref("consumer_loans")
                .col("installment_no", INT, "Порядковый номер взноса")
                .col("due_at", MOMENT, "Срок взноса")
                .col("principal_due_kop", BIGINT, "Основной долг к погашению, копейки")
                .col("interest_due_kop", BIGINT, "Договорные проценты, копейки")
                .col("amount_due_kop", BIGINT, "Полная сумма по графику, копейки")
                .col("principal_paid_kop", BIGINT, "Погашенный основной долг, копейки")
                .col("interest_paid_kop", BIGINT, "Погашенные проценты, копейки")
                .col("settled_at", MOMENT, "Время полного погашения взноса").nullable()
                .col("days_past_due", INT, "Дни просрочки к погашению или срезу")
                .col("status", TEXT, "Исполнение взноса")
                .values("pending", "paid_on_time", "paid_late", "overdue", "partial_overdue")
                .pk("loan_id", "installment_no").index("status", "due_at")
                .check("amounts", """
                        installment_no > 0 AND principal_due_kop > 0 AND interest_due_kop >= 0
                        AND amount_due_kop = principal_due_kop + interest_due_kop
                        AND principal_paid_kop BETWEEN 0 AND principal_due_kop AND interest_paid_kop BETWEEN 0 AND interest_due_kop
                        """.strip())
                .check("settlement", """
                        (status = 'pending' AND settled_at IS NULL AND days_past_due = 0 AND principal_paid_kop < principal_due_kop) OR
                        (status = 'paid_on_time' AND settled_at <= due_at AND settled_at IS NOT NULL AND days_past_due = 0
                          AND principal_paid_kop = principal_due_kop AND interest_paid_kop = interest_due_kop) OR
                        (status = 'paid_late' AND settled_at > due_at AND settled_at IS NOT NULL AND days_past_due > 0
                          AND principal_paid_kop = principal_due_kop AND interest_paid_kop = interest_due_kop) OR
                        (status = 'overdue' AND settled_at IS NULL AND days_past_due > 0 AND principal_paid_kop = 0 AND interest_paid_kop = 0) OR
                        (status = 'partial_overdue' AND settled_at IS NULL AND days_past_due > 0
                          AND principal_paid_kop + interest_paid_kop > 0 AND principal_paid_kop < principal_due_kop)
                        """.strip()));

        schema.add(Table.of("loan_repayments", "loans", "Распределение фактических платежей по взносам").title("Погашения кредитов")
                .col("id", BIGINT, "Строка распределения")
                .col("loan_id", INT, "Кредит")
                .col("payment_no", INT, "Идентификатор платежа внутри кредита")
                .col("installment_no", INT, "Погашаемый взнос")
                .col("paid_at", MOMENT, "Момент платежа")
                .col("amount_kop", BIGINT, "Распределённая часть платежа, копейки")
                .col("principal_kop", BIGINT, "На основной долг, копейки")
                .col("interest_kop", BIGINT, "На договорные проценты, копейки")
                .pk("id").unique("loan_id", "payment_no", "installment_no")
                .fk(List.of("loan_id", "installment_no"), "loan_installments")
                .index("loan_id", "installment_no")
                .check("amounts", "payment_no > 0 AND principal_kop >= 0 AND interest_kop >= 0 AND amount_kop > 0 AND amount_kop = principal_kop + interest_kop"));
    }
}
