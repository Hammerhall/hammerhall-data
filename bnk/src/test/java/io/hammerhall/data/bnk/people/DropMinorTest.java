package io.hammerhall.data.bnk.people;

import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.model.Linked;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Платежи игры и лиги до 16 лет клиента — картой родителей: не в банке (вместе с возвратом); магазин — как был. */
class DropMinorTest {
    static long t(String iso) {
        return LocalDateTime.parse(iso).toEpochSecond(ZoneOffset.UTC);
    }

    @Test
    void gameAndSportBeforeSixteenAreDropped() {
        Client c = new Client();
        c.birthDate = LocalDate.of(2010, 5, 1);
        c.linked.add(new Linked("game", "pay", "card", true, t("2026-04-15T18:00:00"), 599_00, "VG-0000000001"));
        c.linked.add(new Linked("game", "refund", "card", true, t("2026-06-20T18:00:00"), 599_00, "VG-0000000001"));
        c.linked.add(new Linked("sport", "pay", "card", true, t("2026-05-20T12:00:00"), 1_000_00, "77", 3, false));
        c.linked.add(new Linked("store", "pay", "card", true, t("2026-04-16T12:00:00"), 2_000_00, "1000001"));
        c.linked.add(new Linked("game", "pay", "sbp", true, t("2026-07-01T12:00:00"), 1_490_00, "VG-0000000002"));
        assertEquals(3, PeopleModule.dropMinor(c), "покупка и её возврат до 16 лет, заказ в первый месяц после 16");
        assertEquals(List.of("store/1000001", "game/VG-0000000002"),
                c.linked.stream().map(l -> l.source() + "/" + l.reference()).toList());
    }
}
