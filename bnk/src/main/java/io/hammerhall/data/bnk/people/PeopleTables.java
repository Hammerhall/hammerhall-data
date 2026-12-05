package io.hammerhall.data.bnk.people;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;

import static io.hammerhall.data.core.schema.ColType.BIGINT;
import static io.hammerhall.data.core.schema.ColType.DATE;
import static io.hammerhall.data.core.schema.ColType.INT;
import static io.hammerhall.data.core.schema.ColType.TEXT;

/** Таблицы модуля {@code people}. */
public final class PeopleTables {
    public static final String GROUP = "clients";

    private PeopleTables() {
    }

    public static void define(Schema s) {
        s.group(GROUP, "Клиенты, счета и карты");
        s.add(Table.of("clients", GROUP, "Клиенты-люди четырнадцати банков; сопоставление с людьми других наборов — "
                        + "по имени, полу, году рождения и городу, явной связи нет")
                .title("Клиенты").rows("≈ 447 тыс.")
                .col("id", BIGINT, "Клиент")
                .col("bank_id", INT, "Банк").ref("banks")
                .col("last_name", TEXT, "Фамилия")
                .col("first_name", TEXT, "Имя")
                .col("middle_name", TEXT, "Отчество — у клиентов «Драупнира»").nullable()
                .col("sex", TEXT, "Пол: m / f").values("m", "f")
                .col("birth_date", DATE, "Дата рождения")
                .col("city_id", BIGINT, "Город «Мира» (cities.id wld-data-v1)")
                .col("channel", TEXT, "Как пришёл: office, app, web, partner, salary_project")
                .values("office", "app", "web", "partner", "salary_project")
                .col("role", TEXT, "primary — основной (зарплатный) банк, secondary — «для покупок»")
                .values("primary", "secondary")
                .col("employer_id", BIGINT, "Работодатель — зарплата приходит в этот банк").nullable().ref("organizations")
                .col("joined_on", DATE, "Стал клиентом")
                .col("left_on", DATE, "Ушёл — все счета закрыты").nullable()
                .pk("id").index("bank_id").orderBy("id"));
    }
}
