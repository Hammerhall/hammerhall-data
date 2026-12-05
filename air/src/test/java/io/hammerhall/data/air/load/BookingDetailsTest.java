package io.hammerhall.data.air.load;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Поля брони из билетов: порядок выгрузки не важен, первый пассажир — наименьший номер билета, страна — alpha-3. */
class BookingDetailsTest {
    static final Map<String, String> WORLD = Map.of("JP", "JPN", "FR", "FRA", "RU", "RUS");

    @TempDir
    Path tmp;

    /** Строки {@code bookings} после сводки; {@code feed} — брони и билеты в любом порядке. */
    List<Object[]> run(Feed feed) throws IOException {
        List<Object[]> out = new ArrayList<>();
        // Отрезок по две строки — сводка идёт через внешнюю сортировку, а не в памяти.
        try (BookingDetails details = new BookingDetails(tmp, null, WORLD);
             RowSorter rows = new RowSorter("bookings", (a, b) -> ((String) a[0]).compareTo((String) b[0]), 2, tmp)) {
            feed.accept(details);
            details.writeTo(rows);
            rows.drain(out::add);
        }
        return out;
    }

    interface Feed {
        void accept(BookingDetails d) throws IOException;
    }

    @Test
    void firstPassengerIsSmallestTicketWhateverTheOrder() throws IOException {
        List<Object[]> r = run(d -> {
            d.ticket("BOOK", "0004", "FR 333", "Lou Martin");
            d.ticket("BOOK", "0003", "JP 222", "Yuki Sato");
            d.booking("BOOK", 100L, BigDecimal.TEN, "HND");
            d.ticket("BOOK", "0002", "JP 222", "Yuki Sato");
            d.booking("ALFA", 50L, BigDecimal.ONE, "SVO");
            d.ticket("ALFA", "0001", "RU 111", "Ivan Petrov");
        });
        assertEquals(2, r.size());
        assertArrayEquals(new Object[]{"ALFA", 50L, BigDecimal.ONE, 1, "Ivan Petrov", "RUS", "SVO"}, r.get(0));
        // туда и обратно один документ — один пассажир; первый — билет 0002
        assertArrayEquals(new Object[]{"BOOK", 100L, BigDecimal.TEN, 2, "Yuki Sato", "JPN", "HND"}, r.get(1));
    }

    @Test
    void countryOutsideWorldStopsTheBuild() {
        IOException e = assertThrows(IOException.class, () -> run(d -> {
            d.booking("BOOK", 1L, BigDecimal.ONE, "HND");
            d.ticket("BOOK", "0001", "XX 1", "Somebody");
        }));
        assertTrue(e.getMessage().contains("XX"), e.getMessage());
    }

    @Test
    void documentWithoutCountryStopsTheBuild() {
        assertThrows(IOException.class, () -> run(d -> {
            d.booking("BOOK", 1L, BigDecimal.ONE, "HND");
            d.ticket("BOOK", "0001", "1234 567890", "Somebody");
        }));
    }

    @Test
    void ticketWithoutBookingAndBookingWithoutTicketsStopTheBuild() {
        assertThrows(IOException.class, () -> run(d -> d.ticket("NONE", "0001", "JP 1", "Yuki Sato")));
        assertThrows(IOException.class, () -> run(d -> d.booking("EMPTY", 1L, BigDecimal.ONE, "HND")));
    }
}
