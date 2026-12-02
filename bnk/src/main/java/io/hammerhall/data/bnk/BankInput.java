package io.hammerhall.data.bnk;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

final class BankInput {
    private BankInput() {
    }

    static void read(Path dir, String table, String header, Consumer<String[]> use) throws IOException {
        read(dir.resolve(table + ".tsv.gz"), header, use);
    }

    static void read(Path path, String header, Consumer<String[]> use) throws IOException {
        int width = header.split("\t").length;
        try (BufferedReader input = open(path)) {
            if (!header.equals(input.readLine())) throw new IOException(path + ": неожиданный заголовок");
            long lineNo = 2;
            for (String line; (line = input.readLine()) != null; lineNo++) {
                String[] fields = line.split("\t", -1);
                if (fields.length != width) throw new IOException(path + ": неверное число полей в строке " + lineNo);
                try {
                    use.accept(fields);
                } catch (IllegalArgumentException | ArithmeticException e) {
                    throw new IOException(path + ": строка " + lineNo + " — " + e.getMessage(), e);
                }
            }
        }
    }

    static String[] find(Path dir, String table, String header, long id) throws IOException {
        String[][] result = new String[1][];
        read(dir, table, header, fields -> {
            if (Long.parseLong(fields[0]) != id) return;
            if (result[0] != null) throw new IllegalArgumentException("Повтор id " + id);
            result[0] = fields;
        });
        if (result[0] == null) throw new IllegalArgumentException("В " + table + " нет id " + id);
        return result[0];
    }

    static long kop(String amount) {
        return new BigDecimal(amount).movePointRight(2).longValueExact();
    }

    static BufferedReader open(Path path) throws IOException {
        var file = Files.newInputStream(path);
        try {
            return new BufferedReader(new InputStreamReader(new GZIPInputStream(file, 1 << 16),
                    StandardCharsets.UTF_8.newDecoder()), 1 << 16);
        } catch (IOException e) {
            try {
                file.close();
            } catch (IOException closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }
}
