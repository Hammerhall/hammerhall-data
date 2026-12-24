package io.hammerhall.data.hld.slice;

import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.hld.HldSlice;
import io.hammerhall.data.hld.io.Tsv;
import io.hammerhall.data.hld.model.Src;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Самопроверка книги среза мира снаружи генератора (спецификация среза, §6 п. 8): выход {@code generate --slice ПАПКА}
 * сверяется с ожиданиями {@code full} и с папкой ключей. Генератор её не зовёт — файлы выпуска набора не меняются.
 *
 * <ol>
 *   <li>оборотка (юрлицо × счёт × месяц) — та же, что у {@code full}: {@code manifest.book} = ожиданиям;</li>
 *   <li>таблицы вне среза: 31 — те же {@code rows} и {@code sha256_tsv}, что у {@code full}; три с номерами документов
 *       ({@link #SAME_ROWS}) — те же {@code rows}; шесть по срезу ({@link #BY_SLICE}) — числом в отчёт;</li>
 *   <li>выход привязан к ключам: поле {@code slice} манифеста — десять таблиц папки, их строки и {@code sha256_tsv};</li>
 *   <li>«по одному» ⇒ в срезе: ключ документа и проводки (тройка источника) на таблицу среза и
 *       {@code courier_deliveries.shipment_id} — строка папки;</li>
 *   <li>в срезе ⇒ по одному: ключ папки без документа — только не дошедший до книги (статус, время вне окна, отгрузка
 *       не своим курьером); «дошло» знает генератор — его строки самопроверок читаются из журнала прогона.</li>
 * </ol>
 * Запуск: {@code java … io.hammerhall.data.hld.slice.HldSliceCheck --out ВЫХОД --slice ПАПКА --expected ОЖИДАНИЯ.json
 * [--log ЖУРНАЛ] [--json ИТОГ.json]}; код выхода 0 — сошлось, 1 — нарушения, 2 — неверный вызов.
 */
public final class HldSliceCheck {
    /** Таблицы, строки которых зависят от среза. */
    public static final Set<String> BY_SLICE = Set.of("documents", "gl_lines", "courier_deliveries", "customer_invoices",
            "customer_invoice_lines", "bank_statement_lines");
    /** Строк — как в {@code full}, но в них номера документов (сводные документы среза — свои). */
    public static final Set<String> SAME_ROWS = Set.of("document_events", "supplier_invoices", "payment_allocations");
    /** Строки самопроверок генератора, обязательные в журнале прогона среза. */
    public static final List<String> GENERATOR_CHECKS = List.of(
            "срез: документ «по одному» (и доставка курьера) ⇔ строка источника в срезе",
            "срез: каждый ключ на таблицу среза (документы, проводки, доставки) — строка среза",
            "оборотка (юрлицо × счёт × месяц) по проводкам = по событиям источников");
    private static final Pattern REACHED = Pattern.compile("ключей среза (\\d+), дошли до книги (\\d+), по одному — (\\d+)");
    private static final Pattern ALL_PASSED = Pattern.compile("проверок: \\d+, все пройдены");

    private HldSliceCheck() {
    }

    /** Итог: нарушения (пусто — сошлось), строки отчёта, числа для {@code slice.json}. */
    public record Result(List<String> violations, List<String> lines, Map<String, Object> numbers) {
        public boolean ok() {
            return violations.isEmpty();
        }
    }

    private static final class Report {
        final List<String> bad = new ArrayList<>(), lines = new ArrayList<>();
        final Map<String, Object> numbers = new LinkedHashMap<>();

        void ok(String s) {
            lines.add("OK   " + s);
        }

        void fail(String s) {
            bad.add(s);
            lines.add("НЕТ  " + s);
        }
    }

    /**
     * @param out      выход генератора в режиме среза (manifest.json и таблицы)
     * @param slice    папка ключей ({@code <код>/<таблица>.tsv.gz})
     * @param expected ожидания {@code full} набора ({@code hld/expected/hld-data-v1-full.json}) или manifest.json
     *                 прогона профиля на тех же входах
     * @param log      журнал прогона генератора; {@code null} — строки генератора не сверяются
     */
    public static Result check(Path out, Path slice, Path expected, Path log) throws IOException {
        Report r = new Report();
        Path mf = out.resolve("manifest.json");
        if (!Files.isRegularFile(mf)) {
            r.fail("нет " + mf + ": генератор не выпустил книгу среза (самопроверка не пройдена?)");
            if (log != null && Files.isRegularFile(log)) generator(r, Files.readString(log, StandardCharsets.UTF_8));
            return new Result(r.bad, r.lines, r.numbers);
        }
        Map<String, Object> man = map(Json.parse(Files.readString(mf, StandardCharsets.UTF_8)));
        Map<String, Object> ref = map(Json.parse(Files.readString(expected, StandardCharsets.UTF_8)));
        Map<String, Object> refManifest = ref.containsKey("manifest") ? map(ref.get("manifest")) : ref;

        // 1. книга
        Object book = man.get("book"), refBook = refManifest.get("book");
        if (book != null && book.equals(refBook)) {
            Map<String, Object> b = map(book);
            r.ok("оборотка = full: строк " + b.get("trial_balance_rows") + ", sha256 " + b.get("trial_balance_sha256"));
        } else {
            r.fail("оборотка ≠ full: " + book + " против " + refBook);
        }
        r.numbers.put("book", book);

        // 2. таблицы вне среза
        Map<String, Map<String, Object>> outFiles = files(man), refFiles = files(ref);
        int same = 0;
        Map<String, Object> bySlice = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, Object>> e : refFiles.entrySet()) {
            String t = e.getKey();
            Map<String, Object> o = outFiles.get(t), x = e.getValue();
            if (o == null) {
                r.fail("нет таблицы " + t);
                continue;
            }
            if (BY_SLICE.contains(t)) {
                bySlice.put(t, o.get("rows"));
            } else if (SAME_ROWS.contains(t) ? o.get("rows").equals(x.get("rows"))
                    : o.get("rows").equals(x.get("rows")) && o.get("sha256_tsv").equals(x.get("sha256_tsv"))) {
                same++;
            } else {
                r.fail(t + ": строк " + o.get("rows") + (SAME_ROWS.contains(t) ? "" : ", sha256_tsv " + o.get("sha256_tsv"))
                        + " — у full " + x.get("rows") + (SAME_ROWS.contains(t) ? "" : ", " + x.get("sha256_tsv")));
            }
        }
        for (String t : outFiles.keySet()) if (!refFiles.containsKey(t)) r.fail("лишняя таблица " + t);
        int whole = (int) refFiles.keySet().stream().filter(t -> !BY_SLICE.contains(t)).count();
        if (same == whole) r.ok("таблицы вне среза = full: " + same + " из " + whole + "; по срезу — " + bySlice);
        r.numbers.put("tables_as_full", same);
        r.numbers.put("tables_by_slice", bySlice);

        // 3. поле slice манифеста — десять таблиц папки (генератор пишет список; упаковка может вложить его в keys)
        Map<String, BitSet> keys = new LinkedHashMap<>();
        Map<String, Map<String, Object>> declared = new LinkedHashMap<>();
        Object sl = man.get("slice");
        if (sl instanceof Map<?, ?> m && m.get("keys") != null) sl = m.get("keys");
        if (sl instanceof List<?> l) for (Object o : l) {
            Map<String, Object> e = map(o);
            declared.put(e.get("dataset") + "|" + e.get("table"), e);
        }
        int bound = 0;
        for (Src t : HldSlice.TABLES) {
            String k = t.dataset() + "|" + t.table();
            Path f = HldSlice.file(slice, t);
            if (!Files.isRegularFile(f)) {
                r.fail("в папке ключей нет " + f);
                keys.put(k, new BitSet());
                continue;
            }
            Tsv.Digest d = Tsv.digest(f);
            Map<String, Object> e = declared.get(k);
            if (e == null || !Long.valueOf(d.rows()).equals(num(e.get("rows"))) || !d.sha256Tsv().equals(e.get("sha256_tsv"))) {
                r.fail("manifest.slice " + t.code() + "/" + t.table() + ": " + e + " — у папки " + d.rows() + " строк, " + d.sha256Tsv());
            } else {
                bound++;
            }
            Tsv.Reader rd = Tsv.open(f, "id");
            BitSet b = new BitSet();
            rd.eachLong(rd.col("id"), v -> b.set(Math.toIntExact(v)));
            keys.put(k, b);
        }
        if (bound == HldSlice.TABLES.size() && declared.size() == bound) {
            r.ok("manifest.slice — десять таблиц папки ключей, строки и sha256_tsv совпали");
        } else if (declared.size() != HldSlice.TABLES.size()) {
            r.fail("manifest.slice: таблиц " + declared.size() + ", нужно " + HldSlice.TABLES.size());
        }

        // 4. «по одному» ⇒ в срезе
        Map<String, BitSet> individual = new LinkedHashMap<>();
        for (String k : keys.keySet()) individual.put(k, new BitSet());
        Map<String, long[]> outside = new LinkedHashMap<>();
        for (String table : List.of("documents", "gl_lines")) {
            boolean docs = table.equals("documents");
            Tsv.Reader rd = Tsv.open(out.resolve(table + ".tsv.gz"), "dataset", "source_table", "source_key");
            int cd = rd.col("dataset"), ct = rd.col("source_table"), ck = rd.col("source_key");
            rd.each(row -> {
                if (row.isNull(ck) || row.isNull(ct)) return;
                String k = row.get(cd) + "|" + row.get(ct);
                BitSet in = keys.get(k);
                if (in == null) return;
                long v = row.getLong(ck);
                if (v < 0 || v > Integer.MAX_VALUE || !in.get((int) v)) outside.computeIfAbsent(table + " → " + k, x -> new long[1])[0]++;
                else if (docs) individual.get(k).set((int) v);
            });
        }
        String ship = Src.table("sto-data-v1", "shipments").dataset() + "|shipments";
        Tsv.Reader cd = Tsv.open(out.resolve("courier_deliveries.tsv.gz"), "shipment_id");
        cd.eachLong(cd.col("shipment_id"), v -> {
            if (v < 0 || v > Integer.MAX_VALUE || !keys.get(ship).get((int) v)) {
                outside.computeIfAbsent("courier_deliveries → " + ship, x -> new long[1])[0]++;
            } else {
                individual.get(ship).set((int) v);
            }
        });
        if (outside.isEmpty()) {
            r.ok("каждый ключ документов, проводок и доставок на таблицу среза — строка папки ключей");
        } else {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, long[]> e : outside.entrySet()) sb.append(sb.isEmpty() ? "" : "; ").append(e.getKey()).append(' ').append(e.getValue()[0]);
            r.fail("ключи вне среза: " + sb);
        }

        // 5. в срезе ⇒ по одному (если дошло до книги): числа по таблицам; равенство — строкой генератора
        Map<String, Object> cover = new LinkedHashMap<>();
        for (Src t : HldSlice.TABLES) {
            String k = t.dataset() + "|" + t.table();
            BitSet in = keys.get(k), one = (BitSet) individual.get(k).clone();
            one.and(in);
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("keys", (long) in.cardinality());
            c.put("individual", (long) one.cardinality());
            c.put("not_in_book", (long) (in.cardinality() - one.cardinality()));
            cover.put(t.code() + "." + t.table(), c);
        }
        r.numbers.put("cover", cover);
        r.lines.add("     ключи среза: по одному / не дошли до книги — " + cover);
        if (log != null) generator(r, Files.readString(log, StandardCharsets.UTF_8));
        return new Result(r.bad, r.lines, r.numbers);
    }

    private static void generator(Report r, String log) {
        for (String need : GENERATOR_CHECKS) {
            String line = log.lines().filter(l -> l.contains(need)).findFirst().orElse(null);
            if (line == null || !line.strip().startsWith("OK")) r.fail("генератор: «" + need + "» — " + (line == null ? "нет строки" : line.strip()));
            else r.ok("генератор: " + line.strip().substring(2).strip());
        }
        Matcher m = REACHED.matcher(log);
        if (m.find()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("keys", Long.parseLong(m.group(1)));
            g.put("reached", Long.parseLong(m.group(2)));
            g.put("individual", Long.parseLong(m.group(3)));
            r.numbers.put("generator", g);
            if (!m.group(2).equals(m.group(3))) r.fail("генератор: дошли до книги " + m.group(2) + ", по одному " + m.group(3));
        }
        for (String l : log.lines().toList()) if (l.strip().startsWith("НЕТ ")) r.fail("генератор: " + l.strip());
        if (!ALL_PASSED.matcher(log).find()) r.fail("генератор: не все самопроверки пройдены");
    }

    private static Map<String, Map<String, Object>> files(Map<String, Object> m) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        Object f = m.get("files");
        if (f instanceof List<?> l) for (Object o : l) {
            Map<String, Object> e = map(o);
            out.put((String) e.get("table"), e);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        if (!(o instanceof Map<?, ?>)) throw new IllegalArgumentException("ожидался объект JSON, а не " + o);
        return (Map<String, Object>) o;
    }

    private static Long num(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }

    public static void main(String[] args) throws IOException {
        Map<String, String> opt = new LinkedHashMap<>();
        for (int i = 0; i + 1 < args.length; i += 2) {
            if (!args[i].startsWith("--")) break;
            opt.put(args[i].substring(2), args[i + 1]);
        }
        if (args.length % 2 != 0 || !opt.keySet().containsAll(List.of("out", "slice", "expected"))) {
            System.err.println("HldSliceCheck --out ВЫХОД --slice ПАПКА --expected ОЖИДАНИЯ.json [--log ЖУРНАЛ] [--json ИТОГ.json]");
            System.exit(2);
        }
        Result res = check(Path.of(opt.get("out")), Path.of(opt.get("slice")), Path.of(opt.get("expected")),
                opt.containsKey("log") ? Path.of(opt.get("log")) : null);
        for (String l : res.lines()) System.out.println(l);
        System.out.println(res.ok() ? "книга среза: всё сошлось" : "книга среза: нарушений " + res.violations().size());
        if (opt.containsKey("json")) {
            Map<String, Object> j = new LinkedHashMap<>();
            j.put("ok", res.ok());
            j.put("violations", res.violations());
            j.putAll(res.numbers());
            Files.writeString(Path.of(opt.get("json")), Json.write(j), StandardCharsets.UTF_8);
        }
        System.exit(res.ok() ? 0 : 1);
    }
}
