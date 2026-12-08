package io.hammerhall.data.crp.check;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.DatasetContract;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.crp.CrpDataset;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Самопроверка ловит порчу: на копии {@code small} портится одна строка таблицы — повтор должен провалиться. Иначе
 * «повтор сошёлся» ничего бы не доказывал.
 */
class ReplayMutationTest {

    @Test
    void untouchedPasses() throws IOException {
        DatasetContract.Small s = DatasetContract.small(new CrpDataset());
        GenContext ctx = s.result().context();
        CheckReport r = new CheckReport();
        Replay.check(s.dir(), ctx.config(), ctx.planted(), r);
        assertTrue(r.allOk(), r.render());
    }

    @Test
    void tamperedTradeFails() throws IOException {
        assertCaught("trades", 1_000, line -> bump(line, 6));
    }

    @Test
    void tamperedLedgerFails() throws IOException {
        assertCaught("ledger_entries", 500, line -> bump(line, 4));
    }

    @Test
    void tamperedP2pFails() throws IOException {
        assertCaught("p2p_orders", 100, line -> bump(line, 9));
    }

    /** Сделка P2P в долларах или евро: рублёвый эквивалент не по курсу банка — замечено. */
    @Test
    void tamperedFxP2pFails() throws IOException {
        assertCaught("p2p_orders", line -> !line.split("\t", -1)[6].equals("RUB") && !line.startsWith("id\t"), line -> bump(line, 10));
    }

    /** История уровня комиссии: версия vip0 выдана за vip1 — уровень не по объёму и не по комиссиям сделок, замечено. */
    @Test
    void tamperedTierHistoryFails() throws IOException {
        assertCaught("fee_tier_history", line -> line.split("\t", -1)[2].equals("vip0"), line -> {
            String[] f = line.split("\t", -1);
            f[2] = "vip1";
            return String.join("\t", f);
        });
    }

    /** История уровня комиссии: у версии сдвинуто начало — разрыв с соседней или не с регистрации, замечено. */
    @Test
    void tamperedTierIntervalFails() throws IOException {
        assertCaught("fee_tier_history", line -> !line.startsWith("fee_tier_sk") && !line.split("\t", -1)[5].isEmpty(), line -> {
            String[] f = line.split("\t", -1);
            f[5] = java.time.LocalDate.parse(f[5]).plusDays(1).toString();
            return String.join("\t", f);
        });
    }

    /** Сделка P2P за рубли выдана за доллары — реквизиты не в валюте сделки, замечено. */
    @Test
    void tamperedP2pFiatFails() throws IOException {
        assertCaught("p2p_orders", line -> line.split("\t", -1)[6].equals("RUB"), line -> {
            String[] f = line.split("\t", -1);
            f[6] = "USD";
            return String.join("\t", f);
        });
    }

    @Test
    void tamperedOrderReasonFails() throws IOException {
        assertCaught("orders", 2_000, line -> {
            String[] f = line.split("\t", -1);
            f[14] = f[14].equals("filled") ? "cancelled" : "filled";
            return String.join("\t", f);
        });
    }

    /** Поле {@code col}: последняя цифра +1. */
    private static String bump(String line, int col) {
        String[] f = line.split("\t", -1);
        String v = f[col];
        char last = v.charAt(v.length() - 1);
        f[col] = v.substring(0, v.length() - 1) + (last == '9' ? '8' : (char) (last + 1));
        return String.join("\t", f);
    }

    private static void assertCaught(String table, int row, UnaryOperator<String> edit) throws IOException {
        int[] n = {0};
        assertCaught(table, line -> n[0]++ == row, edit);
    }

    /** Портится первая строка таблицы, где {@code pick} — да (заголовок — строка 0). */
    private static void assertCaught(String table, Predicate<String> pick, UnaryOperator<String> edit) throws IOException {
        DatasetContract.Small s = DatasetContract.small(new CrpDataset());
        GenContext ctx = s.result().context();
        Path copy = Files.createTempDirectory("crp-tamper-");
        try {
            try (Stream<Path> files = Files.list(s.dir())) {
                for (Path p : files.toList()) Files.copy(p, copy.resolve(p.getFileName()));
            }
            Path f = copy.resolve(table + ".tsv.gz");
            Path tmp = copy.resolve(table + ".tmp.gz");
            try (BufferedReader in = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8));
                 BufferedWriter out = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(tmp)), StandardCharsets.UTF_8))) {
                String line;
                boolean done = false;
                while ((line = in.readLine()) != null) {
                    boolean hit = !done && pick.test(line);
                    if (hit) done = true;
                    out.write(hit ? edit.apply(line) : line);
                    out.write('\n');
                }
                assertTrue(done, "в " + table + " нет строки для порчи");
            }
            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            CheckReport r = new CheckReport();
            Replay.check(copy, ctx.config(), ctx.planted(), r);
            assertFalse(r.allOk(), "порча " + table + " не замечена");
        } finally {
            try (Stream<Path> w = Files.walk(copy)) {
                for (Path p : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
            }
        }
    }
}
