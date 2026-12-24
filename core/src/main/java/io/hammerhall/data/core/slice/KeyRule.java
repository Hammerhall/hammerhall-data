package io.hammerhall.data.core.slice;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Разбор значения ссылки в ключ цели (правило описи связей и файла ролей):
 * <ul>
 *   <li>пусто или {@code =} — как есть;</li>
 *   <li>{@code strip:<префикс>} — без префикса (значение без него — не ссылка);</li>
 *   <li>{@code re:<regex>} — группы regex по полям цели (не совпало — не ссылка);</li>
 *   <li>{@code split:<разделитель>:<номер части с 1>} — часть строки.</li>
 * </ul>
 * Результат — тексты полей ключа цели или {@code null}: значение на цель не указывает.
 */
public final class KeyRule {
    public static final KeyRule AS_IS = new KeyRule("=", Kind.AS_IS, null, null, 0);

    private enum Kind {AS_IS, STRIP, RE, SPLIT}

    private final String text;
    private final Kind kind;
    private final String arg;
    private final Pattern re;
    private final int part;

    private KeyRule(String text, Kind kind, String arg, Pattern re, int part) {
        this.text = text;
        this.kind = kind;
        this.arg = arg;
        this.re = re;
        this.part = part;
    }

    public static KeyRule parse(String s) {
        if (s == null || s.isEmpty() || s.equals("=")) return AS_IS;
        if (s.startsWith("strip:") && s.length() > 6) return new KeyRule(s, Kind.STRIP, s.substring(6), null, 0);
        if (s.startsWith("re:") && s.length() > 3) {
            Pattern p = Pattern.compile(s.substring(3));
            if (p.matcher("").groupCount() < 1) throw new IllegalArgumentException("правило ключа «" + s + "»: нет группы");
            return new KeyRule(s, Kind.RE, null, p, 0);
        }
        if (s.startsWith("split:")) {
            int c = s.lastIndexOf(':');
            if (c > 6) {
                int n = Integer.parseInt(s.substring(c + 1));
                if (n < 1) throw new IllegalArgumentException("правило ключа «" + s + "»: часть с 1");
                return new KeyRule(s, Kind.SPLIT, s.substring(6, c), null, n);
            }
        }
        throw new IllegalArgumentException("правило ключа: =, strip:<префикс>, re:<regex>, split:<разделитель>:<n>, а не «" + s + "»");
    }

    /** Полей ключа цели даёт правило (у {@code re} — групп; прочие — одно поле или как есть). */
    public int arity(int asIs) {
        return kind == Kind.RE ? re.matcher("").groupCount() : kind == Kind.AS_IS ? asIs : 1;
    }

    public boolean asIs() {
        return kind == Kind.AS_IS;
    }

    /** Значение одного поля → поля ключа цели; {@code null} — не ссылка. */
    public String[] apply(String v) {
        switch (kind) {
            case AS_IS -> {
                return new String[]{v};
            }
            case STRIP -> {
                return v.startsWith(arg) && v.length() > arg.length() ? new String[]{v.substring(arg.length())} : null;
            }
            case RE -> {
                Matcher m = re.matcher(v);
                if (!m.find()) return null;
                String[] out = new String[m.groupCount()];
                for (int i = 0; i < out.length; i++) {
                    out[i] = m.group(i + 1);
                    if (out[i] == null || out[i].isEmpty()) return null;
                }
                return out;
            }
            case SPLIT -> {
                int from = 0;
                for (int i = 1; i < part; i++) {
                    int at = v.indexOf(arg, from);
                    if (at < 0) return null;
                    from = at + arg.length();
                }
                int end = v.indexOf(arg, from);
                String p = end < 0 ? v.substring(from) : v.substring(from, end);
                return p.isEmpty() ? null : new String[]{p};
            }
            default -> throw new IllegalStateException();
        }
    }

    @Override
    public String toString() {
        return text;
    }
}
