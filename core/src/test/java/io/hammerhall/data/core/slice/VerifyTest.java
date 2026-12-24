package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.world.BankPeople;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** «Ядро согласно с истиной»: связь «Кременъ» → «Драупнир» в истине при правиле BankPeople — да, без правила — провал. */
class VerifyTest {
    static void gz(Path f, String text) throws Exception {
        Files.createDirectories(f.getParent());
        try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(f))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    static boolean world(Path dir, long customer) throws Exception {
        Path out = dir.resolve("out"), truth = dir.resolve("truth");
        SliceProfile p = SliceProfile.parse("t-small=0.5");
        Path s = out.resolve(p.name());
        gz(s.resolve("slice/slice_persons.tsv.gz"), "person_id\tdraw\tweight\tbrands\trole\n" + customer + "\t0.001\t4\t2\tseed\n");
        gz(s.resolve("slice/slice_records.tsv.gz"), "record_id\tdataset\tsource_table\tsource_key\tperson_id\trole\n"
                + (100_000_000L + customer) + "\tsto-data-v1\tcustomers\t" + customer + "\t" + customer + "\tseed\n"
                + "200000005\tbnk-data-v1\tclients\t5\t" + customer + "\tseed\n");
        gz(truth.resolve("person_records.tsv.gz"), "record_id\tperson_id\tevidence\tevidence_key\n"
                + (100_000_000L + customer) + "\t" + customer + "\town\t\n200000005\t" + customer + "\tbank_store_attr\t\n");
        gz(s.resolve("sto/customers.tsv.gz"), "id\tlast_name\tis_b2b\n" + customer + "\tИванова\tf\n");
        gz(s.resolve("bnk/clients.tsv.gz"), "id\tbank_id\tjoined_on\tleft_on\n5\t1\t2025-01-01\t\n");
        boolean ok = Verify.run(p, out, truth, 2_101_561L, x -> { });
        @SuppressWarnings("unchecked")
        Map<String, Object> v = (Map<String, Object>) Json.parse(Files.readString(s.resolve("verify.json"), StandardCharsets.UTF_8));
        assertEquals(ok, v.get("ok"));
        return ok;
    }

    @Test
    void bankLinkFollowsCoreRule(@TempDir Path tmp) throws Exception {
        long yes = 1, no = 1;
        while (!BankPeople.storeClient(yes, 1)) yes++;
        while (BankPeople.storeClient(no, 1)) no++;
        assertTrue(world(tmp.resolve("a"), yes), "правило ядра и истина согласны");
        assertFalse(world(tmp.resolve("b"), no), "истина связала клиента, которого правило ядра в банк не берёт");
    }
}
