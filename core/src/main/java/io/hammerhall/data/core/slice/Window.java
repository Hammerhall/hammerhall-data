package io.hammerhall.data.core.slice;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

/**
 * Окно ряда мира: поле момента или даты и отрезки — {@code <N>d} (последние N суток до «сейчас» набора, «сейчас» не
 * включено) или {@code <с>..<по>} (даты UTC, {@code по} не включена). В файле ролей:
 * {@code state_at: 14d, 2026-11-11..2026-11-18}.
 */
public record Window(String column, List<Span> spans) {
    /** Отрезок: последние {@code days} суток или даты [from, to). */
    public record Span(int days, LocalDate from, LocalDate to) {
        @Override
        public String toString() {
            return days > 0 ? days + "d" : from + ".." + to;
        }
    }

    public Window {
        spans = List.copyOf(spans);
        if (spans.isEmpty()) throw new IllegalArgumentException("окно без отрезков: " + column);
    }

    public static Window parse(String s) {
        int c = s.indexOf(':');
        if (c <= 0) throw new IllegalArgumentException("окно: «поле: 92d[, с..по]», а не «" + s + "»");
        List<Span> spans = new ArrayList<>();
        for (String p : s.substring(c + 1).split(",")) {
            String t = p.strip();
            if (t.matches("[1-9][0-9]*d")) {
                spans.add(new Span(Integer.parseInt(t.substring(0, t.length() - 1)), null, null));
            } else if (t.matches("\\d{4}-\\d{2}-\\d{2}\\.\\.\\d{4}-\\d{2}-\\d{2}")) {
                LocalDate a = LocalDate.parse(t.substring(0, 10)), b = LocalDate.parse(t.substring(12));
                if (!a.isBefore(b)) throw new IllegalArgumentException("окно: пустой отрезок " + t);
                spans.add(new Span(0, a, b));
            } else {
                throw new IllegalArgumentException("окно: отрезок «" + t + "» — не «92d» и не «2026-11-11..2026-11-18»");
            }
        }
        return new Window(s.substring(0, c).strip(), spans);
    }

    /** Отрезки в секундах Unix [с, по) при «сейчас» {@code now}: пары подряд. */
    public long[] bounds(Instant now) {
        long[] b = new long[spans.size() * 2];
        for (int i = 0; i < spans.size(); i++) {
            Span sp = spans.get(i);
            if (sp.days > 0) {
                b[2 * i] = now.getEpochSecond() - 86_400L * sp.days;
                b[2 * i + 1] = now.getEpochSecond();
            } else {
                b[2 * i] = sp.from.atStartOfDay(ZoneOffset.UTC).toEpochSecond();
                b[2 * i + 1] = sp.to.atStartOfDay(ZoneOffset.UTC).toEpochSecond();
            }
        }
        return b;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(column).append(": ");
        for (int i = 0; i < spans.size(); i++) sb.append(i > 0 ? ", " : "").append(spans.get(i));
        return sb.toString();
    }
}
