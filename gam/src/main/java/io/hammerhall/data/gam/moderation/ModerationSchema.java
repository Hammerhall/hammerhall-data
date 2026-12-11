package io.hammerhall.data.gam.moderation;

import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code moderation}: сотрудники, дела, жалобы в делах, журнал действий, проверки чеков платформ. */
public final class ModerationSchema {
    public static final String GROUP = "moderation";
    public static final List<String> TABLES = List.of("moderators", "moderation_cases", "case_reports", "moderation_actions",
            "receipt_checks");
    /** Тип полей с JSON (улика дела, ответ платформы): компактный JSON одной строкой, в Postgres — jsonb. */
    static final ColType JSON = ColType.JSON;

    static final String[] KINDS = {"reports", "proactive", "appeal", "anticheat", "payments"};
    static final int K_REPORTS = 0, K_PROACTIVE = 1, K_APPEAL = 2, K_ANTICHEAT = 3, K_PAYMENTS = 4;
    static final String[] REASONS = {"cheating", "toxicity", "afk", "griefing", "smurf", "spam", "botting", "fraud", "chargeback"};
    static final int R_SPAM = 5, R_BOTTING = 6, R_FRAUD = 7, R_CHARGEBACK = 8;
    static final String[] OUTCOMES = {"actioned", "expired", "dismissed", "content_removed", "overturned"};
    static final int O_ACTIONED = 0, O_EXPIRED = 1, O_DISMISSED = 2, O_REMOVED = 3, O_OVERTURNED = 4;
    static final String[] DECIDERS = {"rule", "moderator", "anticheat", "payments"};
    static final int D_RULE = 0, D_MODERATOR = 1, D_ANTICHEAT = 2, D_PAYMENTS = 3;
    static final String[] ACTIONS = {"opened", "report", "threshold", "sanction", "assigned", "reviewed", "content_removed",
            "dismissed", "expired", "appeal", "overturned", "spot_check"};
    static final int A_OPENED = 0, A_REPORT = 1, A_THRESHOLD = 2, A_SANCTION = 3, A_ASSIGNED = 4, A_REVIEWED = 5,
            A_REMOVED = 6, A_DISMISSED = 7, A_EXPIRED = 8, A_APPEAL = 9, A_OVERTURNED = 10, A_SPOT = 11;
    static final String[] ACTORS = {"rule", "moderator", "anticheat", "payments", "player"};
    static final int ACT_RULE = 0, ACT_MODERATOR = 1, ACT_ANTICHEAT = 2, ACT_PAYMENTS = 3, ACT_PLAYER = 4;
    static final String[] VERDICTS = {"correct", "false_positive", "too_lenient"};
    static final int V_CORRECT = 0, V_FALSE = 1, V_LENIENT = 2;
    static final String[] SHIFTS = {"morning", "day", "evening", "night"};
    static final String[] RECEIPT_RESULTS = {"valid", "already_consumed", "invalid"};

    private ModerationSchema() {
    }

    public static void addTo(Schema s) {
        s.group(GROUP, "Модерация: сотрудники, дела по жалобам, фильтру, обжалованиям, античиту и платежам, журнал "
                + "действий, проверки чеков платформ");
        s.add(Table.of("moderators", GROUP, "Модераторы: код, выдуманный позывной, язык, смена по Москве (утро 06–14, день "
                        + "10–18, вечер 14–22, ночь 22–06), приняты и ушли")
                .title("Модераторы").rows("8 · 16 · 48")
                .col("id", INT, "Сотрудник — по приёму")
                .col("code", TEXT, "Код сотрудника")
                .col("call_sign", TEXT, "Позывной в журнале (выдуманный)")
                .col("language", TEXT, "Язык работы: ru — русский, en — английский (дела игроков не на русском — чаще ему)")
                .values("ru", "en")
                .col("shift", TEXT, "Смена по Москве: morning — 06–14, day — 10–18, evening — 14–22, night — 22–06")
                .values(SHIFTS)
                .col("hired_on", DATE, "Принят")
                .col("left_on", DATE, "Ушёл (последний день — накануне); NULL — работает").nullable()
                .pk("id").unique("code").unique("call_sign").orderBy("id"));
        s.add(Table.of("moderation_cases", GROUP, "Дела модерации: по жалобам (игрок × причина: открыто первой жалобой, "
                        + "закрыто санкцией на пороге или истекло через 7 суток без жалоб — повтор правила игры по выпущенным "
                        + "reports и sanctions), проактивные (фильтр не доставил строку чата), обжалования, античит (волны и "
                        + "сигналы), платежи; новых санкций нет — каждая санкция выпуска закрывает ровно одно дело")
                .title("Дела модерации").rows("≈ 1,2 млн")
                .col("id", BIGINT, "Дело — по открытию")
                .col("kind", TEXT, "Вид: reports — по жалобам, proactive — проактивно по фильтру чата, appeal — обжалование "
                        + "санкции, anticheat — античит, payments — платежи").values(KINDS)
                .col("player_id", INT, "На кого дело").ref("players")
                .col("reason", TEXT, "Причина: у reports — причина жалоб; у proactive — toxicity или spam; у appeal — причина "
                        + "санкции; у anticheat — cheating или botting; у payments — chargeback или fraud").values(REASONS)
                .col("opened_at", MOMENT, "Открыто")
                .col("closed_at", MOMENT, "Закрыто; NULL — открыто на «сейчас»").nullable()
                .col("outcome", TEXT, "Итог: actioned — санкция, expired — истекло без санкции, dismissed — отклонено, "
                        + "content_removed — строка скрыта (без санкции), overturned — санкция снята; NULL — открыто")
                .nullable().values(OUTCOMES)
                .col("decided_by", TEXT, "Кем решено: rule — правило порогов, moderator — человек, anticheat — волна или "
                        + "сигнал, payments — платёжный контроль; NULL — открыто").nullable().values(DECIDERS)
                .col("moderator_id", INT, "Модератор решения; NULL — решено автоматически или открыто").nullable().ref("moderators")
                .col("sanction_id", BIGINT, "Санкция: у actioned — выданная этим делом (выдана в момент закрытия), у appeal — "
                        + "обжалованная; NULL — без санкции").nullable().ref("sanctions")
                .col("appeal_of", BIGINT, "У appeal — дело, чья санкция обжалована; иначе NULL").nullable().ref("moderation_cases")
                .col("priority", SMALLINT, "Приоритет очереди: 1 — угрозы, дискриминация и ссылки, 2 — обжалования, античит, "
                        + "платежи и прочий фильтр, 3 — жалобы на токсичность и нечестную игру, 4 — прочие жалобы")
                .col("reports", INT, "Жалоб в деле (у не reports — 0)")
                .col("evidence", JSON, "Улика — компактный JSON одной строкой (ключи в постоянном порядке): у reports — "
                        + "последние жалобы с обстановкой (счёт, серия поражений, друзья ли, из одного ли клана) и у toxicity — "
                        + "строка чата; у proactive — строки чата; у appeal — санкция; у anticheat — сигналы; у payments — "
                        + "покупки и подарки")
                .pk("id").index("player_id").index("sanction_id").orderBy("id"));
        s.add(Table.of("case_reports", GROUP, "Жалобы в делах: каждая жалоба выпуска — ровно в одном деле reports")
                .title("Жалобы в делах").rows("≈ 1,73 млн")
                .col("report_id", BIGINT, "Жалоба").ref("reports")
                .col("case_id", BIGINT, "Дело").ref("moderation_cases")
                .col("position", INT, "Номер жалобы в деле, с 1 — по id жалобы")
                .col("counted", BOOL, "Учтена в пороге: среди жалоб за 7 суток, давших санкцию (у дел без санкции — f)")
                .pk("report_id").index("case_id").orderBy("report_id"));
        s.add(Table.of("moderation_actions", GROUP, "Журнал дел: открыто, жалоба, порог, санкция, назначено, просмотрено, "
                        + "строка скрыта, отклонено, истекло, обжалование и снятие, выборочная проверка автоматических решений "
                        + "с вердиктом; кто, когда, заметка шаблоном")
                .title("Действия модерации").rows("≈ 4 млн")
                .col("case_id", BIGINT, "Дело").ref("moderation_cases")
                .col("seq", SMALLINT, "Номер действия в деле, с 1 — по времени")
                .col("at", MOMENT, "Когда")
                .col("action", TEXT, "Действие: opened, report — жалоба, threshold — порог достигнут, sanction — санкция, "
                        + "assigned — взято модератором, reviewed — просмотрено, content_removed — строка скрыта, dismissed — "
                        + "отклонено, expired — истекло, appeal — санкция обжалована, overturned — снята, spot_check — "
                        + "выборочная проверка").values(ACTIONS)
                .col("actor", TEXT, "Кто: rule — правило, moderator, anticheat, payments — платёжный контроль, player — сам "
                        + "игрок (обжалование)").values(ACTORS)
                .col("moderator_id", INT, "Модератор; NULL — не человек").nullable().ref("moderators")
                .col("report_id", BIGINT, "Жалоба (у report); иначе NULL").nullable().ref("reports")
                .col("sanction_id", BIGINT, "Санкция (у sanction и overturned); иначе NULL").nullable().ref("sanctions")
                .col("verdict", TEXT, "Вердикт выборочной проверки: correct — верно, false_positive — наказан зря, "
                        + "too_lenient — слишком мягко; NULL — не проверка").nullable().values(VERDICTS)
                .col("note", TEXT, "Заметка — шаблоном; NULL — без заметки").nullable()
                .pk("case_id", "seq").index("report_id").orderBy("case_id", "seq"));
        s.add(Table.of("receipt_checks", GROUP, "Проверки чеков платформ при покупке: чек — как purchases.platform_receipt, "
                        + "итог и ответ платформы (JSON двух форм — консоль и телефон); повтор клиента — already_consumed, "
                        + "отказ платежа — invalid; чек, погашенный дважды, — два valid")
                .title("Проверки чеков").rows("≈ 0,12 млн")
                .col("id", BIGINT, "Проверка — по моменту")
                .col("purchase_id", BIGINT, "Покупка").ref("purchases")
                .col("receipt", TEXT, "Чек платформы — как purchases.platform_receipt")
                .col("checked_at", MOMENT, "Момент проверки")
                .col("result", TEXT, "Итог: valid — чек верен и погашен, already_consumed — уже погашен (повтор клиента), "
                        + "invalid — неверен (платёж не прошёл)").values(RECEIPT_RESULTS)
                .col("response", JSON, "Ответ платформы — компактный JSON одной строкой: у консоли (CN-…) — snake_case, у "
                        + "телефона (MB-…) — camelCase и время в мс")
                .pk("id").index("purchase_id").orderBy("id"));
    }
}
