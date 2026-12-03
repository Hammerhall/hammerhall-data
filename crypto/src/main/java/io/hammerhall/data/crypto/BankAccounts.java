package io.hammerhall.data.crypto;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

record BankAccounts(List<Account> accounts, String sha256Tsv) {
    private static final String HEADER =
            "id\tbank_id\tclient_id\tmask\tkind\tcurrency\topened_at\tclosed_at\tbalance_minor";

    record Account(long accountId, long clientId) {
    }

    static BankAccounts load(Path path) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long start = CryptoDataset.PERIOD.startEpoch();
        long end = CryptoDataset.PERIOD.endEpochExclusive();
        Map<Long, Account> eligible = new HashMap<>();
        try (var bytes = new DigestInputStream(new GZIPInputStream(Files.newInputStream(path)), sha);
             var reader = new BufferedReader(new InputStreamReader(bytes, StandardCharsets.UTF_8))) {
            if (!HEADER.equals(reader.readLine())) throw new IOException("Некорректный заголовок " + path);
            String line;
            long number = 1;
            while ((line = reader.readLine()) != null) {
                number++;
                String[] fields = line.split("\t", -1);
                if (fields.length != 9) throw new IOException(path + ": неверное число полей в строке " + number);
                if (!fields[1].equals("1") || !fields[4].equals("card") || !fields[5].equals("RUB")) continue;
                try {
                    long from = Long.parseLong(fields[6]);
                    long to = fields[7].isEmpty() ? Long.MAX_VALUE : Long.parseLong(fields[7]);
                    if (from <= start && to >= end) {
                        Account account = new Account(Long.parseLong(fields[0]), Long.parseLong(fields[2]));
                        eligible.merge(account.clientId(), account, (a, b) -> a.accountId() <= b.accountId() ? a : b);
                    }
                } catch (NumberFormatException e) {
                    throw new IOException(path + ": некорректный счёт в строке " + number, e);
                }
            }
        }
        List<Account> accounts = eligible.values().stream().sorted(Comparator.comparingLong(Account::accountId)).toList();
        return new BankAccounts(accounts, HexFormat.of().formatHex(sha.digest()));
    }
}
