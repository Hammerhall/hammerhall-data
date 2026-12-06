package io.hammerhall.data.spt.stadium;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import java.util.List;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.MOMENT;
import static io.hammerhall.data.core.schema.ColType.MONEY;
import static io.hammerhall.data.core.schema.ColType.SMALLINT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code stadium}: болельщики, абонементы, цены, заказы, билеты, проходы. */
public final class StadiumTables {
    public static final String GROUP = "stadium";
    public static final List<String> TABLES = List.of("fans", "ticket_orders", "season_tickets", "match_prices",
            "tickets", "entries");

    private StadiumTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "Стадион: болельщики, абонементы, цены, заказы, билеты, проходы");
        s.add(Table.of("fans", GROUP, "Болельщики с картой болельщика (выдуманы; часть — те же люди, что клиенты "
                        + "«Кременъ»): номер карты, имя, пол, год рождения, город, с какого времени, любимый клуб")
                .title("Болельщики").rows("≈ 1,5 млн")
                .col("id", INT, "Болельщик — по дате карты")
                .col("card_no", TEXT, "Номер карты болельщика (выдуманный)")
                .col("first_name", TEXT, "Имя")
                .col("last_name", TEXT, "Фамилия")
                .col("sex", TEXT, "Пол").values("m", "f")
                .col("birth_year", SMALLINT, "Год рождения")
                .col("city_id", INT, "Город — cities.id набора «Мир» (wld-data-v1), мягкая ссылка")
                .source("wld-data-v1")
                .col("since", DATE, "Карта болельщика выдана")
                .col("club_id", INT, "Любимый клуб").nullable().ref("clubs")
                .pk("id").unique("card_no"));
        s.add(Table.of("ticket_orders", GROUP, "Заказы: разовые билеты на матч и абонементы — покупатель, момент, "
                        + "канал, сумма, сервисный сбор, способ оплаты, статус, возврат; номер заказа — ключ покупки")
                .title("Заказы").rows("≈ 5 млн")
                .col("id", BIGINT, "Заказ — по моменту")
                .col("fan_id", INT, "Покупатель").ref("fans")
                .col("kind", TEXT, "match — билеты на матч, season — абонементы").values("match", "season")
                .col("match_id", INT, "Матч (у билетов)").nullable().ref("matches")
                .col("ordered_at", MOMENT, "Момент заказа и оплаты")
                .col("channel", TEXT, "Канал: site — сайт, app — приложение, box_office — касса")
                .values("site", "app", "box_office")
                .col("amount", MONEY, "Сумма билетов или абонементов, ₽")
                .col("service_fee", MONEY, "Сервисный сбор, ₽ (у кассы — 0)")
                .col("method", TEXT, "Способ оплаты: card — карта, sbp — СБП, cash — наличные (касса)")
                .values("card", "sbp", "cash")
                .col("status", TEXT, "Статус: paid — оплачен, declined — оплата отклонена (билеты не выданы), "
                        + "refunded — возвращён").values("paid", "declined", "refunded")
                .col("refunded_at", MOMENT, "Возврат").nullable()
                .col("refund_amount", MONEY, "Возвращено, ₽ (без сервисного сбора)").nullable()
                .pk("id").index("fan_id").index("match_id"));
        s.add(Table.of("season_tickets", GROUP, "Абонементы на домашние матчи дивизиона сезона: клуб, сезон, "
                        + "владелец, место, цена, продан, канал")
                .title("Абонементы").rows("≈ 200 тыс.")
                .col("id", INT, "Абонемент — по продаже")
                .col("order_id", BIGINT, "Заказ").ref("ticket_orders")
                .col("season_id", INT, "Сезон дивизиона").ref("seasons")
                .col("club_id", INT, "Клуб").ref("clubs")
                .col("fan_id", INT, "Владелец (абонемент именной)").ref("fans")
                .col("sector_id", INT, "Сектор").ref("stadium_sectors")
                .col("row_no", SMALLINT, "Ряд")
                .col("seat_no", SMALLINT, "Место")
                .col("price", MONEY, "Цена, ₽")
                .col("sold_at", MOMENT, "Продан")
                .col("channel", TEXT, "Канал").values("site", "app", "box_office")
                .pk("id").index("fan_id"));
        s.add(Table.of("match_prices", GROUP, "Цены матча по видам секторов: зависят от соперника, дерби и стадии")
                .title("Цены матчей").rows("≈ 5 000")
                .col("match_id", INT, "Матч").ref("matches")
                .col("sector_kind", TEXT, "Вид сектора").values("center", "behind_goal", "away", "vip")
                .col("price", MONEY, "Цена билета, ₽")
                .pk("match_id", "sector_kind"));
        s.add(Table.of("tickets", GROUP, "Билеты на матч (именные): заказ, матч, владелец, сектор, ряд, место, "
                        + "цена, штрихкод, статус")
                .title("Билеты").rows("≈ 8,5 млн")
                .col("id", BIGINT, "Билет — по заказу")
                .col("order_id", BIGINT, "Заказ").ref("ticket_orders")
                .col("match_id", INT, "Матч").ref("matches")
                .col("fan_id", INT, "Владелец — по карте болельщика").ref("fans")
                .col("sector_id", INT, "Сектор").ref("stadium_sectors")
                .col("row_no", SMALLINT, "Ряд")
                .col("seat_no", SMALLINT, "Место")
                .col("price", MONEY, "Цена, ₽")
                .col("barcode", TEXT, "Штрихкод")
                .col("status", TEXT, "Статус: valid — действует, refunded — возвращён, void — не выдан (оплата "
                        + "отклонена)").values("valid", "refunded", "void")
                .pk("id").unique("barcode").index("match_id").index("fan_id"));
        s.add(Table.of("entries", GROUP, "Проходы на стадион: билет или абонемент, болельщик по карте, ворота, "
                        + "момент, итог проверки")
                .title("Проходы").rows("≈ 13 млн")
                .col("id", BIGINT, "Проход — по моменту")
                .col("match_id", INT, "Матч, на который проходят").ref("matches")
                .col("ticket_id", BIGINT, "Билет").nullable().ref("tickets")
                .col("season_ticket_id", INT, "Абонемент").nullable().ref("season_tickets")
                .col("fan_id", INT, "Болельщик по предъявленной карте").ref("fans")
                .col("gate", TEXT, "Ворота")
                .col("at", MOMENT, "Момент")
                .col("result", TEXT, "Итог: ok — прошёл, duplicate — штрихкод уже прошёл, wrong_match — билет на "
                        + "другой матч, invalid — билет недействителен, passback — повторный вход")
                .values("ok", "duplicate", "wrong_match", "invalid", "passback")
                .pk("id").index("match_id"));
    }
}
