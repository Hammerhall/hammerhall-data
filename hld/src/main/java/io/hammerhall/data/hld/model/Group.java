package io.hammerhall.data.hld.model;

import java.time.LocalDate;
import java.util.List;

/**
 * Группа «Бильскирнир»: двенадцать юрлиц — управляющая компания и одиннадцать дочерних, у каждой — свой набор
 * соседей. Порядок списка — {@code entities.id}.
 */
public final class Group {
    private Group() {
    }

    /**
     * Юрлицо группы.
     *
     * @param id       {@code entities.id}
     * @param code     код (латиница)
     * @param name     полное название
     * @param prefix   префикс номеров документов
     * @param form     организационно-правовая форма
     * @param role     роль в группе
     * @param dataset  набор, чьи операции — его книга ({@code null} — нет)
     * @param staff    средний штат (без ГПХ)
     * @param it       аккредитованная IT-компания (прибыль 5 %, свои тарифы взносов)
     * @param cityId   город «Мира» (место регистрации)
     * @param capital  уставный капитал, копеек
     * @param parent   владелец (id юрлица; 0 — у управляющей)
     * @param share    доля владельца, %
     */
    public record Entity(int id, String code, String name, String prefix, String form, String role, String dataset,
                         int staff, boolean it, int cityId, long capital, int parent, int share, LocalDate registered) {
        /** Счёт денег юрлица: у банка — корреспондентский счёт, у прочих — расчётный в «Драупнире». */
        public String cash() {
            return id == DRAUPNIR ? "55.31" : "51";
        }

        public boolean bank() {
            return id == DRAUPNIR;
        }
    }

    public static final int BILSKIRNIR = 1, KREMEN = 2, DELIVERY = 3, DRAUPNIR = 4, SVART = 5, PROD = 6, VIGRID = 7,
            ODIN = 8, NINE = 9, HVERGELMIR = 10, GROTTI = 11, FENSALIR = 12;

    public static final int MOSCOW = 524901, KAZAN = 551487, NOVOSIBIRSK = 1496747, SPB = 498817;

    public static final List<Entity> ENTITIES = List.of(
            new Entity(1, "bilskirnir", "АО «Бильскирнир»", "БСК", "АО", "holding", null, 60, false, MOSCOW,
                    2_000_000_000_00L, 0, 100, LocalDate.of(2018, 4, 12)),
            new Entity(2, "kremen", "ООО «Кременъ»", "КРМ", "ООО", "retail", "sto-data-v1", 1100, false, MOSCOW,
                    600_000_000_00L, 1, 100, LocalDate.of(2018, 9, 3)),
            new Entity(3, "kremen_delivery", "ООО «Кременъ Доставка»", "КРД", "ООО", "delivery", "sto-data-v1", 300, false,
                    MOSCOW, 50_000_000_00L, 2, 100, LocalDate.of(2020, 2, 17)),
            new Entity(4, "draupnir", "Банк «Драупнир» (АО)", "ДРП", "АО", "bank", "bnk-data-v1", 750, false, MOSCOW,
                    3_000_000_000_00L, 1, 100, LocalDate.of(2019, 6, 24)),
            new Entity(5, "svartalfheim", "ООО «Свартальвхейм»", "СВА", "ООО", "streaming", "mov-data-v1", 220, true, MOSCOW,
                    400_000_000_00L, 1, 100, LocalDate.of(2018, 11, 6)),
            new Entity(6, "svart_prod", "ООО «Свартальвхейм Продакшн»", "СВП", "ООО", "production", "mov-data-v1", 30, false,
                    MOSCOW, 100_000_000_00L, 5, 100, LocalDate.of(2023, 3, 14)),
            new Entity(7, "vigrid", "ООО «Свартальвхейм Игры»", "СВИ", "ООО", "games", "gam-data-v1", 180, true, MOSCOW,
                    120_000_000_00L, 5, 75, LocalDate.of(2022, 8, 29)),
            new Entity(8, "odin", "ООО «Дом Одина»", "ДОД", "ООО", "auction", "auc-data-v1", 230, false, MOSCOW,
                    150_000_000_00L, 1, 100, LocalDate.of(2019, 2, 11)),
            new Entity(9, "nine", "ООО «Лига „Девять миров“»", "ЛДМ", "ООО", "league", "spt-data-v1", 70, false, MOSCOW,
                    80_000_000_00L, 1, 100, LocalDate.of(2021, 5, 19)),
            new Entity(10, "hvergelmir", "ООО «Хвергельмир»", "ХВГ", "ООО", "cloud", "net-data-v1", 210, true, MOSCOW,
                    500_000_000_00L, 1, 100, LocalDate.of(2019, 1, 28)),
            new Entity(11, "grotti", "АО «Гротти»", "ГРТ", "АО", "exchange", "crp-data-v1", 120, false, MOSCOW,
                    700_000_000_00L, 1, 100, LocalDate.of(2024, 7, 1)),
            new Entity(12, "fensalir", "ООО «Фенсалир»", "ФСЛ", "ООО", "shared_services", "sup-data-v1", 630, false, KAZAN,
                    60_000_000_00L, 1, 100, LocalDate.of(2021, 10, 4)));

    public static Entity get(int id) {
        return ENTITIES.get(id - 1);
    }

    public static Entity byCode(String code) {
        for (Entity e : ENTITIES) if (e.code().equals(code)) return e;
        throw new IllegalArgumentException("нет юрлица " + code);
    }

    public static String[] codes() {
        String[] out = new String[ENTITIES.size()];
        for (int i = 0; i < out.length; i++) out[i] = ENTITIES.get(i).code();
        return out;
    }

    /** Доля неконтролирующих участников «Игр», % (у прочих — 0). */
    public static final int VIGRID_NCI = 25;
}
