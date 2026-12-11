package io.hammerhall.data.core.io;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Минимальный JSON — как {@code json.dumps(indent=1, ensure_ascii=False)} у сборщика авиа: порядок ключей — порядок
 * вставки ({@code LinkedHashMap}), отступ — один пробел на уровень. Значения: Map, List, String, Long/Integer,
 * Boolean, null. Генераторы дробных чисел не пишут нарочно (запись {@code double} зависит от реализации); дробное в
 * чужом JSON (манифест выпуска, собранного не генератором) читается как {@link BigDecimal} — с тем же текстом.
 */
public final class Json {
    private Json() {
    }

    public static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v, 0);
        sb.append('\n');
        return sb.toString();
    }

    private static void indent(StringBuilder sb, int n) {
        sb.append('\n');
        for (int i = 0; i < n; i++) sb.append(' ');
    }

    @SuppressWarnings("unchecked")
    private static void write(StringBuilder sb, Object v, int level) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            string(sb, s);
        } else if (v instanceof Integer || v instanceof Long || v instanceof Short) {
            sb.append(((Number) v).longValue());
        } else if (v instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (v instanceof BigDecimal d) {
            sb.append(d.toPlainString());
        } else if (v instanceof Map<?, ?> m) {
            if (m.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                indent(sb, level + 1);
                string(sb, (String) e.getKey());
                sb.append(": ");
                write(sb, e.getValue(), level + 1);
            }
            indent(sb, level);
            sb.append('}');
        } else if (v instanceof List<?> l) {
            if (l.isEmpty()) {
                sb.append("[]");
                return;
            }
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                indent(sb, level + 1);
                write(sb, l.get(i), level + 1);
            }
            indent(sb, level);
            sb.append(']');
        } else {
            throw new IllegalArgumentException("JSON: тип " + v.getClass().getSimpleName());
        }
    }

    private static void string(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\t' -> sb.append("\\t");
                case '\r' -> sb.append("\\r");
                default -> {
                    if (c < 0x20) sb.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    // ---------------------------------------------------------------- компактный JSON для поля TSV (тип JSON)

    /** Наибольшее по модулю целое JSON поля: 2⁵³ − 1 — точно читается любым разборщиком (в том числе JavaScript). */
    public static final long MAX_SAFE = (1L << 53) - 1;

    /**
     * Компактный JSON для поля TSV (тип схемы {@code JSON}, в Postgres — {@code jsonb}): одной строкой, без пробелов, ключи —
     * в порядке объекта. Загрузчик — {@code COPY … FORMAT text}, где обратная косая — экранирование, поэтому правила строже
     * JSON, и запись чего-то вне их — ошибка, а не тихая порча:
     * <ul>
     *   <li>корень — объект ({@code Map}) или массив ({@code List});</li>
     *   <li>объект с двумя ключами и больше — с постоянным порядком ключей ({@link java.util.SequencedMap}:
     *       {@code LinkedHashMap}, {@code TreeMap}); {@code HashMap} и {@code Map.of} — нет (их порядок не задан);</li>
     *   <li>ключи и строки — без кавычки, обратной косой и управляющих символов (TAB, перевод строки …): экранировать
     *       нечего, обратной косой в поле нет никогда; не-ASCII — прямо в UTF-8; ключ не пуст;</li>
     *   <li>числа — целые ({@code Integer}, {@code Long}, {@code Short}) или {@code BigDecimal} без порядка, по модулю
     *       не больше {@link #MAX_SAFE}; {@code double} — нет (его запись зависит от реализации). Деньги — строкой
     *       {@code "1290.00"} или копейками целым;</li>
     *   <li>{@code true}, {@code false}, {@code null}.</li>
     * </ul>
     * Разбор {@link #parse} и запись обратно дают те же байты ({@link #canonical}).
     */
    public static String compact(Object root) {
        if (!(root instanceof Map<?, ?>) && !(root instanceof List<?>)) {
            throw new IllegalArgumentException("JSON поля: корень — объект или массив, а не " + typeName(root));
        }
        StringBuilder sb = new StringBuilder(128);
        compact(sb, root);
        return sb.toString();
    }

    /**
     * Проверить уже записанный JSON поля: разбор и компактная запись обратно ({@link #compact}) дают те же символы —
     * ни пробелов, ни экранирования, ни повторов ключей, ни лишних нулей в числах. Возвращает {@code text}; иначе — ошибка с
     * причиной.
     */
    public static String canonical(String text) {
        Object v;
        try {
            v = parse(text);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("JSON поля не разбирается: " + e.getMessage() + " — «" + clip(text) + "»", e);
        }
        String again = compact(v);
        if (!again.equals(text)) {
            int i = 0;
            while (i < Math.min(again.length(), text.length()) && again.charAt(i) == text.charAt(i)) i++;
            throw new IllegalArgumentException("JSON поля не в компактной записи (пробелы, экранирование, повтор ключа, "
                    + "запись числа): расхождение с позиции " + i + " — «" + clip(text) + "»");
        }
        return text;
    }

    private static String clip(String s) {
        return s.length() <= 120 ? s : s.substring(0, 120) + "…";
    }

    private static String typeName(Object v) {
        return v == null ? "null" : v.getClass().getSimpleName();
    }

    private static void compact(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            plainString(sb, s);
        } else if (v instanceof Integer || v instanceof Long || v instanceof Short) {
            long x = ((Number) v).longValue();
            if (x > MAX_SAFE || x < -MAX_SAFE) throw new IllegalArgumentException("JSON поля: число " + x + " больше 2^53 − 1 по модулю");
            sb.append(x);
        } else if (v instanceof BigDecimal d) {
            if (d.abs().compareTo(BigDecimal.valueOf(MAX_SAFE)) > 0) {
                throw new IllegalArgumentException("JSON поля: число " + d.toPlainString() + " больше 2^53 − 1 по модулю");
            }
            sb.append(d.toPlainString());
        } else if (v instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (v instanceof Map<?, ?> m) {
            if (m.size() > 1 && !(m instanceof java.util.SequencedMap<?, ?>)) {
                throw new IllegalArgumentException("JSON поля: порядок ключей не задан (" + typeName(m)
                        + ") — LinkedHashMap или TreeMap");
            }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                if (!(e.getKey() instanceof String k) || k.isEmpty()) {
                    throw new IllegalArgumentException("JSON поля: ключ — непустая строка, а не «" + e.getKey() + "»");
                }
                plainString(sb, k);
                sb.append(':');
                compact(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof List<?> l) {
            sb.append('[');
            for (int i = 0; i < l.size(); i++) {
                if (i > 0) sb.append(',');
                compact(sb, l.get(i));
            }
            sb.append(']');
        } else {
            throw new IllegalArgumentException("JSON поля: тип " + typeName(v) + " (double — нет: дробное — BigDecimal или строкой)");
        }
    }

    /** Строка JSON поля — как есть в кавычках: без кавычки, обратной косой, управляющих символов и одиночных суррогатов. */
    private static void plainString(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\' || c < 0x20 || c == 0x7f) {
                throw new IllegalArgumentException("JSON поля: в строке «" + clip(s) + "» недопустимый символ U+"
                        + String.format(java.util.Locale.ROOT, "%04X", (int) c) + " (кавычка, обратная косая, управляющий)");
            }
            if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                i++;
            } else if (Character.isSurrogate(c)) {
                throw new IllegalArgumentException("JSON поля: одиночный суррогат в строке «" + clip(s) + "»");
            }
        }
        sb.append('"').append(s).append('"');
    }

    // ---------------------------------------------------------------- чтение (для проверки выпуска)

    /** Разбор JSON того же подмножества (объекты, массивы, строки, целые, true/false/null); дробные — {@link BigDecimal}. */
    public static Object parse(String s) {
        int[] pos = {0};
        Object v = value(s, pos);
        skip(s, pos);
        if (pos[0] != s.length()) throw new IllegalArgumentException("JSON: лишнее в позиции " + pos[0]);
        return v;
    }

    private static void skip(String s, int[] p) {
        while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++;
    }

    private static Object value(String s, int[] p) {
        skip(s, p);
        char c = s.charAt(p[0]);
        if (c == '{') {
            p[0]++;
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            skip(s, p);
            if (s.charAt(p[0]) == '}') {
                p[0]++;
                return m;
            }
            while (true) {
                skip(s, p);
                String k = (String) value(s, p);
                skip(s, p);
                expect(s, p, ':');
                m.put(k, value(s, p));
                skip(s, p);
                if (s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                expect(s, p, '}');
                return m;
            }
        }
        if (c == '[') {
            p[0]++;
            List<Object> l = new java.util.ArrayList<>();
            skip(s, p);
            if (s.charAt(p[0]) == ']') {
                p[0]++;
                return l;
            }
            while (true) {
                l.add(value(s, p));
                skip(s, p);
                if (s.charAt(p[0]) == ',') {
                    p[0]++;
                    continue;
                }
                expect(s, p, ']');
                return l;
            }
        }
        if (c == '"') {
            StringBuilder sb = new StringBuilder();
            p[0]++;
            while (true) {
                char ch = s.charAt(p[0]++);
                if (ch == '"') return sb.toString();
                if (ch == '\\') {
                    char e = s.charAt(p[0]++);
                    switch (e) {
                        case 'n' -> sb.append('\n');
                        case 't' -> sb.append('\t');
                        case 'r' -> sb.append('\r');
                        case 'u' -> {
                            sb.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16));
                            p[0] += 4;
                        }
                        default -> sb.append(e);
                    }
                } else {
                    sb.append(ch);
                }
            }
        }
        if (s.startsWith("true", p[0])) {
            p[0] += 4;
            return Boolean.TRUE;
        }
        if (s.startsWith("false", p[0])) {
            p[0] += 5;
            return Boolean.FALSE;
        }
        if (s.startsWith("null", p[0])) {
            p[0] += 4;
            return null;
        }
        int start = p[0];
        boolean fraction = false;
        while (p[0] < s.length()) {
            char ch = s.charAt(p[0]);
            if (ch == '.' || ch == 'e' || ch == 'E' || ch == '+') fraction = true;
            else if (!Character.isDigit(ch) && ch != '-') break;
            p[0]++;
        }
        if (p[0] == start) throw new IllegalArgumentException("JSON: нет значения в позиции " + start);
        String num = s.substring(start, p[0]);
        return fraction ? new BigDecimal(num) : (Object) Long.parseLong(num);
    }

    private static void expect(String s, int[] p, char c) {
        if (s.charAt(p[0]) != c) throw new IllegalArgumentException("JSON: ждали '" + c + "' в позиции " + p[0]);
        p[0]++;
    }
}
