package io.hammerhall.data.air;

import io.hammerhall.data.air.dump.CopyDump;
import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Выгрузка частями: те же байты, разрезанные посреди потока gzip, читаются как один файл — тот же выпуск, у каждой
 * части — своя sha256 (в манифесте — по записи на часть); части не по порядку или не все — ошибка; входы набора —
 * {@code dump1 … dumpN}, с CLI, свойствами и переменными по имени входа.
 */
class DumpPartsTest {
    @TempDir
    Path tmp;

    @Test
    void partsReadLikeOneFile() throws IOException {
        List<Path> parts = TinyDump.parts();
        Map<String, Long> one = CopyDump.read(TinyDump.path(), (t, c) -> null).rows();
        CopyDump.Result two = CopyDump.read(parts, (t, c) -> null);
        assertEquals(one, two.rows());
        assertEquals(2, two.parts().size());
        for (int i = 0; i < 2; i++) {
            assertEquals(TinyDump.sha256(parts.get(i)), two.parts().get(i).sha256(), "sha256 части " + i);
            assertEquals(Files.size(parts.get(i)), two.parts().get(i).bytes());
            assertEquals(parts.get(i).getFileName().toString(), two.parts().get(i).file());
        }
        assertEquals(Files.size(TinyDump.path()), two.bytes());
        assertThrows(IllegalStateException.class, two::sha256, "у выгрузки частями — сумма каждой части");
    }

    @Test
    void partsOutOfOrderOrMissingFail() throws IOException {
        List<Path> parts = TinyDump.parts();
        IOException e = assertThrows(IOException.class, () -> CopyDump.read(List.of(parts.get(1), parts.get(0)), (t, c) -> null));
        assertTrue(e.getMessage().contains("по порядку") || e.getMessage().contains("gzip"), e.getMessage());
        e = assertThrows(IOException.class, () -> CopyDump.read(List.of(parts.get(0)), (t, c) -> null));
        assertTrue(e.getMessage().contains("оборван") || e.getMessage().contains("gzip"), e.getMessage());
        e = assertThrows(IOException.class, () -> CopyDump.read(List.of(parts.get(0), tmp.resolve("missing.part-001")), (t, c) -> null));
        assertTrue(e.getMessage().contains("нет файла выгрузки"), e.getMessage());
    }

    /** Набор с выгрузкой из двух частей даёт тот же выпуск, что с одним файлом; в манифесте — обе части. */
    @Test
    @SuppressWarnings("unchecked")
    void releaseFromTwoPartsIsTheSame() throws IOException {
        AirDataset d = TinyDump.twoParts();
        List<String> names = new ArrayList<>();
        for (Dataset.Input in : d.inputs()) names.add(in.name());
        assertEquals(List.of("dump1", "dump2", "cities", "countries"), names);
        assertEquals("AIR_DUMP2", Cli.envName(d, d.inputs().get(1)));

        Path one = tmp.resolve("one"), two = tmp.resolve("two");
        Release.Result r1 = Cli.run(TinyDump.oneFile(), SelectionTest.opts("small", one));
        Map<String, String> opt = new HashMap<>(SelectionTest.opts("small", two));
        opt.remove("dump");
        List<Path> parts = TinyDump.parts();
        opt.put("dump1", parts.get(0).toString());
        opt.put("dump2", parts.get(1).toString());
        Release.Result r2 = Cli.run(d, opt);
        assertTrue(r1.ok() && r2.ok(), r2.report().render());
        for (String t : AirSchema.TABLES) {
            assertArrayEquals(Files.readAllBytes(one.resolve(t + ".tsv.gz")), Files.readAllBytes(two.resolve(t + ".tsv.gz")), t);
        }
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(two.resolve("manifest.json")));
        List<Map<String, Object>> in = (List<Map<String, Object>>) m.get("inputs");
        assertEquals(parts.get(0).getFileName().toString(), in.get(0).get("name"));
        assertEquals(TinyDump.sha256(parts.get(0)), in.get(0).get("sha256"));
        assertEquals(parts.get(1).getFileName().toString(), in.get(1).get("name"));
        assertEquals(TinyDump.sha256(parts.get(1)), in.get(1).get("sha256"));
        assertEquals("cities.tsv.gz", in.get(2).get("name"));
        assertEquals("countries.tsv.gz", in.get(3).get("name"));
    }

    @Test
    void partInputsAreNamedInOrder() {
        Dataset.Input a = new Dataset.Input("dump1", "x.part-000", null, "0"), b = new Dataset.Input("dump2", "x.part-001", null, "0");
        assertThrows(IllegalArgumentException.class, () -> new AirDataset(List.of(b, a)));
        assertThrows(IllegalArgumentException.class, () -> new AirDataset(List.of(a)), "одна часть — вход dump");
        assertThrows(IllegalArgumentException.class, () -> new AirDataset(List.of()));
        assertEquals(List.of("dump1", "dump2", "cities", "countries"), new AirDataset().inputs().stream().map(Dataset.Input::name).toList(),
                "паспорт: выгрузка двумя частями");
    }
}
