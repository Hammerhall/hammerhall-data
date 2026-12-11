package io.hammerhall.data.auc.history;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.JSON;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * История, хранилище и outbox «Дома Одина» (модули {@code audit}, {@code scd}, {@code outbox}, {@code auc-gen 0.2.0}):
 * аудит клиентов в духе Envers, нарочно «грязная» ночная история хранилища, outbox торгов. Таблицы — в конце схемы:
 * прежние 31 и их порядок не меняются.
 */
public final class HistoryTables {
    public static final String GROUP = "history";
    public static final List<String> AUDIT = List.of("revinfo", "clients_aud");
    public static final List<String> SCD = List.of("client_history_dwh");
    public static final List<String> OUTBOX = List.of("outbox_events");
    public static final String[] SOURCES = {"web", "crm", "batch"};
    public static final String[] VERIFICATION = {"none", "basic", "enhanced"};
    public static final String[] AGGREGATES = {"lot", "bid", "invoice", "payment"};
    public static final String[] EVENT_TYPES = {"LotPublished", "LotOpened", "LotReserveMet", "LotExtended",
            "LotExtensionCapped", "LotFairWarning", "LotSold", "LotBoughtIn", "LotWithdrawn", "LotSoldAfterSale",
            "BidPlaced", "BidRejected", "InvoiceIssued", "InvoicePaid", "InvoiceCancelled", "PaymentReceived",
            "PaymentFailed", "DepositReceived", "DepositApplied", "DepositRefunded", "DepositForfeited", "RefundIssued",
            "PayoutSent"};

    private HistoryTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "История и интеграция: аудит клиентов, история хранилища, outbox торгов");

        s.add(Table.of("revinfo", GROUP, "Ревизии аудита в духе Envers (REVINFO): одна транзакция — одна ревизия; "
                        + "номер — по моменту")
                .title("Ревизии аудита").rows("≈ 1,9 млн")
                .col("rev", INT, "Ревизия (REV): 1, 2, … по моменту")
                .col("revtstmp", BIGINT, "Момент ревизии (REVTSTMP) — миллисекунды Unix, UTC (не секунды!)")
                .col("staff_id", INT, "Сотрудник, если правка из CRM; NULL — сайт клиента или пакетная задача")
                .nullable().ref("staff")
                .col("source", TEXT, "Откуда правка: web — сайт и приложение клиента, crm — сотрудник, batch — "
                        + "пакетная задача (автоматическая проверка, блокировка за неуплату)").values(SOURCES)
                .pk("rev").index("revtstmp")
                .check("staff", "(source = 'crm') = (staff_id IS NOT NULL)"));

        s.add(Table.of("clients_aud", GROUP, "Аудит клиентов (CLIENTS_AUD, стратегия «с концом»): состояние клиента после "
                        + "каждой ревизии, кроме почты (@NotAudited); последняя ревизия клиента = строка clients")
                .title("Аудит клиентов").rows("≈ 1,9 млн")
                .col("id", INT, "Клиент").ref("clients")
                .col("rev", INT, "Ревизия").ref("revinfo")
                .col("revtype", SMALLINT, "REVTYPE: 0 — вставка, 1 — изменение, 2 — удаление (удалений клиентов нет)")
                .col("revend", INT, "REVEND — ревизия, сменившая эту строку; NULL — действует на «сейчас»")
                .nullable().ref("revinfo")
                .col("kind", TEXT, "Человек или организация").values("person", "company")
                .col("first_name", TEXT, "Имя (у людей)").nullable()
                .col("patronymic", TEXT, "Отчество (у людей, не у всех)").nullable()
                .col("last_name", TEXT, "Фамилия (у людей)").nullable()
                .col("company_name", TEXT, "Название (у организаций)").nullable()
                .col("gender", TEXT, "Пол (у людей)").nullable().values("m", "f")
                .col("birth_year", SMALLINT, "Год рождения (у людей)").nullable()
                .col("city_id", INT, "Город на эту ревизию").ref("cities")
                .col("language", TEXT, "Язык общения на эту ревизию").values("ru", "en")
                .col("is_dealer", BOOL, "Дилерский договор на эту ревизию")
                .col("registered_at", MOMENT, "Зарегистрирован")
                .col("verified_at", MOMENT, "Документ и карта проверены (на эту ревизию)").nullable()
                .col("enhanced_verified_at", MOMENT, "Расширенная проверка (на эту ревизию)").nullable()
                .col("marketing_consent", BOOL, "Согласие на рассылки на эту ревизию")
                .col("blocked_at", MOMENT, "Заблокирован (на эту ревизию)").nullable()
                .col("block_reason", TEXT, "Причина блокировки").nullable().values("non_payment", "shill_suspected", "own_request")
                .pk("id", "rev").index("rev")
                .check("revtype", "revtype IN (0, 1, 2)")
                .check("revend", "revend IS NULL OR revend > rev")
                .check("blocked", "(blocked_at IS NULL) = (block_reason IS NULL)"));

        s.add(Table.of("client_history_dwh", GROUP, "История клиентов в хранилище (SCD2 по ночным выгрузкам) — НАРОЧНО "
                        + "«грязная»: наложения, две текущих версии, версии нулевой длины, сбой выгрузки; даты — по Москве; "
                        + "чистая история восстанавливается по clients_aud")
                .title("История клиентов (хранилище)").rows("≈ 1,6 млн")
                .col("client_sk", INT, "Суррогатный ключ версии (по порядку загрузки)")
                .col("client_id", INT, "Клиент").ref("clients")
                .col("city_id", INT, "Город").ref("cities")
                .col("language", TEXT, "Язык общения").values("ru", "en")
                .col("is_dealer", BOOL, "Дилер")
                .col("verification", TEXT, "Уровень проверки: none — нет, basic — документ и карта, enhanced — расширенная")
                .values(VERIFICATION)
                .col("marketing_consent", BOOL, "Согласие на рассылки")
                .col("is_blocked", BOOL, "Заблокирован")
                .col("block_reason", TEXT, "Причина блокировки").nullable().values("non_payment", "shill_suspected", "own_request")
                .col("valid_from", DATE, "Действует с (дата по Москве, включительно)")
                .col("valid_to", DATE, "Действует по (дата по Москве, исключая); NULL — текущая").nullable()
                .col("is_current", BOOL, "Текущая версия (valid_to пусто)")
                .col("load_batch", INT, "Ночная выгрузка, вставившая строку: 1 — первая загрузка истории, дальше — номер ночи")
                .col("loaded_at", MOMENT, "Момент выгрузки")
                .pk("client_sk").index("client_id")
                .check("interval", "valid_to IS NULL OR valid_to >= valid_from")
                .check("current", "is_current = (valid_to IS NULL)")
                .check("blocked", "is_blocked = (block_reason IS NOT NULL)"));

        s.add(Table.of("outbox_events", GROUP, "Outbox торгов за 30 суток до «сейчас» — записи темы Kafka после Debezium "
                        + "Outbox Event Router: лоты, ставки, счета, платежи; повторная доставка — тот же id")
                .title("Outbox торгов").rows("≈ 0,8 млн")
                .col("topic", TEXT, "Тема: outbox.event.<aggregatetype>")
                .col("kafka_partition", SMALLINT, "Раздел — по хешу aggregateid: события агрегата — в одном разделе")
                .col("kafka_offset", BIGINT, "Смещение в разделе (тема хранится ограниченно — не с нуля)")
                .col("id", TEXT, "Идентификатор события (UUID): по нему потребитель отсеивает повторы")
                .col("aggregatetype", TEXT, "Вид агрегата").values(AGGREGATES)
                .col("aggregateid", TEXT, "Ключ агрегата — id лота, ставки, счёта, платежа (строкой, как в outbox)")
                .col("type", TEXT, "Событие").values(EVENT_TYPES)
                .col("payload", JSON, "Тело события (JSON, camelCase): поля строки агрегата на момент события")
                .col("created_at", MOMENT, "Запись в outbox — момент события, секунды")
                .col("created_ms", SMALLINT, "Миллисекунды (0–999)")
                .col("delivered_at", MOMENT, "Запись в тему, секунды")
                .col("delivered_ms", SMALLINT, "Миллисекунды (0–999)")
                .pk("topic", "kafka_partition", "kafka_offset").index("id")
                .check("ms", "created_ms >= 0 AND created_ms <= 999 AND delivered_ms >= 0 AND delivered_ms <= 999")
                .check("delivered", "delivered_at >= created_at"));
    }
}
