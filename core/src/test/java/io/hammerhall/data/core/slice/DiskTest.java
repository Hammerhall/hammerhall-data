package io.hammerhall.data.core.slice;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Занятый файл: повтор до срока, понятная ошибка в конце; «файла нет» и прочие ошибки — сразу. */
class DiskTest {
    @Test
    void busyFileIsRetried() throws Exception {
        int[] n = {0};
        Disk.retry("папка", 10_000, () -> {
            if (++n[0] < 4) throw new AccessDeniedException("папка");
        });
        assertEquals(4, n[0]);
    }

    @Test
    void busyForeverFailsInTime() {
        long t0 = System.nanoTime();
        IOException e = assertThrows(IOException.class, () -> Disk.retry("папка hld", 300, () -> {
            throw new AccessDeniedException("hld");
        }));
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 5_000);
        assertTrue(e.getMessage().startsWith("папка hld: не вышло"), e.getMessage());
        assertInstanceOf(AccessDeniedException.class, e.getCause());
    }

    @Test
    void otherErrorsAreImmediate() {
        int[] n = {0};
        assertThrows(NoSuchFileException.class, () -> Disk.retry("x", 10_000, () -> {
            n[0]++;
            throw new NoSuchFileException("x");
        }));
        assertThrows(IOException.class, () -> Disk.retry("x", 10_000, () -> {
            n[0]++;
            throw new IOException("нет места");
        }));
        assertEquals(2, n[0]);
    }

    @Test
    void movesAndDeletes(@TempDir Path tmp) throws Exception {
        Path a = Files.createDirectories(tmp.resolve("a").resolve("b")), f = Files.writeString(a.resolve("f"), "1");
        Disk.move(tmp.resolve("a"), tmp.resolve("c"));
        assertFalse(Files.exists(f));
        Path g = Files.writeString(tmp.resolve("g"), "2"), h = tmp.resolve("c").resolve("b").resolve("f");
        Disk.move(g, h, StandardCopyOption.REPLACE_EXISTING);
        assertEquals("2", Files.readString(h));
        Disk.deleteTree(tmp.resolve("c"));
        Disk.deleteTree(tmp.resolve("c"));
        Disk.deleteIfExists(g);
        assertFalse(Files.exists(tmp.resolve("c")));
    }
}
