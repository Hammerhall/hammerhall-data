package io.hammerhall.data.gam.replay;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.BOOL;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/**
 * Таблицы модуля {@code replay}: записи поединков (1 × 1, 50 тиков в секунду). Правила записи — в README набора,
 * «Записи поединков»: команды из почтового ящика — до шага мира, пересчёт мира по командам даёт те же позиции и ту же
 * контрольную сумму на каждом тике.
 */
public final class ReplayTables {
    public static final String GROUP = "replay";

    private ReplayTables() {
    }

    public static void define(Schema s) {
        s.add(Table.of("replay_ticks", GROUP, "Тики записи поединка (20 мс): позиции обоих (см), здоровье, контрольная сумма "
                        + "состояния — FNV-1a 64 по байтам (tick, x1, y1, hp1, x2, y2, hp2), каждое — int32 little-endian; "
                        + "знаковое 64-битное")
                .title("Тики записей").rows("≈ 3 млн")
                .col("match_id", BIGINT, "Матч-поединок").ref("matches")
                .col("tick", INT, "Тик от начала матча (20 мс); паузы между раундами — без тиков")
                .col("round", SMALLINT, "Раунд, 1–3")
                .col("x1", INT, "Позиция места 1 по x, см")
                .col("y1", INT, "Позиция места 1 по y, см")
                .col("hp1", SMALLINT, "Здоровье места 1")
                .col("x2", INT, "Позиция места 2 по x, см")
                .col("y2", INT, "Позиция места 2 по y, см")
                .col("hp2", SMALLINT, "Здоровье места 2")
                .col("state_hash", BIGINT, "Контрольная сумма состояния после тика")
                .pk("match_id", "tick").orderBy("match_id", "tick"));
        s.add(Table.of("replay_inputs", GROUP, "Команды клиентов в почтовом ящике сервера: применяется на первом тике не "
                        + "раньше доставки, старше 200 мс — истекает; порядок в тике — доставка, место, номер")
                .title("Команды записей").rows("≈ 3 млн")
                .col("match_id", BIGINT, "Матч-поединок").ref("matches")
                .col("arrival", INT, "Порядковый номер прихода на сервер (по доставке, месту, номеру)")
                .col("seat", SMALLINT, "Место: 1 или 2 (команда участника)")
                .col("seq", INT, "Номер команды клиента")
                .col("client_tick", INT, "Тик клиента при отправке")
                .col("delivered_ms", INT, "Доставлена, мс от начала матча")
                .col("applied_tick", INT, "Тик применения; NULL — не применена (истекла или повтор)").nullable()
                .col("outcome", TEXT, "Итог: applied — применена, expired — старше 200 мс, duplicate — повтор уже "
                        + "доставленной").values("applied", "expired", "duplicate")
                .col("move_x", SMALLINT, "Движение по x: −1, 0, 1 (10 см за тик)")
                .col("move_y", SMALLINT, "Движение по y: −1, 0, 1")
                .col("aim_x", SMALLINT, "Выстрел: промах прицела по x от соперника, каким его видел клиент, см; NULL — без "
                        + "выстрела").nullable()
                .col("aim_y", SMALLINT, "Выстрел: промах по y, см; NULL — без выстрела").nullable()
                .pk("match_id", "arrival").orderBy("match_id", "arrival"));
        s.add(Table.of("replay_snapshots", GROUP, "Снимки мира клиентам: тик отправки, получатель, получено — с потерей и "
                        + "перестановкой")
                .title("Снимки записей").rows("≈ 3 млн")
                .col("match_id", BIGINT, "Матч-поединок").ref("matches")
                .col("tick", INT, "Тик отправки (каждый второй)")
                .col("seat", SMALLINT, "Получатель — место 1 или 2")
                .col("received_ms", INT, "Получен, мс от начала матча; NULL — потерян").nullable()
                .pk("match_id", "tick", "seat").orderBy("match_id", "tick", "seat"));
        s.add(Table.of("replay_shots", GROUP, "Выстрелы с откатом мира: попадание проверяется по позиции соперника на тике "
                        + "клиента; рядом — попал бы без отката (по позиции на тике сервера)")
                .title("Выстрелы записей").rows("≈ 0,12 млн")
                .col("match_id", BIGINT, "Матч-поединок").ref("matches")
                .col("seat", SMALLINT, "Стрелок — место 1 или 2")
                .col("seq", INT, "Номер команды выстрела")
                .col("client_tick", INT, "Тик клиента — что видел стрелок")
                .col("server_tick", INT, "Тик применения на сервере")
                .col("rollback_ms", SMALLINT, "Откат: (server_tick − client_tick) × 20, мс")
                .col("hit", BOOL, "Попал с откатом: промах прицела ≤ 50 см")
                .col("hit_without_rollback", BOOL, "Попал бы без отката: точка прицела у позиции соперника на тике "
                        + "server_tick − 1 ≤ 50 см")
                .pk("match_id", "seat", "seq").orderBy("match_id", "seat", "seq"));
    }
}
