package io.hammerhall.data.core.slice;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.Integrity;
import io.hammerhall.data.core.io.GzipTsvFile;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.world.WorldSlice;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Сборка набора среза: части таблиц слиянием по номеру строки → значения по типам схемы → {@link TableSink} (порядок
 * {@code orderBy}, проверки типов) и {@link Integrity} набора (ключи, UNIQUE, ссылки — 0 нарушений). Записанное
 * обязано совпасть с исходными строками {@code full} байт в байт ({@code sha256_tsv} записанного = {@code sha256}
 * склеенных строк). DDL и загрузчик — из выпуска {@code full}, {@code manifest.json} — свой.
 */
public final class Assemble {
    /** Тексты выпуска, которые срез берёт из {@code full} как есть. */
    public static final List<String> TEXTS = List.of("schema-tables.sql", "schema-constraints.sql", "load-postgres.psql", "LICENSE");
    public static final String TOOL = "slice 0.1.0";

    private Assemble() {
    }

    /** Значение поля TSV по типу схемы (как его кладёт генератор: целые и моменты — {@code Long}). */
    static Object value(Column c, String s) {
        if (s == null) return null;
        return switch (c.type()) {
            case SMALLINT, INT, BIGINT, MOMENT -> Long.parseLong(s);
            case MONEY, DECIMAL -> new BigDecimal(s);
            case DOUBLE -> Double.valueOf(s);
            case TEXT, JSON -> s;
            case BOOL -> switch (s) {
                case "t" -> Boolean.TRUE;
                case "f" -> Boolean.FALSE;
                default -> throw new IllegalArgumentException(c.name() + ": не t/f: " + s);
            };
            case DATE -> LocalDate.parse(s);
        };
    }

    /** Собрать набор {@code code} среза {@code ps} в {@code out/<срез>/<код>/}; провал самопроверки — исключение. */
    @SuppressWarnings("unchecked")
    static Map<String, Object> run(SliceRun run, SliceRun.PState ps, Plan.DatasetPlan d, Path outRoot) throws IOException {
        Path out = outRoot.resolve(ps.profile.name()).resolve(d.code);
        Path tmp = outRoot.resolve(ps.profile.name()).resolve(d.code + ".tmp");
        deleteTree(tmp);
        Files.createDirectories(tmp);
        Schema schema = d.schema;
        Integrity integrity = new Integrity(schema, Integrity.Limits.fromSystem());
        List<String> all = new ArrayList<>();
        for (Table t : schema.tables()) all.add(t.name());
        integrity.plan(all);
        List<GzipTsvFile.Info> files = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        try {
            for (Table t : schema.tables()) {
                MessageDigest md = sha();
                md.update((t.header() + "\n").getBytes(StandardCharsets.UTF_8));
                TableSink sink = new TableSink(t, TableSink.Mode.STREAM, tmp, 6, integrity);
                List<Column> cols = t.columns();
                try (Parts.Merge m = new Parts.Merge(run.parts(ps, d.code, t.name()))) {
                    TsvReader.Line l = new TsvReader.Line();
                    Object[] v = new Object[cols.size()];
                    while (m.next(l)) {
                        if (l.fields() != cols.size()) throw new IOException(t + ": строка " + l.ordinal() + " — полей " + l.fields());
                        md.update(l.bytes(), l.start(), l.end() - l.start());
                        md.update((byte) '\n');
                        v = new Object[cols.size()];
                        for (int i = 0; i < v.length; i++) v[i] = value(cols.get(i), l.text(i));
                        sink.add(v);
                    }
                }
                GzipTsvFile.Info info = sink.close();
                String want = HexFormat.of().formatHex(md.digest());
                if (!want.equals(info.sha256Tsv())) {
                    errors.add(t.name() + ": записанное не равно строкам full (sha256_tsv " + info.sha256Tsv() + " ≠ " + want + ")");
                }
                files.add(info);
            }
            CheckReport report = new CheckReport();
            integrity.report(report);
            for (CheckReport.Result r : report.results()) if (!r.ok()) errors.add(r.name() + ": " + r.detail());
        } finally {
            integrity.close();
        }
        if (!errors.isEmpty()) throw new IOException(d.code + " (" + ps.profile.name() + "): самопроверка сборки не прошла:\n  " + String.join("\n  ", errors));
        Path full = run.release(d.code);
        Path fm = full.resolve("manifest.json");
        byte[] fmBytes = Files.readAllBytes(fm);
        Map<String, Object> m = (Map<String, Object>) Json.parse(new String(fmBytes, StandardCharsets.UTF_8));
        // набор из одних справочников и рядов мира («Мир») — в срезе целиком: профиль full, как у выпуска
        boolean whole = d.tables.values().stream().allMatch(Plan.TablePlan::whole);
        Map<String, Object> man = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            switch (e.getKey()) {
                case "profile" -> man.put("profile", whole ? e.getValue() : ps.profile.name());
                case "scale" -> man.put("scale", whole ? e.getValue() : String.valueOf(ps.profile.share()));
                case "files", "world_slice" -> {
                    // поле среза — перед файлами
                }
                default -> man.put(e.getKey(), e.getValue());
            }
        }
        man.put("world_slice", worldSlice(ps.profile, fmBytes));
        List<Object> fl = new ArrayList<>();
        for (GzipTsvFile.Info f : files) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", f.name());
            e.put("table", f.name().substring(0, f.name().length() - ".tsv.gz".length()));
            e.put("rows", f.rows());
            e.put("bytes", f.bytes());
            e.put("sha256", f.sha256());
            e.put("sha256_tsv", f.sha256Tsv());
            fl.add(e);
        }
        man.put("files", fl);
        Files.writeString(tmp.resolve("manifest.json"), Json.write(man), StandardCharsets.UTF_8);
        for (String x : TEXTS) {
            Path src = full.resolve(x);
            if (Files.isRegularFile(src)) Files.copy(src, tmp.resolve(x), StandardCopyOption.REPLACE_EXISTING);
        }
        Path src = full.resolve("SOURCE.md");
        if (Files.isRegularFile(src)) {
            String note = "> Срез мира `" + ps.profile.name() + "` — вырезка из выпуска `full` (доля людей "
                    + ps.profile.share() + ", сквозным — вес " + WorldSlice.CROSS_WEIGHT + "): строки — как в `full`, id — с дырами; "
                    + "числа строк ниже — у `full`, у среза — `manifest.json`.\n\n";
            Files.writeString(tmp.resolve("SOURCE.md"), note + Files.readString(src, StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        }
        deleteTree(out);
        Disk.move(tmp, out);
        return man;
    }

    /**
     * Набор, который строит генератор ({@code hld --slice}): его выпуск уже в {@code out/<срез>/<код>/} — пометить
     * манифест срезом ({@code profile}, {@code scale}, {@code world_slice}); поля генератора (в т. ч. {@code slice} —
     * ключи среза) не трогаются. Нужен {@code manifest.json} выпуска {@code full} набора (в {@code --full} или копии).
     */
    @SuppressWarnings("unchecked")
    static Map<String, Object> relabel(SliceRun run, SliceRun.PState ps, Plan.DatasetPlan d, Path outRoot) throws IOException {
        Path dir = outRoot.resolve(ps.profile.name()).resolve(d.code);
        Path mf = dir.resolve("manifest.json");
        if (!Files.isRegularFile(mf)) throw new IOException(d.code + ": нет выпуска генератора в " + dir + " — сначала шаг генератора");
        Map<String, Object> m = (Map<String, Object>) Json.parse(Files.readString(mf, StandardCharsets.UTF_8));
        Path fm = run.release(d.code).resolve("manifest.json");
        if (!Files.isRegularFile(fm)) throw new IOException(d.code + ": нет manifest.json выпуска full (" + fm + ")");
        Map<String, Object> man = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : m.entrySet()) {
            switch (e.getKey()) {
                case "profile" -> man.put("profile", ps.profile.name());
                case "scale" -> man.put("scale", String.valueOf(ps.profile.share()));
                case "files", "world_slice" -> {
                    // ниже
                }
                default -> man.put(e.getKey(), e.getValue());
            }
        }
        man.put("world_slice", worldSlice(ps.profile, Files.readAllBytes(fm)));
        man.put("files", m.get("files"));
        Files.writeString(mf, Json.write(man), StandardCharsets.UTF_8);
        return man;
    }

    /** Поле {@code world_slice} манифеста набора среза. */
    static Map<String, Object> worldSlice(SliceProfile p, byte[] fullManifest) {
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("profile", p.name());
        w.put("seed", WorldSlice.SEED);
        w.put("stream", WorldSlice.STREAM);
        w.put("share", String.valueOf(p.share()));
        w.put("weight", WorldSlice.CROSS_WEIGHT);
        w.put("tool", TOOL);
        MessageDigest md = sha();
        w.put("full_manifest_sha256", HexFormat.of().formatHex(md.digest(fullManifest)));
        return w;
    }

    static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static void deleteTree(Path dir) throws IOException {
        Disk.deleteTree(dir);
    }
}
