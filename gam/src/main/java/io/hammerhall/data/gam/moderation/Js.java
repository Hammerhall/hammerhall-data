package io.hammerhall.data.gam.moderation;

/**
 * Компактный JSON одной строкой для полей выпуска типа {@code JSON} (улики, ответы платформ) — потоком, без промежуточных
 * Map: ключи — в порядке записи, без пробелов; строки — без кавычек, обратной косой и управляющих знаков (иначе —
 * ошибка); не-ASCII — прямо UTF-8; числа — целые. Ту же запись даёт {@code core.io.Json.compact}: приёмник таблицы
 * проверяет каждое значение ({@code Json.canonical}), самопроверка ядра — ещё раз по файлу.
 */
final class Js {
    private final StringBuilder sb = new StringBuilder(256);
    private final boolean[] first = new boolean[16];
    private int depth;

    Js reset() {
        sb.setLength(0);
        depth = 0;
        return this;
    }

    private void comma() {
        if (depth > 0) {
            if (!first[depth]) sb.append(',');
            first[depth] = false;
        }
    }

    private void key(String k) {
        comma();
        str(sb, k);
        sb.append(':');
    }

    Js obj() {
        comma();
        sb.append('{');
        first[++depth] = true;
        return this;
    }

    Js obj(String k) {
        key(k);
        sb.append('{');
        first[++depth] = true;
        return this;
    }

    Js arr(String k) {
        key(k);
        sb.append('[');
        first[++depth] = true;
        return this;
    }

    Js endObj() {
        depth--;
        sb.append('}');
        return this;
    }

    Js endArr() {
        depth--;
        sb.append(']');
        return this;
    }

    Js num(String k, long v) {
        key(k);
        sb.append(v);
        return this;
    }

    Js str(String k, String v) {
        key(k);
        str(sb, v);
        return this;
    }

    Js bool(String k, boolean v) {
        key(k);
        sb.append(v ? "true" : "false");
        return this;
    }

    Js nul(String k) {
        key(k);
        sb.append("null");
        return this;
    }

    /** Число или NULL (−1 и меньше — NULL). */
    Js numOrNull(String k, long v) {
        return v < 0 ? nul(k) : num(k, v);
    }

    String done() {
        if (depth != 0) throw new IllegalStateException("JSON не закрыт: " + sb);
        return sb.toString();
    }

    static void str(StringBuilder sb, String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\' || c < 0x20) throw new IllegalArgumentException("JSON: недопустимый знак в «" + s + "»");
        }
        sb.append('"').append(s).append('"');
    }
}
