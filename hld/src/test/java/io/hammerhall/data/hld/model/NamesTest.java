package io.hammerhall.data.hld.model;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Название юрлица: организационно-правовая форма ровно один раз — название соседа с формой не оборачивается ещё раз. */
class NamesTest {
    @Test
    void nameWithFormStaysAsIs() {
        assertArrayEquals(new String[]{"ООО «Арелно Рус»", "ООО"}, Names.legal("ООО «Арелно Рус»", "ООО"));
        assertArrayEquals(new String[]{"АО «Травинита»", "АО"}, Names.legal("АО «Травинита»", "ООО"));
        assertArrayEquals(new String[]{"ПАО «Волалторг»", "АО"}, Names.legal("ПАО «Волалторг»", "ООО"));
        assertArrayEquals(new String[]{"ИП Краснов Михаил Сергеевич", "ИП"}, Names.legal("ИП Краснов Михаил Сергеевич", "ООО"));
    }

    @Test
    void bareNameGetsForm() {
        assertArrayEquals(new String[]{"ООО «Верстовой»", "ООО"}, Names.legal("Верстовой", "ООО"));
        assertArrayEquals(new String[]{"ИП Седов Вадим", "ИП"}, Names.legal("Седов Вадим", "ИП"));
        // слово, похожее на форму, внутри названия — не форма
        assertArrayEquals(new String[]{"ООО «Аоника»", "ООО"}, Names.legal("Аоника", "ООО"));
    }

    @Test
    void formsAreCountedAsWords() {
        assertEquals(List.of("ООО", "ООО"), Names.forms("ООО «ООО «Арелно Рус»»"));
        assertEquals(List.of("АО"), Names.forms("Банк «Драупнир» (АО)"));
        assertEquals(List.of("АО"), Names.forms("ПАО «Волалторг»"));
        assertEquals(List.of("ООО"), Names.forms("ООО «Футбольный клуб «Фреки»"));
        assertEquals(List.of(), Names.forms("Vanaheim Hosting"));
        assertEquals(List.of(), Names.forms("ООООО «Каолин»"));
        assertEquals(List.of("ООО", "ИП"), Names.forms("ООО «ИП Краснов»"));
    }
}
