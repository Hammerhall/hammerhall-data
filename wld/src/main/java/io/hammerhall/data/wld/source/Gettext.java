package io.hammerhall.data.wld.source;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Каталог переводов gettext ({@code .mo}, формат GNU): исходная строка → перевод. Из снимка так читаются русские названия
 * ISO 3166-3 и ISO 639-3 проекта iso-codes ({@code iso-codes/ru/*.mo}). Запись с пустой исходной строкой (заголовок
 * каталога), с контекстом ({@code \u0004}) и с формами множественного числа ({@code \0}) не берётся. Текст — UTF-8.
 */
public final class Gettext {
    private Gettext() {
    }

    private static final int MAGIC = 0x950412de;

    /** Переводы каталога по порядку файла. */
    public static Map<String, String> read(byte[] mo, String file) throws IOException {
        if (mo.length < 28) throw new IOException(file + ": не файл .mo (короче заголовка)");
        ByteBuffer b = ByteBuffer.wrap(mo).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != MAGIC) {
            b.order(ByteOrder.BIG_ENDIAN);
            if (b.getInt(0) != MAGIC) throw new IOException(file + ": не файл .mo (нет метки 0x950412de)");
        }
        int major = b.getInt(4) >>> 16;
        if (major > 1) throw new IOException(file + ": версия формата .mo " + major + " не поддерживается");
        int n = b.getInt(8), orig = b.getInt(12), trans = b.getInt(16);
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            String key = string(mo, b, orig + 8 * i, file);
            String value = string(mo, b, trans + 8 * i, file);
            if (key.isEmpty() || key.indexOf('\u0004') >= 0 || key.indexOf('\0') >= 0) continue;
            int nul = value.indexOf('\0');
            out.put(key, nul >= 0 ? value.substring(0, nul) : value);
        }
        return out;
    }

    private static String string(byte[] mo, ByteBuffer b, int at, String file) throws IOException {
        if (at < 0 || at + 8 > mo.length) throw new IOException(file + ": таблица строк за концом файла");
        int len = b.getInt(at), off = b.getInt(at + 4);
        if (len < 0 || off < 0 || off + len > mo.length) throw new IOException(file + ": строка за концом файла");
        byte[] s = new byte[len];
        System.arraycopy(mo, off, s, 0, len);
        return Snapshot.decode(s, file);
    }
}
