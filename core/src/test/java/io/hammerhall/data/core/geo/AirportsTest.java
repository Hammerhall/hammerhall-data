package io.hammerhall.data.core.geo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code airports.tsv.gz} авиа: поля — по заголовку; файл первого выпуска (ровно десять полей) и файл с новыми полями
 * после них (страна, рынок и город «Мира») читаются одинаково; sha256 — всего разжатого содержимого.
 */
class AirportsTest {
    @TempDir
    Path tmp;

    static final String V1 = "airport_code\tname_en\tname_ru\tcity_en\tcity_ru\tcountry_en\tcountry_ru\tlongitude\tlatitude\ttimezone\n"
            + "SVO\tSheremetyevo\tШереметьево\tMoscow\tМосква\tRussia\tРоссия\t37.4146\t55.9726\tEurope/Moscow\n"
            + "LED\tPulkovo\tПулково\tSt. Petersburg\tСанкт-Петербург\tRussia\tРоссия\t30.2625\t59.8003\tEurope/Moscow\n";
    static final String WIDE = "airport_code\tname_en\tname_ru\tcity_en\tcity_ru\tcountry_en\tcountry_ru\tlongitude\tlatitude\ttimezone"
            + "\tcountry_code\tmarket\tcity_id\tcity_km\n"
            + "SVO\tSheremetyevo\tШереметьево\tMoscow\tМосква\tRussia\tРоссия\t37.4146\t55.9726\tEurope/Moscow\tRUS\tEUR\t524901\t27.6\n"
            + "LED\tPulkovo\tПулково\tSt. Petersburg\tСанкт-Петербург\tRussia\tРоссия\t30.2625\t59.8003\tEurope/Moscow\tRUS\tEUR\t\t\n";

    private Path gz(String name, String text) throws IOException {
        Path p = tmp.resolve(name);
        try (OutputStream o = new GZIPOutputStream(Files.newOutputStream(p))) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return p;
    }

    private static String sha(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void releaseV1AndWiderFileReadAlike() throws Exception {
        Airports a = Airports.load(gz("v1.tsv.gz", V1)), b = Airports.load(gz("wide.tsv.gz", WIDE));
        assertEquals(a.all(), b.all());
        assertEquals(2, a.all().size());
        assertEquals(new Airports.Airport("SVO", "Sheremetyevo", "Шереметьево", "Moscow", "Москва", "Russia", "Россия",
                37.4146, 55.9726, "Europe/Moscow"), b.all().getFirst());
        assertEquals(sha(V1), a.sha256Tsv());
        assertEquals(sha(WIDE), b.sha256Tsv(), "сумма — всего содержимого, с новыми полями");
    }

    @Test
    void columnsByHeaderInAnyOrder() throws Exception {
        String moved = "timezone\tairport_code\tname_en\tname_ru\tcity_en\tcity_ru\tcountry_en\tcountry_ru\tlatitude\tlongitude\n"
                + "Europe/Moscow\tSVO\tSheremetyevo\tШереметьево\tMoscow\tМосква\tRussia\tРоссия\t55.9726\t37.4146\n";
        Airports a = Airports.load(gz("moved.tsv.gz", moved));
        assertEquals(37.4146, a.all().getFirst().lon());
        assertEquals("Europe/Moscow", a.all().getFirst().timezone());
    }

    @Test
    void missingColumnsOrRaggedRowsFail() throws Exception {
        IOException e = assertThrows(IOException.class, () -> Airports.load(gz("no.tsv.gz", V1.replace("timezone", "tz"))));
        assertTrue(e.getMessage().contains("timezone"), e.getMessage());
        e = assertThrows(IOException.class, () -> Airports.load(gz("ragged.tsv.gz", WIDE.replace("\t27.6\n", "\n"))));
        assertTrue(e.getMessage().contains("полей 13"), e.getMessage());
    }
}
