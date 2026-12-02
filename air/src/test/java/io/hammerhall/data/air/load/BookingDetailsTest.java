package io.hammerhall.data.air.load;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class BookingDetailsTest {
    @Test
    void roundTripCountsOnceAndPayerDoesNotDependOnCopyOrder(@TempDir Path temp) throws IOException {
        try (BookingDetails details = new BookingDetails(temp, null);
             RowSorter rows = new RowSorter("bookings", (a, b) -> 0, 2, temp)) {
            details.ticket("BOOK", "0004", "FR 333", "Lou");
            details.ticket("BOOK", "0003", "JP 222", "Yuki");
            details.booking("BOOK", 100L, BigDecimal.TEN, "HND");
            details.ticket("BOOK", "0002", "JP 222", "Yuki");
            List<Object[]> result = new ArrayList<>();
            details.writeTo(rows);
            rows.drain(result::add);
            assertEquals(1, result.size());
            assertArrayEquals(new Object[]{"BOOK", 100L, BigDecimal.TEN, 2, "Yuki", "JP", "HND"}, result.getFirst());
        }
    }
}
