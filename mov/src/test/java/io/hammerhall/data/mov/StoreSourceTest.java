package io.hammerhall.data.mov;

import io.hammerhall.data.mov.site.StoreCodes;
import io.hammerhall.data.mov.source.StoreSource;
import io.hammerhall.data.mov.source.WorldCities;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Вход «Кременъ» и авиа: покупатель кода, город — через аэропорт или ближайший город справочника, суммы и строки. */
class StoreSourceTest {
    static Path file(Path dir, String name, String text) throws IOException {
        Files.createDirectories(dir);
        Path f = dir.resolve(name);
        Files.write(f, TinySnapshot.gz(text));
        return f;
    }

    @Test
    @DisplayName("Город покупателя: город аэропорта, если он в справочнике кинотеатра, иначе ближайший город справочника той же страны")
    void buyerCity(@TempDir Path tmp) throws IOException {
        WorldCities w = WorldCities.read(file(tmp, "world.tsv.gz", TinySnapshot.CITIES));
        Path cities = file(tmp.resolve("sc"), "cities.tsv.gz", "id\tname_ru\tlat\tlon\tairport_code\n"
                + "1\tРивермут\t40\t-74\tAAA\n"       // аэропорт — город 1000001, он в справочнике
                + "2\tФарвейл\t45.4\t-74\tBBB\n"      // аэропорт — город 1000007, его в справочнике нет → ближайший
                + "3\tНигде\t40.1\t-74.01\tCCC\n");   // у аэропорта нет города → ближайший к координатам города магазина
        Path air = file(tmp, "airports.tsv.gz", "airport_code\tname_en\tcountry_code\tcity_id\n"
                + "AAA\tA\tUSA\t1000001\nBBB\tB\tUSA\t1000007\nCCC\tC\tUSA\t\n");
        Path cust = file(tmp, "customers.tsv.gz", "id\tfirst_name\tgender\tbirth_year\tcity_id\tis_b2b\n"
                + "10\tА\tf\t1980\t1\tf\n11\tБ\tm\t1990\t2\tt\n12\tВ\tm\t1975\t3\tf\n13\tГ\tf\t2000\t1\tf\n");
        Path codes = file(tmp, "activation_codes.tsv.gz", "id\tcode\torder_id\tline_no\tcustomer_id\tkind\tplan_code\tmonths\t"
                + "promo_id\tissued_at\tvalid_to\tcancelled_at\n"
                + "1\tAAAA-BBBB-CCCC-DDDD\t5\t1\t10\tbox\tstandard\t3\t\t1760000000\t1791536000\t\n"
                + "2\tEEEE-FFFF-GGGG-HHHH\t6\t1\t11\tgift_card\tstandard\t6\t\t1760000100\t1791536100\t1760500000\n"
                + "3\tJJJJ-KKKK-LLLL-MMMM\t7\t2\t12\tpromo_gift\tstandard\t3\t4\t1760000200\t1791536200\t\n");
        StoreSource.Read r = StoreSource.read(new StoreSource.Files4(codes, cust, cities, air),
                new int[]{1000001, 1000003, 1000004}, new String[]{"USA", "USA", "USA"}, w);
        List<StoreCodes.Code> c = r.codes().codes();
        assertEquals(3, c.size());
        assertEquals(new StoreCodes.Code(1, "AAAA-BBBB-CCCC-DDDD", 5, 10, StoreCodes.BOX, 3, 1760000000L, 1791536000L, -1,
                (byte) 1, (short) 1980, false, 1000001, true), c.get(0));
        // Фарвейл (45,4° с. ш.) — ближайший город справочника Брукфилд (40,1°), не по аэропорту
        assertEquals(1000003, c.get(1).city());
        assertFalse(c.get(1).cityByAirport());
        assertTrue(c.get(1).b2b());
        assertEquals(1760500000L, c.get(1).cancelled());
        assertEquals((byte) 0, c.get(1).gender());
        assertEquals(1000003, c.get(2).city(), "ближайший к 40,1° / −74,01°");
        assertEquals(StoreCodes.PROMO_GIFT, c.get(2).kind());
        assertTrue(r.codes().exists("JJJJ-KKKK-LLLL-MMMM"));
        assertFalse(r.codes().exists("JJJJ-KKKK-LLLL-MMMN"));
        assertEquals(Map.of("store_cities", 3L, "airports", 3L, "codes", 3L, "customers", 4L), r.rows());
        for (String s : r.sha256Tsv().values()) assertTrue(s.matches("[0-9a-f]{64}"), s);
        // покупателя кода нет среди клиентов — ошибка с номером кода
        Path codes2 = file(tmp.resolve("x"), "activation_codes.tsv.gz", "id\tcode\torder_id\tcustomer_id\tkind\tmonths\tissued_at\t"
                + "valid_to\tcancelled_at\n1\tAAAA-BBBB-CCCC-DDDD\t5\t99\tbox\t3\t1760000000\t1791536000\t\n");
        IOException e = assertThrows(IOException.class, () -> StoreSource.read(new StoreSource.Files4(codes2, cust, cities, air),
                new int[]{1000001}, new String[]{"USA"}, w));
        assertTrue(e.getMessage().contains("клиента 99"), e.getMessage());
    }
}
