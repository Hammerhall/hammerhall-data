package io.hammerhall.data.hld;

import io.hammerhall.data.hld.model.Src;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Режим «срез»: документ «по одному» — строка источника в срезе (папка {@code <код>/<таблица>.tsv.gz}, столбец id); без
 * {@code --slice} режима нет и профили не меняются.
 */
class HldSliceTest {
    @AfterEach
    void clear() {
        System.clearProperty(HldSlice.PROPERTY);
    }

    private static void tsv(Path f, String... lines) throws IOException {
        Files.createDirectories(f.getParent());
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(f))) {
            for (String l : lines) o.write((l + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Срез: заказы 2 и 5, отправление 9, прочие таблицы — пустые (один заголовок). */
    private static Path slice(Path dir) throws IOException {
        for (Src t : HldSlice.TABLES) tsv(HldSlice.file(dir, t), "id\tx");
        tsv(HldSlice.file(dir, Src.table("sto-data-v1", "orders")), "id\tcustomer_id", "2\t1", "5\t1");
        tsv(HldSlice.file(dir, Src.table("sto-data-v1", "shipments")), "id\torder_id", "9\t2");
        return dir;
    }

    @Test
    void sliceDecidesIndividualDocuments(@TempDir Path dir) throws IOException {
        HldSlice s = HldSlice.load(slice(dir));
        assertTrue(s.contains("sto-data-v1", "orders", 2));
        assertTrue(s.contains("sto-data-v1", "orders", 5));
        assertFalse(s.contains("sto-data-v1", "orders", 3));
        assertTrue(s.contains("sto-data-v1", "shipments", 9));
        // та же таблица у другого набора — другой срез
        assertFalse(s.contains("auc-data-v1", "payments", 2));
        // поток без таблицы среза — ошибка, а не «сводно» молча
        assertThrows(IllegalStateException.class, () -> s.contains("bnk-data-v1", "account_entries", 1));
    }

    @Test
    void manifestListsEveryTable(@TempDir Path dir) throws IOException {
        List<Map<String, Object>> m = HldSlice.load(slice(dir)).manifest();
        assertEquals(HldSlice.TABLES.size(), m.size());
        Map<String, Object> orders = m.getFirst();
        assertEquals("sto-data-v1", orders.get("dataset"));
        assertEquals("orders", orders.get("table"));
        assertEquals(2L, orders.get("rows"));
        assertEquals(64, ((String) orders.get("sha256_tsv")).length());
    }

    @Test
    void everyTableIsRequired(@TempDir Path dir) throws IOException {
        slice(dir);
        Files.delete(HldSlice.file(dir, Src.table("spt-data-v1", "ticket_orders")));
        IOException e = assertThrows(IOException.class, () -> HldSlice.load(dir));
        assertTrue(e.getMessage().contains("ticket_orders"), e.getMessage());
    }

    @Test
    void duplicateKeysAreRejected(@TempDir Path dir) throws IOException {
        slice(dir);
        tsv(HldSlice.file(dir, Src.table("gam-data-v1", "purchases")), "id", "4", "4");
        assertThrows(IOException.class, () -> HldSlice.load(dir));
    }

    @Test
    void sliceArgumentIsTakenOutOfCoreArguments(@TempDir Path dir) throws IOException {
        assertNull(HldSlice.current());
        String[] rest = HldSlice.takeArg(new String[]{"generate", "--profile", "small", "--slice", dir.toString(), "--out", "x"});
        assertArrayEquals(new String[]{"generate", "--profile", "small", "--out", "x"}, rest);
        assertEquals(dir, HldSlice.dir());
        assertThrows(IllegalArgumentException.class, () -> HldSlice.takeArg(new String[]{"generate", "--slice"}));
        // без --slice аргументы — как есть, режима нет
        System.clearProperty(HldSlice.PROPERTY);
        String[] plain = {"generate", "--profile", "full"};
        assertArrayEquals(plain, HldSlice.takeArg(plain));
        assertNull(HldSlice.dir());
    }
}
