package io.hammerhall.data.air.dump;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Выгрузка pg_dump в виде текстового SQL ({@code .sql} или {@code .sql.gz}) — потоком, за один проход: блоки
 * {@code COPY bookings.<таблица> (<поля>) FROM stdin;} … {@code \.} отдаются посетителю строка за строкой, sha256
 * файла (байтов на диске, до распаковки) считается в том же проходе. Распакованное на диск не пишется, в памяти — одна
 * строка. Порядок блоков — любой; блоки других схем пропускаются; остальной SQL (SET, CREATE, ALTER) не разбирается.
 *
 * <p>Выгрузка может быть <b>частями</b> — файл, разрезанный по байтам ({@code split -b}: {@code …sql.gz.part-000},
 * {@code …part-001}, …): части читаются подряд как один поток (как {@code cat} частей по порядку), sha256 — у каждой
 * части своя. Одна часть — обычный файл.
 *
 * <p>Строки вне блоков COPY — SQL и команды psql — пропускаются, какими бы они ни были: так и пара команд
 * &#92;restrict КЛЮЧ / &#92;unrestrict КЛЮЧ (pg_dump 16.10 и новее), и &#92;connect, и {@code SET transaction_timeout = 0}
 * (pg_dump 17) ничего не меняют. Внутри блока COPY такая строка была бы строкой данных (так её прочёл бы и psql).
 */
public final class CopyDump {
    /** Заголовок блока — как у сборки {@code air-data-v1}: схема {@code bookings}, поля — в скобках через запятую. */
    static final Pattern COPY = Pattern.compile("^COPY bookings\\.(\\w+) \\((.*)\\) FROM stdin;$");
    /** Любой другой блок COPY — его строки не SQL, их надо пропустить до {@code \.}. */
    static final Pattern ANY_COPY = Pattern.compile("^COPY \\S+ .*FROM stdin;$");

    private CopyDump() {
    }

    /** Строки одного блока. */
    public interface Block {
        void row(CopyRow r) throws IOException;

        default void end() throws IOException {
        }
    }

    /** Что делать с блоком таблицы; {@code null} — пропустить. Поля — из заголовка COPY, в его порядке. */
    public interface Visitor {
        Block begin(String table, List<String> columns) throws IOException;
    }

    /** Часть выгрузки: имя файла, размер, sha256 байтов на диске. */
    public record Part(String file, long bytes, String sha256) {
    }

    /**
     * Итог прохода: части (sha256 и размер каждой), строк в блоках по таблицам (в порядке блоков в выгрузке), полей с
     * экранированием по таблицам (их значения разобраны так же, как остальные, но в выпуске их быть не должно).
     */
    public record Result(List<Part> parts, Map<String, Long> rows, Map<String, Long> escaped) {
        public Result {
            parts = List.copyOf(parts);
        }

        /** Байтов во всех частях. */
        public long bytes() {
            long n = 0;
            for (Part p : parts) n += p.bytes();
            return n;
        }

        /** sha256 выгрузки из одной части; частей несколько — ошибка (у каждой своя сумма: {@link #parts}). */
        public String sha256() {
            if (parts.size() != 1) throw new IllegalStateException("выгрузка из " + parts.size() + " частей: sha256 — у каждой своя");
            return parts.getFirst().sha256();
        }

        /** sha256 частей по порядку. */
        public List<String> sha256s() {
            List<String> out = new ArrayList<>();
            for (Part p : parts) out.add(p.sha256());
            return out;
        }
    }

    public static Result read(Path file, Visitor visitor) throws IOException {
        return read(List.of(file), visitor);
    }

    /** Выгрузка из частей {@code parts} — по порядку, одним потоком; одна часть — обычный файл. */
    public static Result read(List<Path> parts, Visitor visitor) throws IOException {
        if (parts.isEmpty()) throw new IllegalArgumentException("нет частей выгрузки");
        Map<String, Long> rows = new LinkedHashMap<>();
        Map<String, Long> escaped = new LinkedHashMap<>();
        String where = parts.size() == 1 ? parts.getFirst().toString()
                : parts.getFirst() + " (и ещё частей: " + (parts.size() - 1) + ")";
        try (Parts disk = new Parts(parts);
             BufferedInputStream raw = new BufferedInputStream(disk, 1 << 16)) {
            raw.mark(2);
            int b0 = raw.read(), b1 = raw.read();
            raw.reset();
            boolean gz = b0 == 0x1f && b1 == 0x8b;
            if (!gz && parts.size() > 1) {
                throw new IOException(where + ": выгрузка частями — это разрезанный .sql.gz, а первая часть не начинается с "
                        + "заголовка gzip: части не по порядку (как cat …part-000 …part-001 …)?");
            }
            try {
                InputStream text = gz ? new GZIPInputStream(raw, 1 << 16) : raw;
                new Lines(text, visitor, rows, escaped, where).run();
            } catch (java.util.zip.ZipException | java.io.EOFException e) {
                throw new IOException(where + ": поток gzip повреждён или оборван" + (parts.size() > 1
                        ? " — не все части или не по порядку (как cat …part-000 …part-001 …)" : "") + ": " + e, e);
            }
            // хвост за последним членом gzip (если есть) — тоже в сумму: sha256 — всех байтов каждой части
            byte[] tmp = new byte[1 << 16];
            while (raw.read(tmp) >= 0) {
                // только досчитать сумму
            }
            return new Result(disk.finish(), rows, escaped);
        }
    }

    /** Части подряд одним потоком; у каждой — своя sha256 и размер, считаются по мере чтения. */
    private static final class Parts extends InputStream {
        private final List<Path> files;
        private final List<Part> done = new ArrayList<>();
        private int index = -1;
        private InputStream cur;
        private MessageDigest sha;
        private long bytes;

        Parts(List<Path> files) throws IOException {
            this.files = List.copyOf(files);
            for (Path f : this.files) if (!Files.isRegularFile(f)) throw new IOException("нет файла выгрузки " + f);
            advance();
        }

        private void advance() throws IOException {
            if (cur != null) {
                cur.close();
                cur = null;
                done.add(new Part(files.get(index).getFileName().toString(), bytes, HexFormat.of().formatHex(sha.digest())));
            }
            if (++index >= files.size()) return;
            try {
                sha = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
            bytes = 0;
            cur = new DigestInputStream(Files.newInputStream(files.get(index)), sha);
        }

        @Override
        public int read() throws IOException {
            byte[] b = new byte[1];
            int n = read(b, 0, 1);
            return n < 0 ? -1 : b[0] & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            while (cur != null) {
                int n = cur.read(b, off, len);
                if (n > 0) {
                    bytes += n;
                    return n;
                }
                if (n < 0) advance();
            }
            return -1;
        }

        /**
         * Сколько можно прочесть без ожидания; на границе частей — 1, если части ещё есть: {@link GZIPInputStream}
         * ищет следующий член gzip, только если {@code available() > 0}, а граница члена может прийтись на границу частей.
         */
        @Override
        public int available() throws IOException {
            if (cur == null) return 0;
            int a = cur.available();
            return a > 0 ? a : index < files.size() - 1 ? 1 : 0;
        }

        /** Все части дочитаны: их размеры и суммы; размер прочитанного не совпал с размером файла — ошибка. */
        List<Part> finish() throws IOException {
            if (cur != null || done.size() != files.size()) throw new IllegalStateException("части дочитаны не до конца");
            for (int i = 0; i < files.size(); i++) {
                long size = Files.size(files.get(i));
                if (size != done.get(i).bytes()) {
                    throw new IOException(files.get(i) + ": прочитано " + done.get(i).bytes() + " байт, а размер файла — "
                            + size + ": файл менялся во время чтения");
                }
            }
            return List.copyOf(done);
        }

        @Override
        public void close() throws IOException {
            if (cur != null) cur.close();
            cur = null;
        }
    }

    /** Разбор строк: вне блока — поиск заголовка COPY, в блоке — строки до {@code \.}. */
    private static final class Lines {
        private final InputStream in;
        private final Visitor visitor;
        private final Map<String, Long> rows, escaped;
        private final String file;
        private byte[] buf = new byte[1 << 20];
        private int len, pos;
        private long line;
        private final CopyRow row = new CopyRow();

        Lines(InputStream in, Visitor visitor, Map<String, Long> rows, Map<String, Long> escaped, String file) {
            this.in = in;
            this.visitor = visitor;
            this.rows = rows;
            this.escaped = escaped;
            this.file = file;
        }

        /** Следующая строка — {@code buf[pos, end)} без {@code \n}; {@code -1} — конец файла. */
        private int next() throws IOException {
            while (true) {
                for (int i = pos; i < len; i++) {
                    if (buf[i] == '\n') {
                        line++;
                        return i;
                    }
                }
                if (pos > 0) {
                    System.arraycopy(buf, pos, buf, 0, len - pos);
                    len -= pos;
                    pos = 0;
                }
                if (len == buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
                int n = in.read(buf, len, buf.length - len);
                if (n < 0) {
                    if (len == 0) return -1;
                    // последняя строка без \n
                    if (len == buf.length) buf = java.util.Arrays.copyOf(buf, buf.length + 1);
                    buf[len] = '\n';
                    len++;
                    continue;
                }
                len += n;
            }
        }

        void run() throws IOException {
            String table = null;
            Block block = null;
            boolean inCopy = false;
            int width = 0;
            long count = 0, esc = 0;
            List<String> seen = new ArrayList<>();
            int e;
            while ((e = next()) >= 0) {
                int s = pos;
                pos = e + 1;
                if (!inCopy) {
                    if (e - s < 5 || buf[s] != 'C' || buf[s + 1] != 'O' || buf[s + 2] != 'P' || buf[s + 3] != 'Y') continue;
                    String l = new String(buf, s, e - s, StandardCharsets.UTF_8);
                    Matcher m = COPY.matcher(l);
                    if (m.matches()) {
                        table = m.group(1);
                        if (seen.contains(table)) throw new IOException(file + ": блок COPY таблицы " + table + " — второй раз");
                        seen.add(table);
                        List<String> cols = new ArrayList<>();
                        for (String c : m.group(2).split(",")) {
                            String t = c.strip();
                            if (t.length() >= 2 && t.startsWith("\"") && t.endsWith("\"")) t = t.substring(1, t.length() - 1);
                            cols.add(t);
                        }
                        width = cols.size();
                        block = visitor.begin(table, List.copyOf(cols));
                        inCopy = true;
                        count = 0;
                        esc = 0;
                    } else if (ANY_COPY.matcher(l).matches()) {
                        table = null;
                        block = null;
                        inCopy = true;
                    }
                    continue;
                }
                if (e - s == 2 && buf[s] == '\\' && buf[s + 1] == '.') {
                    if (table != null) {
                        if (block != null) block.end();
                        rows.put(table, count);
                        escaped.put(table, esc);
                    }
                    inCopy = false;
                    table = null;
                    block = null;
                    continue;
                }
                if (table == null) continue;
                count++;
                if (block == null) continue;
                row.set(buf, s, e, line);
                if (row.size() != width) {
                    throw new IOException(file + ", строка " + line + ": полей " + row.size() + ", в заголовке COPY "
                            + table + " — " + width);
                }
                if (row.anyBackslash()) for (int i = 0; i < width; i++) if (row.escaped(i)) esc++;
                block.row(row);
            }
            if (inCopy) throw new IOException(file + ": выгрузка оборвана внутри блока COPY " + table);
        }
    }
}
