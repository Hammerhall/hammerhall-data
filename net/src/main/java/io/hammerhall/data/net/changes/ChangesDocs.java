package io.hammerhall.data.net.changes;

import java.util.List;
import java.util.Map;

/** Раздел SOURCE.md о вебхуках тревог; пусто, если таблицы расширения в прогоне нет. */
public final class ChangesDocs {
    private ChangesDocs() {
    }

    public static String section(List<Map<String, Object>> files) {
        boolean has = false;
        for (Map<String, Object> f : files) if ("alert_webhooks".equals(f.get("table"))) has = true;
        if (!has) return "";
        return """
                ## Вебхуки тревог

                `alert_webhooks` — каждая отправка Alertmanager получателю за всё окно, тело — как ушло (JSON, формат
                `version` 4: `receiver`, `status`, `alerts`, `groupLabels`, `commonLabels`, `commonAnnotations`,
                `externalURL`, `version`, `groupKey`, `truncatedAlerts`); ключевые поля продублированы столбцами. Всё —
                поверх выпущенных тревог и сходится с ними. Маршрут: группа — правило и то, на чём оно горит (сервис,
                узел, сертификат, точка опроса), то есть одна тревога; получатель — `<команда>-pager` у тревог `page`,
                `<команда>-tickets` у `ticket`; `group_wait` 0, `group_interval` 5 мин, `repeat_interval` 4 ч,
                `send_resolved`:

                * `firing` — в секунду срабатывания (`alerts.started_at`); у тревог `page` — та же секунда, что вызов
                  дежурного (`notifications.sent_at`);
                * `repeat` — каждые 4 ч от срабатывания, пока тревога горит;
                * `resolved` — на первом такте группы (раз в 5 мин от срабатывания) не раньше `alerts.ended_at`;
                  `endsAt` — конец тревоги, у горящих — `0001-01-01T00:00:00Z`;
                * только до «сейчас»: у горящих на «сейчас» `resolved` нет.

                Метки: `alertname` (имя правила), `severity`, `team`, `tenant`, у сервисов — `service` (у SLO ещё `slo`),
                у узлов — `instance` (имя узла, не адрес), `role`, `site`, у опроса — `service`, `probe_site`, `target`, у
                сертификатов — `service`, `certificate`. `groupKey` — как у Alertmanager, но без кавычек
                (`{}:{alertname=…, service=…}`): в поле JSON нет обратной косой. `fingerprint` — FNV-1a 64 по меткам.
                Заложено: изредка вторая реплика пары (`replica` `am-1`) не дождалась журнала уведомлений первой и
                отправила то же тело ещё раз через 15–20 с — дубли отсекают по ключу группы, статусу, отпечатку и
                `startsAt`.

                """;
    }
}
