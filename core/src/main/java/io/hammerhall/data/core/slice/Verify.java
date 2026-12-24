package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.world.BankPeople;
import io.hammerhall.data.core.world.ExchangeUsers;
import io.hammerhall.data.core.world.MovieCodes;
import io.hammerhall.data.core.world.StoreFans;
import io.hammerhall.data.core.world.WorldSlice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Самопроверка «ядро согласно с истиной» (§6, п. 6 спецификации среза) по готовому срезу: у каждого зерна связь его
 * записей, которую истина «Фенсалира» подтверждает доказательством ({@code person_records.evidence}), — та же, что
 * дают общие правила мира {@code core.world}, а строки-доказательства (код активации, привязка игры) — в срезе:
 * <ul>
 *   <li>{@code bank_store_*} — клиент «Драупнира» из «Кременъ»: {@link BankPeople#storeClient}(клиент, 1);</li>
 *   <li>{@code bank_movie_*} — из «Свартальвхейма»: {@link BankPeople#movieClient}(зритель, 1);</li>
 *   <li>{@code sport_rule} — болельщик: {@link StoreFans#isFan}(клиент) и фамилия ({@link StoreFans#sameLastName});</li>
 *   <li>{@code movie_code} — зритель-покупатель: строка кода «Кременъ» в срезе, {@link MovieCodes#buyerDraw};</li>
 *   <li>{@code crypto_rule} — пользователь биржи: клиент «Драупнира» в срезе, {@link ExchangeUsers#eligible};</li>
 *   <li>{@code game_link} — привязка игры в срезе, её игрок и зритель — записи того же человека;</li>
 *   <li>обратно: зерно — клиент-человек «Кременъ» с {@code storeClient(клиент, 1)} — есть запись «Драупнира».</li>
 * </ul>
 * Читает {@code out/<срез>/slice/}, таблицы среза и истину {@code state/truth}; пишет {@code out/<срез>/verify.json}
 * ({@code slice.json} не трогает). Расхождение — провал.
 */
public final class Verify {
    private Verify() {
    }

    /** Счёт одной проверки. */
    private static final class Check {
        long checked, failed;
        final List<String> examples = new ArrayList<>();

        void ok(boolean good, String example) {
            checked++;
            if (!good) {
                failed++;
                if (examples.size() < 20) examples.add(example);
            }
        }

        Map<String, Object> json() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("checked", checked);
            m.put("failed", failed);
            m.put("examples", examples);
            return m;
        }
    }

    /** Запись среза: набор, таблица, ключ, доказательство. */
    private record Rec(String code, String table, String key, String evidence, String evidenceKey) {
    }

    /** Таблица среза строками по ключу: ключ → поля. */
    private static Map<String, String[]> table(Path f, String key, List<String> cols) throws IOException {
        Map<String, String[]> m = new HashMap<>();
        if (!Files.isRegularFile(f)) return m;
        try (TsvReader r = new TsvReader(f)) {
            int k = r.col(key);
            int[] c = new int[cols.size()];
            for (int i = 0; i < c.length; i++) c[i] = r.col(cols.get(i));
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                String[] v = new String[c.length];
                for (int i = 0; i < c.length; i++) v[i] = l.text(c[i]);
                m.put(l.text(k), v);
            }
        }
        return m;
    }

    static int codeKind(String kind) {
        return switch (kind) {
            case "box" -> MovieCodes.BOX;
            case "gift_card" -> MovieCodes.GIFT_CARD;
            case "promo_gift" -> MovieCodes.PROMO_GIFT;
            default -> throw new IllegalArgumentException("вид кода «" + kind + "»");
        };
    }

    /** Проверить срез {@code out/<срез>}; итог — {@code verify.json} рядом со {@code slice.json}. */
    @SuppressWarnings("unchecked")
    public static boolean run(SliceProfile sp, Path outRoot, Path truthDir, long storeCustomers, java.util.function.Consumer<String> log)
            throws IOException {
        Path root = outRoot.resolve(sp.name());
        // записи среза зёрен и их люди
        LongKeys seeds = new LongKeys();
        try (TsvReader r = new TsvReader(root.resolve("slice").resolve("slice_persons.tsv.gz"))) {
            int p = r.col("person_id"), role = r.col("role");
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) if ("seed".equals(l.text(role))) seeds.add(l.asLong(p));
        }
        Map<Long, String[]> sliceRec = new HashMap<>();
        try (TsvReader r = new TsvReader(root.resolve("slice").resolve("slice_records.tsv.gz"))) {
            int ri = r.col("record_id"), cd = r.col("dataset"), ct = r.col("source_table"), ck = r.col("source_key"), cp = r.col("person_id");
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                long person = l.asLong(cp);
                if (!seeds.contains(person)) continue;
                sliceRec.put(l.asLong(ri), new String[]{l.text(cd), l.text(ct), l.text(ck), String.valueOf(person)});
            }
        }
        Map<Long, List<Rec>> byPerson = new HashMap<>();
        try (TsvReader r = new TsvReader(truthDir.resolve("person_records.tsv.gz"))) {
            int ri = r.col("record_id"), ev = r.col("evidence"), ek = r.col("evidence_key");
            TsvReader.Line l = new TsvReader.Line();
            while (r.next(l)) {
                String[] s = sliceRec.get(l.asLong(ri));
                if (s == null || s[0] == null) continue;
                byPerson.computeIfAbsent(Long.parseLong(s[3]), x -> new ArrayList<>())
                        .add(new Rec(LinkFile.code(s[0]), s[1], s[2], l.text(ev), l.text(ek)));
            }
        }
        Map<String, String[]> customers = table(root.resolve("sto/customers.tsv.gz"), "id", List.of("last_name", "is_b2b"));
        Map<String, String[]> codes = table(root.resolve("sto/activation_codes.tsv.gz"), "code", List.of("kind"));
        Map<String, String[]> fans = table(root.resolve("spt/fans.tsv.gz"), "id", List.of("last_name"));
        Map<String, String[]> clients = table(root.resolve("bnk/clients.tsv.gz"), "id", List.of("bank_id", "joined_on", "left_on"));
        Map<String, String[]> links = table(root.resolve("gam/account_links.tsv.gz"), "id", List.of("player_id", "movie_user_id"));
        Map<String, Check> checks = new LinkedHashMap<>();
        for (String n : List.of("bank_store", "bank_movie", "sport_rule", "movie_code", "crypto_rule", "game_link", "store_to_bank")) {
            checks.put(n, new Check());
        }
        final long[] persons = {0};
        seeds.forEach(p -> {
            persons[0]++;
            List<Rec> recs = byPerson.getOrDefault(p, List.of());
            String sto = null;
            List<String> bnk = new ArrayList<>(), mov = new ArrayList<>(), gam = new ArrayList<>();
            for (Rec r : recs) {
                switch (r.code() + "." + r.table()) {
                    case "sto.customers" -> sto = r.key();
                    case "bnk.clients" -> bnk.add(r.key());
                    case "mov.users" -> mov.add(r.key());
                    case "gam.players" -> gam.add(r.key());
                    default -> {
                        // прочие записи в правилах ядра не участвуют
                    }
                }
            }
            if (sto == null && WorldSlice.storeCustomer(p, storeCustomers)) sto = String.valueOf(p);
            for (Rec r : recs) {
                if (r.evidence() == null) continue;
                String who = "человек " + p + ", " + r.code() + "." + r.table() + " " + r.key() + " (" + r.evidence() + ")";
                switch (r.evidence()) {
                    case "bank_store_ref", "bank_store_attr" -> checks.get("bank_store").ok(sto != null && BankPeople.storeClient(Long.parseLong(sto), 1), who);
                    case "bank_movie_ref", "bank_movie_attr" -> {
                        boolean any = false;
                        for (String u : mov) any |= BankPeople.movieClient(Long.parseLong(u), 1);
                        checks.get("bank_movie").ok(any, who);
                    }
                    case "sport_rule" -> {
                        String[] c = sto == null ? null : customers.get(sto), f = fans.get(r.key());
                        checks.get("sport_rule").ok(c != null && f != null && StoreFans.isFan(Long.parseLong(sto))
                                && StoreFans.sameLastName(c[0], f[0]), who);
                    }
                    case "movie_code" -> {
                        String[] c = codes.get(r.evidenceKey());
                        checks.get("movie_code").ok(c != null && MovieCodes.buyerDraw(r.evidenceKey(), codeKind(c[0])), who + " код " + r.evidenceKey());
                    }
                    case "crypto_rule" -> {
                        boolean any = false;
                        for (String b : bnk) {
                            String[] c = clients.get(b);
                            if (c != null && Long.parseLong(c[0]) == ExchangeUsers.HOME_BANK
                                    && ExchangeUsers.eligible(LocalDate.parse(c[1]), c[2] == null ? null : LocalDate.parse(c[2]))) any = true;
                        }
                        checks.get("crypto_rule").ok(any, who);
                    }
                    case "game_link" -> {
                        String[] lk = links.get(r.evidenceKey());
                        checks.get("game_link").ok(lk != null && gam.contains(lk[0]) && mov.contains(lk[1]), who + " привязка " + r.evidenceKey());
                    }
                    default -> {
                        // own, bank_air_ref, support — правилом ядра не проверяются
                    }
                }
            }
            if (sto != null) {
                String[] c = customers.get(sto);
                if (c != null && "f".equals(c[1]) && BankPeople.storeClient(Long.parseLong(sto), 1)) {
                    boolean home = false;
                    for (String b : bnk) {
                        String[] cl = clients.get(b);
                        if (cl != null && Long.parseLong(cl[0]) == ExchangeUsers.HOME_BANK) home = true;
                    }
                    checks.get("store_to_bank").ok(home, "человек " + p + ", клиент «Кременъ» " + sto);
                }
            }
        });
        boolean ok = true;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", "world-slice-verify-v1");
        out.put("profile", sp.name());
        out.put("seeds", persons[0]);
        Map<String, Object> cj = new LinkedHashMap<>();
        for (Map.Entry<String, Check> e : checks.entrySet()) {
            cj.put(e.getKey(), e.getValue().json());
            ok &= e.getValue().failed == 0;
            log.accept("  " + (e.getValue().failed == 0 ? "OK  " : "НЕТ ") + e.getKey() + ": проверено " + e.getValue().checked
                    + ", расхождений " + e.getValue().failed + (e.getValue().examples.isEmpty() ? "" : " — " + e.getValue().examples.subList(0, Math.min(3, e.getValue().examples.size()))));
        }
        out.put("checks", cj);
        out.put("ok", ok);
        Files.writeString(root.resolve("verify.json"), Json.write(out), StandardCharsets.UTF_8);
        return ok;
    }
}
