package io.hammerhall.data.sport;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

record Subscriptions(List<Entitlement> viewers, String sha256Tsv) {
    private static final String HEADER =
            "id\tuser_id\tplan_id\tstarted_at\ttrial_ends_at\tends_at\tstatus\tauto_renew\tcancelled_at\tcancel_reason";

    record Entitlement(long userId, long subscriptionId, long startedAt, long endsAt) {
    }

    static Subscriptions load(Path path) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long start = SportDataset.PERIOD.startEpoch();
        long end = SportDataset.PERIOD.endEpochExclusive();
        Map<Long, Entitlement> eligible = new HashMap<>();
        try (var bytes = new DigestInputStream(new GZIPInputStream(Files.newInputStream(path)), sha);
             var reader = new BufferedReader(new InputStreamReader(bytes, StandardCharsets.UTF_8))) {
            if (!HEADER.equals(reader.readLine())) throw new IOException("Некорректный заголовок " + path);
            String line;
            long number = 1;
            while ((line = reader.readLine()) != null) {
                number++;
                String[] fields = line.split("\t", -1);
                if (fields.length != 10) throw new IOException(path + ": неверное число полей в строке " + number);
                if (!fields[6].equals("active")) continue;
                try {
                    long from = Long.parseLong(fields[3]);
                    long to = Long.parseLong(fields[5]);
                    if (from <= start && to >= end) {
                        Entitlement sub = new Entitlement(Long.parseLong(fields[1]), Long.parseLong(fields[0]), from, to);
                        eligible.merge(sub.userId(), sub, (a, b) -> a.subscriptionId() <= b.subscriptionId() ? a : b);
                    }
                } catch (NumberFormatException e) {
                    throw new IOException(path + ": некорректная подписка в строке " + number, e);
                }
            }
        }
        List<Entitlement> viewers = new ArrayList<>(eligible.values());
        viewers.sort(Comparator.comparingLong(Entitlement::userId));
        return new Subscriptions(List.copyOf(viewers), HexFormat.of().formatHex(sha.digest()));
    }
}
