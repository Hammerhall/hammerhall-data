package io.hammerhall.data.air;

import io.hammerhall.data.air.load.NetworkModule;
import io.hammerhall.data.core.gen.DatasetContract;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Тексты выпуска: LICENSE — MIT выгрузки побайтно как у опубликованного air-data-v1, затем CC BY 4.0 GeoNames; SOURCE.md —
 * без списка исключённых аэропортов, со страной, рынком и городом аэропорта и регионом по рынку.
 */
class AirDocsTest {
    static {
        try {
            TinyDump.useIfNoDump();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** sha256 файла LICENSE выпуска air-data-v1 (поле texts его ожиданий). */
    static final String LICENSE_V1 = "2fd240f31aa9f8f52310195ebe7f271cd8925753ed75551a2cda34677854f298";

    @Test
    void licenseStartsWithTheReleaseOne() throws Exception {
        byte[] b = AirDocs.MIT_LICENSE.getBytes(StandardCharsets.UTF_8);
        assertEquals(LICENSE_V1, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b)));
        String l = new AirDocs().license();
        assertTrue(l.startsWith(AirDocs.MIT_LICENSE), "сначала — MIT выгрузки, как у первого выпуска");
        assertTrue(l.contains("GeoNames — https://www.geonames.org/"), l);
        assertTrue(l.contains("Creative Commons Attribution 4.0 International (CC BY 4.0)"), l);
        assertTrue(l.contains("wld-data-v1"), l);
    }

    @Test
    void sourceMdIsNeutralAboutExcludedAirports() throws IOException {
        String md = Files.readString(DatasetContract.small(new AirDataset()).dir().resolve("SOURCE.md"), StandardCharsets.UTF_8);
        assertTrue(md.contains("без аэропортов стран, регионов и городов, которых нет в наборе «Мир»:"), md);
        assertTrue(md.contains("в сеть маршрутов они не входят"), md);
        assertTrue(md.contains("**Страна, рынок и город аэропорта**"), md);
        assertTrue(md.contains("по подрегиону ООН страны в наборе «Мир» (`countries.region`"), md);
        assertTrue(md.contains("| Россия | `BLR` |"), md);
        assertTrue(md.contains("| США и Канада | `Northern America`, `Central America`, `Caribbean` |"), md);
        assertTrue(md.contains("без учёта регистра и диакритики"), md);
        assertTrue(md.contains("| `markets.tsv.gz` | 7 |"), md);

        for (String code : NetworkModule.EXCLUDED_AIRPORTS) assertTrue(!md.contains(code), code);
        assertTrue(md.contains("округлены до ближайшей секунды"), "время — как на самом деле");
        assertTrue(md.contains("## Профиль `small`"), "у small — абзац о выборке");
    }
}
