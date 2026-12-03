package io.hammerhall.data.net;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.GZIPInputStream;

record WorldCities(Map<Integer, String> names, String sha256Tsv) {
    static WorldCities load(Path path) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        Map<Integer, String> names = new HashMap<>();
        try (var bytes = new DigestInputStream(new GZIPInputStream(Files.newInputStream(path)), sha);
             var reader = new BufferedReader(new InputStreamReader(bytes, StandardCharsets.UTF_8))) {
            String header = reader.readLine();
            if (header == null || !header.startsWith("id\tname\tname_ru\t")) {
                throw new IOException("Неожиданный заголовок справочника " + path);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) throw new IOException("Строка без идентификатора города: " + path);
                int id;
                try {
                    id = Integer.parseInt(line.substring(0, tab));
                } catch (NumberFormatException e) {
                    throw new IOException("Некорректный идентификатор города: " + path, e);
                }
                if (CdnModule.CITY_IDS.contains(id)) {
                    int nameEnd = line.indexOf('\t', tab + 1);
                    if (nameEnd <= tab + 1) throw new IOException("Нет названия города " + id + " в " + path);
                    if (names.putIfAbsent(id, line.substring(tab + 1, nameEnd)) != null) {
                        throw new IOException("Город " + id + " встречается дважды в " + path);
                    }
                }
            }
        }
        if (!names.keySet().containsAll(CdnModule.CITY_IDS)) {
            throw new IOException("В World нет всех городов доставки: нужны " + CdnModule.CITY_IDS);
        }
        return new WorldCities(Map.copyOf(names), HexFormat.of().formatHex(sha.digest()));
    }
}
