package io.hammerhall.data.spt.raw;

import java.util.List;
import java.util.Map;

/** Раздел SOURCE.md о телах ленты поставщиков; пусто, если таблицы в прогоне нет. */
public final class RawDocs {
    private RawDocs() {
    }

    public static String section(List<Map<String, Object>> files) {
        boolean has = false;
        for (Map<String, Object> f : files) if ("feed_payloads".equals(f.get("table"))) has = true;
        if (!has) return "";
        return """
                ## Сырые тела ленты

                `feed_payloads` — тело каждого сообщения ленты как его прислал поставщик (поле `body`, JSON; в Postgres —
                `jsonb`), строка в строку с `feed_messages` (`feed_message_id`, `provider`, `match_id` — те же). Строка
                `feed_messages` — нормализованная запись приёмника, тело — исходник; поля совпадают. Формы у поставщиков
                разные — две формы в одно представление сводятся запросом:

                * **«руна»** — плоский объект camelCase, ключи всегда одни и те же (пустое — `null`): `eventId`, `matchId`,
                  `action` (`new`, `update`, `delete`), `type` — свой словарь (`periodStart`, `periodEnd`, `goal`,
                  `ownGoal`, `shot`, `corner`, `foul`, `freeKick`, `goalKick`, `offside`, `save`, `yellowCard`,
                  `secondYellowCard`, `redCard`, `substitution`, `varReview`), `minute` и `addedTime` — минута по табло и
                  добавленная (как `minute` и `stoppage` строки), `teamId`, `playerId`, `sentAt` — ISO 8601 UTC с
                  миллисекундами;
                * **«скальд»** — snake_case и вложенный объект события: `feed`, `msg_type` (`event.created`,
                  `event.amended`, `event.retracted`), `fixture_id`, `event` — `id`, `category` (заглавными: `GOAL`,
                  `YELLOW_CARD`, `VAR` …), `period` (1, 2 — таймы, 3, 4 — дополнительное время, 5 — серия пенальти),
                  `clock` — часы матча «ММ:СС» (второй тайм идёт с 45:00, дополнительное время — с 90:00 и 105:00, в серии
                  пенальти часы стоят на 120:00), `team` и `player` — объекты `{"id": …}` и только если есть; `sent_ts` —
                  миллисекунды Unix. Минута по табло из часов: минуты часов − начало периода + 1; больше длины периода
                  (45 или 15) — это добавленное время (`45+2`: часы 46:mm первого тайма).

                Часы и период «скальда» — из протокола матча: номер события поставщика — порядковый номер события ленты
                в протоколе (`match_events` по `seq`; виды ленты, без ударов серии пенальти), поэтому секунда часов
                совпадает с `match_events.period_ms`. Повтор сообщения (дубль в `feed_messages`) — то же тело байт в байт.

                """;
    }
}
