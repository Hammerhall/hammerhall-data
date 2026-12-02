package io.hammerhall.data.air.load;

import java.io.Closeable;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;

/** Собирает бронь и её билеты независимо от порядка COPY. В памяти — документы только текущей брони. */
final class BookingDetails implements Closeable {
    private static final Comparator<Object[]> ORDER = Comparator
            .comparing((Object[] r) -> (String) r[0])
            .thenComparing(r -> (String) r[1], Comparator.nullsFirst(Comparator.naturalOrder()));

    private final RowSorter byBooking;
    private final Set<String> documents = new HashSet<>();
    private Object[] header;
    private String firstName;
    private String firstCountry;

    BookingDetails(Path tmpDir, RowSorter.Spiller spiller) {
        byBooking = new RowSorter("booking-details", ORDER, SalesModule.RUN_ROWS, tmpDir, spiller);
    }

    void booking(String ref, Long date, BigDecimal amount, String airport) throws IOException {
        byBooking.add(new Object[]{ref, null, date, amount, airport});
    }

    void ticket(String ref, String ticket, String document, String name) throws IOException {
        byBooking.add(new Object[]{ref, ticket, document, name});
    }

    void writeTo(RowSorter bookings) throws IOException {
        byBooking.drain(row -> {
            if (row[1] == null) {
                if (header != null && header[0].equals(row[0])) throw new IOException("повтор брони " + row[0]);
                finish(bookings);
                header = row;
                return;
            }
            if (header == null || !header[0].equals(row[0])) throw new IOException("билет без брони " + row[0]);
            String document = (String) row[2];
            if (documents.isEmpty()) {
                // Генератор нумерует билеты в порядке оформления. Первый билет — первый пассажир.
                if (document.length() < 4 || document.charAt(2) != ' '
                        || !isCountryLetter(document.charAt(0)) || !isCountryLetter(document.charAt(1))) {
                    throw new IOException("неверный префикс документа в брони " + row[0]);
                }
                firstCountry = document.substring(0, 2);
                firstName = (String) row[3];
            }
            documents.add(document);
        });
        finish(bookings);
    }

    private static boolean isCountryLetter(char c) {
        return c >= 'A' && c <= 'Z';
    }

    private void finish(RowSorter bookings) throws IOException {
        if (header == null) return;
        if (documents.isEmpty()) throw new IOException("нет билетов у брони " + header[0]);
        bookings.add(new Object[]{header[0], header[2], header[3], documents.size(), firstName, firstCountry, header[4]});
        documents.clear();
        header = null;
    }

    @Override
    public void close() throws IOException {
        byBooking.close();
    }
}
