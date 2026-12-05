package io.hammerhall.data.air.load;

import java.io.Closeable;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Поля брони, которых нет в выгрузке, — из её билетов: число пассажиров (разных документов), первый пассажир (билет с
 * наименьшим номером: генератор нумерует билеты в порядке оформления) — имя и страна документа, аэропорт первого вылета
 * (его считает отбор). Брони и билеты приходят в порядке выгрузки; здесь их сводит внешняя сортировка по номеру брони,
 * в памяти — документы одной брони.
 */
final class BookingDetails implements Closeable {
    /** Номер брони, затем номер билета; строка самой брони (номер билета {@code null}) — первой. */
    private static final Comparator<Object[]> ORDER = Comparator
            .comparing((Object[] r) -> (String) r[0])
            .thenComparing(r -> (String) r[1], Comparator.nullsFirst(Comparator.naturalOrder()));

    private final RowSorter byBooking;
    private final Map<String, String> iso3ByIso2;
    private final Set<String> documents = new HashSet<>();
    private Object[] booking;
    private String firstName;
    private String firstCountry;

    /**
     * @param iso3ByIso2 страны «Мира»: alpha-2 (префикс документа) → alpha-3 ({@code countries.code}); страна
     *                   документа, которой здесь нет, — ошибка сборки
     */
    BookingDetails(Path tmpDir, RowSorter.Spiller spiller, Map<String, String> iso3ByIso2) {
        this.byBooking = new RowSorter("booking-details", ORDER, SalesModule.RUN_ROWS, tmpDir, spiller);
        this.iso3ByIso2 = iso3ByIso2;
    }

    void booking(String ref, Long date, BigDecimal amount, String firstDepartureAirport) throws IOException {
        byBooking.add(new Object[]{ref, null, date, amount, firstDepartureAirport});
    }

    void ticket(String ref, String ticket, String document, String name) throws IOException {
        byBooking.add(new Object[]{ref, ticket, document, name});
    }

    /** Строки {@code bookings} — в {@code bookings}: номер, момент, сумма, пассажиров, имя, страна, аэропорт. */
    void writeTo(RowSorter bookings) throws IOException {
        byBooking.drain(row -> {
            String ref = (String) row[0];
            if (row[1] == null) {
                if (booking != null && booking[0].equals(ref)) throw new IOException("бронь " + ref + " в выгрузке дважды");
                finish(bookings);
                booking = row;
                return;
            }
            if (booking == null || !booking[0].equals(ref)) throw new IOException("билет " + row[1] + " без брони " + ref);
            String document = (String) row[2];
            if (documents.isEmpty()) {
                firstCountry = country(ref, document);
                firstName = (String) row[3];
            }
            documents.add(document);
        });
        finish(bookings);
    }

    /** Страна документа: префикс «XX » — alpha-2, в выпуск — alpha-3 «Мира». */
    private String country(String ref, String document) throws IOException {
        if (document.length() < 4 || document.charAt(2) != ' ' || !upper(document.charAt(0)) || !upper(document.charAt(1))) {
            throw new IOException("бронь " + ref + ": документ первого пассажира без префикса страны — «" + document + "»");
        }
        String code2 = document.substring(0, 2);
        String code = iso3ByIso2.get(code2);
        if (code == null) throw new IOException("бронь " + ref + ": страны документа " + code2 + " нет в «Мире»");
        return code;
    }

    private static boolean upper(char c) {
        return c >= 'A' && c <= 'Z';
    }

    private void finish(RowSorter bookings) throws IOException {
        if (booking == null) return;
        if (documents.isEmpty()) throw new IOException("у брони " + booking[0] + " нет билетов");
        bookings.add(new Object[]{booking[0], booking[2], booking[3], documents.size(), firstName, firstCountry, booking[4]});
        documents.clear();
        booking = null;
    }

    @Override
    public void close() throws IOException {
        byBooking.close();
    }
}
