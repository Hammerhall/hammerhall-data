package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Срез на крошечном поддельном мире из трёх наборов: магазин (клиенты = люди 1…N), банк (клиенты — свои люди и часть
 * покупателей; операции ссылаются на заказы по номеру), истина людей. Проверяется: зёрна и «своё», касание второй
 * стороны события и заказа по ссылке описи, окно, вложенность срезов, члены среза, самопроверки, детерминизм.
 */
class SliceRunTest {
    static final int CUSTOMERS = 200, OWN_CLIENTS = 100;
    static final long NOW = 1_819_756_800L; // 2027-09-01

    static Schema sto() {
        Schema s = new Schema("sto", "sto-data-v1").group("g", "Магазин");
        s.add(Table.of("cities", "g", "Города").title("Города").col("id", ColType.BIGINT, "Город").col("name", ColType.TEXT, "Название").pk("id"));
        s.add(Table.of("customers", "g", "Клиенты").title("Клиенты").col("id", ColType.BIGINT, "Клиент")
                .col("city_id", ColType.BIGINT, "Город").ref("cities").pk("id"));
        s.add(Table.of("orders", "g", "Заказы").title("Заказы").col("id", ColType.BIGINT, "Заказ")
                .col("customer_id", ColType.BIGINT, "Клиент").ref("customers").col("amount", ColType.MONEY, "Сумма")
                .col("at", ColType.MOMENT, "Момент").pk("id"));
        s.add(Table.of("gifts", "g", "Подарки").title("Подарки").col("id", ColType.BIGINT, "Подарок")
                .col("from_id", ColType.BIGINT, "Кто").ref("customers").col("to_id", ColType.BIGINT, "Кому").ref("customers").nullable()
                .col("kind", ColType.TEXT, "Вид").pk("id"));
        s.add(Table.of("moves", "g", "Движения").title("Движения").col("id", ColType.BIGINT, "Движение")
                .col("order_id", ColType.BIGINT, "Заказ").ref("orders").nullable().col("at", ColType.MOMENT, "Момент")
                .col("qty", ColType.DECIMAL, "Количество").scale(10, 3).pk("id"));
        s.add(Table.of("visits", "g", "Визиты").title("Визиты").col("id", ColType.BIGINT, "Визит")
                .col("customer_id", ColType.BIGINT, "Клиент").ref("customers").nullable()
                .col("order_id", ColType.BIGINT, "Заказ").ref("orders").nullable().pk("id"));
        s.add(Table.of("notes", "g", "Заметки").title("Заметки").col("id", ColType.BIGINT, "Заметка")
                .col("order_id", ColType.BIGINT, "Заказ").ref("orders").col("city_id", ColType.BIGINT, "Город").ref("cities").pk("id"));
        return s;
    }

    static Schema bnk() {
        Schema s = new Schema("bnk", "bnk-data-v1").group("g", "Банк");
        s.add(Table.of("clients", "g", "Клиенты").title("Клиенты").col("id", ColType.BIGINT, "Клиент").col("vip", ColType.BOOL, "VIP").pk("id"));
        s.add(Table.of("ops", "g", "Операции").title("Операции").col("id", ColType.BIGINT, "Операция")
                .col("client_id", ColType.BIGINT, "Клиент").ref("clients").col("kind", ColType.INT, "Вид")
                .col("reference", ColType.TEXT, "Назначение").nullable().pk("id"));
        return s;
    }

    static Schema sup() {
        Schema s = new Schema("sup", "sup-data-v1").group("g", "Истина");
        s.add(Table.of("persons", "g", "Люди").title("Люди").col("id", ColType.BIGINT, "Человек").pk("id"));
        s.add(Table.of("mdm_records", "g", "Записи").title("Записи").col("id", ColType.BIGINT, "Запись")
                .col("source", ColType.TEXT, "Бренд").col("dataset", ColType.TEXT, "Набор").nullable()
                .col("source_table", ColType.TEXT, "Таблица").nullable().col("source_key", ColType.TEXT, "Ключ").pk("id"));
        s.add(Table.of("person_records", "g", "Чьи записи").title("Чьи записи").col("record_id", ColType.BIGINT, "Запись").ref("mdm_records")
                .col("person_id", ColType.BIGINT, "Человек").ref("persons").pk("record_id"));
        return s;
    }

    static final Map<String, List<String>> ROLES = Map.of(
            "sto", List.of("table;role;person_key;owner_path;window;fallback;also;pair_any_when;rule;if_kept",
                    "cities;ref;;;;;;;;",
                    "customers;root;id=person;;;;;;;",
                    "orders;own;;customer_id>customers;;;;;;",
                    "gifts;pair;from_id>customers, to_id>customers;;;;;kind=big;;",
                    "moves;window;;order_id>orders;at: 30d;;;;;",
                    "notes;if_kept;;order_id>orders;;;;;;",
                    "visits;rule;;;;;;;Visits;order_id>orders"),
            "bnk", List.of("table;role;person_key;owner_path;fallback",
                    "clients;root;id;;draw:slice.bnk.clients(id)",
                    "ops;own;;client_id>clients;"),
            "sup", List.of("table;role;person_key",
                    "persons;root;id=person",
                    "mdm_records;root;id=record",
                    "person_records;root;person_id=person"));

    static final String LINKS = "id,from_dataset,from_table,from_columns,to_dataset,to_table,to_columns,kind,key_rule,when,slice\n"
            + "bnk.ops.reference>sto.orders,bnk,ops,reference,sto,orders,id,fk_input,strip:O-,kind=1,touch\n";

    /** Строки поддельного мира: набор → таблица → строки TSV (порядок — по ключу). */
    static Map<String, Map<String, List<String>>> world() {
        Map<String, Map<String, List<String>>> w = new LinkedHashMap<>();
        Map<String, List<String>> s = new LinkedHashMap<>(), b = new LinkedHashMap<>(), u = new LinkedHashMap<>();
        w.put("sto", s);
        w.put("bnk", b);
        w.put("sup", u);
        List<String> cities = new ArrayList<>(), customers = new ArrayList<>(), orders = new ArrayList<>(), gifts = new ArrayList<>(), moves = new ArrayList<>();
        for (int c = 1; c <= 5; c++) cities.add(c + "\tГород " + c);
        for (int c = 1; c <= CUSTOMERS; c++) customers.add(c + "\t" + (1 + c % 5));
        int o = 0;
        for (int c = 1; c <= CUSTOMERS; c++) for (int k = 0; k < 2; k++) orders.add(++o + "\t" + c + "\t" + (100 + o) + ".50\t" + (NOW - 86_400L * (o % 60)));
        for (int g = 1; g <= 150; g++) {
            gifts.add(g + "\t" + (1 + g % CUSTOMERS) + "\t" + (g % 3 == 0 ? "" : String.valueOf(1 + (g * 7) % CUSTOMERS)) + "\t" + (g % 2 == 0 ? "big" : "small"));
        }
        for (int m = 1; m <= 300; m++) moves.add(m + "\t" + (m % 2 == 0 ? String.valueOf(1 + m % o) : "") + "\t" + (NOW - 86_400L * (m % 90)) + "\t" + (m % 7) + ".25");
        s.put("cities", cities);
        s.put("customers", customers);
        s.put("orders", orders);
        s.put("gifts", gifts);
        s.put("moves", moves);
        List<String> notes = new ArrayList<>();
        for (int n = 1; n <= 400; n++) notes.add(n + "\t" + n + "\t" + (1 + n % 5));
        s.put("notes", notes);
        List<String> visits = new ArrayList<>();
        for (int v = 1; v <= 300; v++) visits.add(v + "\t" + (v % 3 == 0 ? String.valueOf(1 + v % CUSTOMERS) : "") + "\t" + (v % 3 == 1 ? String.valueOf(v) : ""));
        s.put("visits", visits);
        // банк: клиенты 1…100 — свои люди (люди 201…300), клиенты 101…160 — покупатели 1…60; ещё 161…180 — вне истины
        List<String> clients = new ArrayList<>(), ops = new ArrayList<>();
        for (int c = 1; c <= 180; c++) clients.add(c + "\t" + (c % 4 == 0 ? "t" : "f"));
        int op = 0;
        for (int c = 1; c <= 180; c++) {
            for (int k = 0; k < 3; k++) {
                op++;
                // покупатель платит свой заказ; прочие — чужой заказ (касание) или без ссылки
                String ref = c > 100 && c <= 160 ? "O-" + (2 * (c - 100) - 1) : k == 0 ? "O-" + (1 + (op * 13) % 400) : "";
                ops.add(op + "\t" + c + "\t" + (ref.isEmpty() ? 2 : 1) + "\t" + ref);
            }
        }
        b.put("clients", clients);
        b.put("ops", ops);
        // истина: люди 1…200 — покупатели, 201…300 — свои клиенты банка; записи — (источник + 1)·10⁸ + ключ
        List<String> persons = new ArrayList<>(), mdm = new ArrayList<>(), pr = new ArrayList<>();
        for (int p = 1; p <= CUSTOMERS + OWN_CLIENTS; p++) persons.add(String.valueOf(p));
        List<long[]> recs = new ArrayList<>();
        for (int c = 1; c <= CUSTOMERS; c++) recs.add(new long[]{100_000_000L + c, c, 0, c});
        for (int c = 1; c <= 160; c++) recs.add(new long[]{200_000_000L + c, c <= 100 ? CUSTOMERS + c : c - 100, 1, c});
        recs.sort((x, y) -> Long.compare(x[0], y[0]));
        for (long[] r : recs) {
            mdm.add(r[0] + "\t" + (r[2] == 0 ? "kremen\tsto-data-v1\tcustomers" : "draupnir\tbnk-data-v1\tclients") + "\t" + r[3]);
            pr.add(r[0] + "\t" + r[1]);
        }
        u.put("persons", persons);
        u.put("mdm_records", mdm);
        u.put("person_records", pr);
        return w;
    }

    static void writeFull(Path dir, Schema schema, Map<String, List<String>> rows, Map<String, Object> extra) throws Exception {
        Files.createDirectories(dir);
        List<Object> files = new ArrayList<>();
        for (Table t : schema.tables()) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] text = (t.header() + "\n" + String.join("", rows.getOrDefault(t.name(), List.of()).stream().map(x -> x + "\n").toList()))
                    .getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(dir.resolve(t.name() + ".tsv.gz")))) {
                out.write(text);
            }
            Map<String, Object> f = new LinkedHashMap<>();
            f.put("name", t.name() + ".tsv.gz");
            f.put("table", t.name());
            f.put("rows", (long) rows.getOrDefault(t.name(), List.of()).size());
            f.put("sha256_tsv", HexFormat.of().formatHex(md.digest(text)));
            files.add(f);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("version", schema.version());
        m.put("profile", "full");
        m.put("scale", "1.0");
        m.put("period", Map.of("now", "2027-09-01T00:00:00Z"));
        m.putAll(extra);
        m.put("files", files);
        Files.writeString(dir.resolve("manifest.json"), Json.write(m), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("schema-tables.sql"), "-- " + schema.version() + "\n", StandardCharsets.UTF_8);
    }

    static Plan plan() {
        Map<String, Schema> schemas = new LinkedHashMap<>();
        schemas.put("sto", sto());
        schemas.put("bnk", bnk());
        schemas.put("sup", sup());
        Map<String, RoleFile.Roles> roles = new LinkedHashMap<>();
        for (String c : schemas.keySet()) roles.put(c, RoleFile.parse(c, ROLES.get(c), c));
        return Plan.build(schemas, roles, LinkFile.parse(LINKS, "links"), c -> c.equals("sto") ? Map.of("Visits", new VisitsRule()) : Map.of());
    }

    /** Визит клиента — свой, если клиент свой; визит без клиента с заказом — отложен: берётся, если заказ в срезе. */
    static final class VisitsRule implements SliceRule {
        OwnKeys customers;
        int customer, order;

        @Override
        public void bind(RuleContext ctx) {
            customers = ctx.own("customers");
            customer = ctx.col("customer_id");
            order = ctx.col("order_id");
        }

        @Override
        public boolean keep(Row row) {
            return !row.isNull(customer) && customers.contains(row.asLong(customer));
        }

        @Override
        public boolean deferred(Row row) {
            return row.isNull(customer) && !row.isNull(order);
        }
    }

    static final List<SliceProfile> PROFILES = List.of(SliceProfile.parse("t-small=0.15"), SliceProfile.parse("t-big=0.4"));

    static Path build(Path tmp, String name) throws Exception {
        Path full = tmp.resolve("full");
        Map<String, Map<String, List<String>>> w = world();
        if (!Files.exists(full.resolve("sup"))) {
            writeFull(full.resolve("sto"), sto(), w.get("sto"), Map.of());
            writeFull(full.resolve("bnk"), bnk(), w.get("bnk"), Map.of());
            writeFull(full.resolve("sup"), sup(), w.get("sup"), Map.of("inputs", List.of(Map.of("input", "store_customers", "rows", CUSTOMERS))));
        }
        Plan plan = plan();
        Path state = tmp.resolve(name + "-state"), out = tmp.resolve(name + "-out");
        SliceRun run = new SliceRun(plan, PROFILES, state, full + "/{code}", s -> { });
        run.copyTruth(full.resolve("sup"));
        assertEquals(List.of("sup", "bnk", "sto"), plan.visitOrder(), "поздние по графу — раньше, владельцы — раньше");
        for (String c : plan.visitOrder()) SliceCli.visit(run, c);
        for (String c : List.of("sup", "bnk", "sto")) if (run.needsRevisit(c)) SliceCli.revisit(run, c);
        for (String c : plan.order) SliceCli.assemble(run, c, out);
        assertTrue(SliceCli.report(run, out), "самопроверки среза");
        return out;
    }

    static List<String> rows(Path f) throws IOException {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f)), StandardCharsets.UTF_8))) {
            r.readLine();
            for (String l = r.readLine(); l != null; l = r.readLine()) out.add(l);
        }
        return out;
    }

    static Set<String> col(List<String> rows, int i) {
        Set<String> s = new HashSet<>();
        for (String r : rows) {
            String[] f = r.split("\t", -1);
            if (!f[i].isEmpty()) s.add(f[i]);
        }
        return s;
    }

    @Test
    @SuppressWarnings("unchecked")
    void slicesTinyWorld(@TempDir Path tmp) throws Exception {
        Path out = build(tmp, "a");
        Map<String, Map<String, List<String>>> w = world();
        for (SliceProfile p : PROFILES) {
            Path d = out.resolve(p.name());
            Map<String, Object> doc = (Map<String, Object>) Json.parse(Files.readString(d.resolve("slice.json"), StandardCharsets.UTF_8));
            assertEquals(Boolean.TRUE, doc.get("ok"), p.name());
            // подмножество full, порядок как в full
            for (String code : List.of("sto", "bnk", "sup")) {
                for (Map.Entry<String, List<String>> t : w.get(code).entrySet()) {
                    List<String> got = rows(d.resolve(code).resolve(t.getKey() + ".tsv.gz"));
                    List<String> full = t.getValue();
                    int i = 0;
                    for (String r : got) {
                        while (i < full.size() && !full.get(i).equals(r)) i++;
                        assertTrue(i < full.size(), code + "." + t.getKey() + ": строки нет в full или не по порядку: " + r);
                    }
                }
            }
            List<String> orders = rows(d.resolve("sto/orders.tsv.gz")), customers = rows(d.resolve("sto/customers.tsv.gz"));
            Set<String> custIds = col(customers, 0), orderIds = col(orders, 0);
            // операция банка с ссылкой на заказ (вид 1) — заказ в срезе (своё или касание)
            for (String r : rows(d.resolve("bnk/ops.tsv.gz"))) {
                String[] f = r.split("\t", -1);
                if (f[2].equals("1")) assertTrue(orderIds.contains(f[3].substring(2)), "заказ операции " + r);
            }
            // вторая сторона подарка — касанием; одной своей стороны довольно только у «big»
            Set<String> seedIds = col(rows(d.resolve("slice/slice_persons.tsv.gz")).stream().filter(x -> x.endsWith("\tseed")).toList(), 0);
            for (String r : rows(d.resolve("sto/gifts.tsv.gz"))) {
                String[] f = r.split("\t", -1);
                assertTrue(custIds.contains(f[1]) && (f[2].isEmpty() || custIds.contains(f[2])), "стороны подарка " + r);
                boolean both = seedIds.contains(f[1]) && (f[2].isEmpty() || seedIds.contains(f[2]));
                assertTrue(both || f[3].equals("big"), "подарок с одной своей стороной — только big: " + r);
            }
            // окно: движение без заказа — только 30 суток до «сейчас»
            for (String r : rows(d.resolve("sto/moves.tsv.gz"))) {
                String[] f = r.split("\t", -1);
                if (f[1].isEmpty()) assertTrue(Long.parseLong(f[2]) >= NOW - 30 * 86_400L, "окно " + r);
            }
            // «если цель в срезе»: заметка — ровно у заказов среза (своих и касанием)
            Set<String> noteOrders = col(rows(d.resolve("sto/notes.tsv.gz")), 1);
            assertEquals(orderIds, noteOrders, "заметки — у заказов среза");
            for (String r : rows(d.resolve("sto/visits.tsv.gz"))) {
                String[] f = r.split("\t", -1);
                assertTrue(!f[1].isEmpty() ? custIds.contains(f[1]) : orderIds.contains(f[2]), "визит " + r);
            }
            long anonInSlice = rows(d.resolve("sto/visits.tsv.gz")).stream().filter(x -> x.split("\t", -1)[1].isEmpty()).count();
            long anonWanted = w.get("sto").get("visits").stream().map(x -> x.split("\t", -1))
                    .filter(f -> f[1].isEmpty() && !f[2].isEmpty() && orderIds.contains(f[2])).count();
            assertEquals(anonWanted, anonInSlice, "визиты без клиента — ровно у заказов среза");
            List<String> persons = rows(d.resolve("slice/slice_persons.tsv.gz"));
            assertTrue(persons.stream().anyMatch(x -> x.endsWith("\tseed")) && persons.stream().anyMatch(x -> x.endsWith("\ttouch")), "зёрна и касание");
            Map<String, Object> links = (Map<String, Object>) doc.get("links");
            Map<String, Object> l = (Map<String, Object>) links.get("bnk.ops.reference>sto.orders");
            assertEquals(0L, ((Number) l.get("orphans")).longValue());
        }
        // вложенность: строки меньшего среза — в большем
        for (String code : List.of("sto", "bnk")) {
            for (String t : w.get(code).keySet()) {
                Set<String> small = new HashSet<>(rows(out.resolve("t-small").resolve(code).resolve(t + ".tsv.gz")));
                Set<String> big = new HashSet<>(rows(out.resolve("t-big").resolve(code).resolve(t + ".tsv.gz")));
                Set<String> seedsSmall = col(rows(out.resolve("t-small/slice/slice_persons.tsv.gz")).stream().filter(x -> x.endsWith("seed")).toList(), 0);
                Set<String> seedsBig = col(rows(out.resolve("t-big/slice/slice_persons.tsv.gz")).stream().filter(x -> x.endsWith("seed")).toList(), 0);
                assertTrue(seedsBig.containsAll(seedsSmall), "зёрна вложены");
                if (t.equals("orders") || t.equals("ops")) {
                    // «своё» вложено (касание может отличаться)
                    assertTrue(big.size() >= small.size(), code + "." + t);
                }
            }
        }
        // детерминизм: второй прогон — те же sha256_tsv
        Path again = build(tmp, "b");
        for (SliceProfile p : PROFILES) {
            for (String code : List.of("sto", "bnk", "sup")) {
                String a = Files.readString(out.resolve(p.name()).resolve(code).resolve("manifest.json"));
                String b = Files.readString(again.resolve(p.name()).resolve(code).resolve("manifest.json"));
                assertEquals(a, b, "манифест " + code + " " + p.name());
            }
            Map<String, Object> a = (Map<String, Object>) Json.parse(Files.readString(out.resolve(p.name()).resolve("slice.json")));
            Map<String, Object> b = (Map<String, Object>) Json.parse(Files.readString(again.resolve(p.name()).resolve("slice.json")));
            assertEquals(a.get("members"), b.get("members"));
            assertEquals(a.get("datasets"), b.get("datasets"));
        }
    }
}
