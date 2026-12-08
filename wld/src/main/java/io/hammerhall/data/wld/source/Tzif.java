package io.hammerhall.data.wld.source;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Пояс IANA из файла TZif (RFC 8536, версии 2+; IANA tz из снимка — {@code tzdata/zoneinfo/}): переходы блока данных с
 * 64-битными временами и правило из хвоста файла (строка POSIX TZ: {@code std offset [dst [offset] [,start,end]]}) — оно
 * действует после последнего перехода блока. Тип времени — смещение от UTC (секунды), флаг летнего времени
 * ({@code isdst}) и обозначение ({@code MSK}, {@code CEST}; у поясов без обозначения — цифры {@code +03}).
 */
public final class Tzif {
    /** Тип местного времени: смещение от UTC в секундах (восток — плюс), летнее ли, обозначение. */
    public record Type(int offset, boolean dst, String abbreviation) {
    }

    /** Переход: момент (секунды Unix) и тип до и после. */
    public record Transition(long at, Type before, Type after) {
    }

    private final String name;
    private final long[] times;
    private final Type[] after;
    private final Type initial;
    private final Posix footer;

    private Tzif(String name, long[] times, Type[] after, Type initial, Posix footer) {
        this.name = name;
        this.times = times;
        this.after = after;
        this.initial = initial;
        this.footer = footer;
    }

    public String name() {
        return name;
    }

    /** Разобрать файл TZif; версия 1 (без 64-битного блока и хвоста) — ошибка. */
    public static Tzif parse(byte[] data, String name) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(data);
        Header h1 = header(b, name);
        if (h1.version < '2') throw new IOException(name + ": TZif версии 1 — нужна 2 и новее");
        b.position(44 + h1.timecnt * 4 + h1.timecnt + h1.typecnt * 6 + h1.charcnt + h1.leapcnt * 8 + h1.isstdcnt + h1.isutcnt);
        Header h = header(b, name);
        long[] times = new long[h.timecnt];
        int[] idx = new int[h.timecnt];
        for (int i = 0; i < h.timecnt; i++) times[i] = b.getLong();
        for (int i = 0; i < h.timecnt; i++) idx[i] = Byte.toUnsignedInt(b.get());
        int[] off = new int[h.typecnt], desig = new int[h.typecnt];
        boolean[] dst = new boolean[h.typecnt];
        for (int i = 0; i < h.typecnt; i++) {
            off[i] = b.getInt();
            dst[i] = b.get() != 0;
            desig[i] = Byte.toUnsignedInt(b.get());
        }
        byte[] chars = new byte[h.charcnt];
        b.get(chars);
        b.position(b.position() + h.leapcnt * 12 + h.isstdcnt + h.isutcnt);
        if (h.typecnt == 0) throw new IOException(name + ": в TZif нет типов времени");
        Type[] types = new Type[h.typecnt];
        for (int i = 0; i < h.typecnt; i++) {
            int end = desig[i];
            while (end < chars.length && chars[end] != 0) end++;
            if (desig[i] > chars.length) throw new IOException(name + ": обозначение типа за таблицей");
            types[i] = new Type(off[i], dst[i], new String(chars, desig[i], end - desig[i], StandardCharsets.US_ASCII));
        }
        Type[] after = new Type[h.timecnt];
        for (int i = 0; i < h.timecnt; i++) {
            if (idx[i] >= types.length) throw new IOException(name + ": переход ссылается на тип " + idx[i]);
            if (i > 0 && times[i] <= times[i - 1]) throw new IOException(name + ": переходы не по возрастанию");
            after[i] = types[idx[i]];
        }
        // хвост: \n строка POSIX TZ \n
        Posix footer = null;
        if (b.remaining() > 0) {
            if (b.get() != '\n') throw new IOException(name + ": нет перевода строки перед хвостом TZif");
            int start = b.position(), end = start;
            while (end < data.length && data[end] != '\n') end++;
            if (end >= data.length) throw new IOException(name + ": хвост TZif без перевода строки в конце");
            String tz = new String(data, start, end - start, StandardCharsets.US_ASCII);
            if (!tz.isEmpty()) footer = Posix.parse(tz, name);
        }
        return new Tzif(name, times, after, types[0], footer);
    }

    private record Header(char version, int isutcnt, int isstdcnt, int leapcnt, int timecnt, int typecnt, int charcnt) {
    }

    private static Header header(ByteBuffer b, String name) throws IOException {
        if (b.remaining() < 44) throw new IOException(name + ": TZif короче заголовка");
        byte[] magic = new byte[4];
        b.get(magic);
        if (!"TZif".equals(new String(magic, StandardCharsets.US_ASCII))) throw new IOException(name + ": не TZif");
        char version = (char) b.get();
        b.position(b.position() + 15);
        Header h = new Header(version == 0 ? '1' : version, b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt());
        if (h.timecnt < 0 || h.typecnt < 0 || h.charcnt < 0 || h.leapcnt < 0 || h.isstdcnt < 0 || h.isutcnt < 0) {
            throw new IOException(name + ": отрицательные счётчики TZif");
        }
        return h;
    }

    /**
     * Тип времени в момент {@code t} (секунды Unix): до первого перехода — первый тип файла; после последнего перехода
     * блока — правило хвоста (нет хвоста — тип последнего перехода); переходов нет — хвост.
     */
    public Type at(long t) {
        int n = times.length;
        if (n == 0) return footer != null ? footer.at(t) : initial;
        if (t < times[0]) return initial;
        if (t >= times[n - 1]) return footer != null && t > times[n - 1] ? footer.at(t) : after[n - 1];
        int lo = 0, hi = n - 1; // times[lo] <= t < times[hi]
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] <= t) lo = mid;
            else hi = mid;
        }
        return after[lo];
    }

    /**
     * Переходы с моментом в {@code [from, toExclusive)}: переходы блока и правила хвоста; переход, после которого тип тот
     * же (смещение, флаг и обозначение), — не переход.
     */
    public List<Transition> transitions(long from, long toExclusive) {
        TreeSet<Long> moments = new TreeSet<>();
        for (long t : times) if (t >= from && t < toExclusive) moments.add(t);
        long last = times.length == 0 ? Long.MIN_VALUE : times[times.length - 1];
        if (footer != null && footer.dst != null) {
            int y0 = LocalDate.ofEpochDay(Math.floorDiv(from, 86400)).getYear() - 1;
            int y1 = LocalDate.ofEpochDay(Math.floorDiv(toExclusive, 86400)).getYear() + 1;
            for (int y = y0; y <= y1; y++) {
                for (long t : new long[]{footer.start(y), footer.end(y)}) {
                    if (t > last && t >= from && t < toExclusive) moments.add(t);
                }
            }
        }
        List<Transition> out = new ArrayList<>();
        for (long t : moments) {
            Type before = at(t - 1), now = at(t);
            if (!before.equals(now)) out.add(new Transition(t, before, now));
        }
        return out;
    }

    /** Правило POSIX TZ из хвоста TZif (с расширениями RFC 8536: часы правила до ±167, отрицательные). */
    static final class Posix {
        final Type std;
        final Type dst;
        final Rule start;
        final Rule end;

        private Posix(Type std, Type dst, Rule start, Rule end) {
            this.std = std;
            this.dst = dst;
            this.start = start;
            this.end = end;
        }

        /** Правило перехода: {@code Mm.w.d}, {@code Jn} (1–365 без 29 февраля), {@code n} (0–365); время — секунды местного. */
        record Rule(char kind, int month, int week, int day, int time) {
            LocalDate date(int year) {
                return switch (kind) {
                    case 'M' -> {
                        LocalDate first = LocalDate.of(year, month, 1);
                        int dow = first.getDayOfWeek().getValue() % 7; // 0 — воскресенье
                        LocalDate d = first.plusDays(((day - dow) % 7 + 7) % 7 + 7L * (week - 1));
                        while (d.getMonthValue() != month) d = d.minusDays(7);
                        yield d;
                    }
                    case 'J' -> {
                        LocalDate d = LocalDate.of(year, 1, 1).plusDays(day - 1);
                        yield d.isLeapYear() && day >= 60 ? d.plusDays(1) : d;
                    }
                    default -> LocalDate.of(year, 1, 1).plusDays(day);
                };
            }

            long instant(int year, int offset) {
                return date(year).toEpochSecond(java.time.LocalTime.MIDNIGHT, ZoneOffset.UTC) + time - offset;
            }
        }

        long start(int year) {
            return start.instant(year, std.offset());
        }

        long end(int year) {
            return end.instant(year, dst.offset());
        }

        Type at(long t) {
            if (dst == null) return std;
            int y = LocalDate.ofEpochDay(Math.floorDiv(t, 86400)).getYear();
            for (int x = y - 2; x <= y + 1; x++) {
                long s = start(x), e = end(x);
                long until = s < e ? e : end(x + 1);
                if (t >= s && t < until) return dst;
            }
            return std;
        }

        static Posix parse(String tz, String file) throws IOException {
            Cursor c = new Cursor(tz, file);
            String stdName = c.name();
            int stdOff = -c.offset();
            if (c.done()) return new Posix(new Type(stdOff, false, stdName), null, null, null);
            String dstName = c.name();
            int dstOff = stdOff + 3600;
            if (!c.done() && c.peek() != ',') dstOff = -c.offset();
            if (c.done()) throw new IOException(file + ": хвост TZif «" + tz + "» — летнее время без правила");
            c.expect(',');
            Rule s = c.rule();
            c.expect(',');
            Rule e = c.rule();
            if (!c.done()) throw new IOException(file + ": хвост TZif «" + tz + "» — лишнее в конце");
            return new Posix(new Type(stdOff, false, stdName), new Type(dstOff, true, dstName), s, e);
        }

        private static final class Cursor {
            final String s;
            final String file;
            int i;

            Cursor(String s, String file) {
                this.s = s;
                this.file = file;
            }

            boolean done() {
                return i >= s.length();
            }

            char peek() {
                return s.charAt(i);
            }

            IOException bad(String what) {
                return new IOException(file + ": хвост TZif «" + s + "» — " + what + " (позиция " + i + ")");
            }

            void expect(char ch) throws IOException {
                if (done() || s.charAt(i) != ch) throw bad("ждали «" + ch + "»");
                i++;
            }

            String name() throws IOException {
                int from = i;
                if (!done() && s.charAt(i) == '<') {
                    int close = s.indexOf('>', i);
                    if (close < 0) throw bad("нет «>»");
                    i = close + 1;
                    return s.substring(from + 1, close);
                }
                while (!done() && Character.isLetter(s.charAt(i))) i++;
                if (i - from < 3) throw bad("обозначение короче трёх букв");
                return s.substring(from, i);
            }

            /** [+-]hh[:mm[:ss]] в секундах; знак — как в строке. */
            int offset() throws IOException {
                int sign = 1;
                if (!done() && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                    if (s.charAt(i) == '-') sign = -1;
                    i++;
                }
                int h = number(), m = 0, sec = 0;
                if (!done() && s.charAt(i) == ':') {
                    i++;
                    m = number();
                    if (!done() && s.charAt(i) == ':') {
                        i++;
                        sec = number();
                    }
                }
                return sign * (h * 3600 + m * 60 + sec);
            }

            int number() throws IOException {
                int from = i;
                while (!done() && Character.isDigit(s.charAt(i))) i++;
                if (from == i) throw bad("ждали число");
                return Integer.parseInt(s.substring(from, i));
            }

            Rule rule() throws IOException {
                Rule r;
                if (!done() && s.charAt(i) == 'M') {
                    i++;
                    int m = number();
                    expect('.');
                    int w = number();
                    expect('.');
                    int d = number();
                    if (m < 1 || m > 12 || w < 1 || w > 5 || d > 6) throw bad("правило M вне пределов");
                    r = new Rule('M', m, w, d, 7200);
                } else if (!done() && s.charAt(i) == 'J') {
                    i++;
                    int n = number();
                    if (n < 1 || n > 365) throw bad("правило J вне 1–365");
                    r = new Rule('J', 0, 0, n, 7200);
                } else {
                    int n = number();
                    if (n > 365) throw bad("правило n вне 0–365");
                    r = new Rule('N', 0, 0, n, 7200);
                }
                if (!done() && s.charAt(i) == '/') {
                    i++;
                    r = new Rule(r.kind(), r.month(), r.week(), r.day(), offset());
                }
                return r;
            }
        }
    }
}
