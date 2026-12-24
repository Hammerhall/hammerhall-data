package io.hammerhall.data.net.slice;

import io.hammerhall.data.core.random.RandomStreams;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * Якоря посещений зерна: адрес и клиент ({@code client_ip}, {@code user_agent}) своей строки с номером соседа и её
 * момент. Строка того же посетителя «своя», если она в окне {@code [якорь − BEFORE, якорь + AFTER]}: чтения и корзина
 * перед заказом, неудачные попытки перед итоговой, каталог, лицензия и превью перед просмотром, счета и история после
 * входа. Окна — по {@code small} выпуска: 99,9 % строк того же посетителя у якоря — в них.
 *
 * <p>Наполняется в {@code bind} правила чтением своей таблицы ({@link Scan}), до первого {@link #covers}; затем только читается.
 */
public final class Anchors {
    /** Окно посещения до якоря и после, с. */
    public static final long BEFORE = 2 * 3600, AFTER = 3600;
    private final Map<Long, long[]> times = new HashMap<>();
    private final Map<Long, Integer> sizes = new HashMap<>();
    private boolean sorted = true;
    private int count;

    static long key(String ip, String ua) {
        return RandomStreams.fnv64(ip + "\t" + ua);
    }

    public void add(String ip, String ua, long at) {
        long k = key(ip, ua);
        long[] a = times.get(k);
        int n = sizes.getOrDefault(k, 0);
        if (a == null) a = new long[2];
        else if (n == a.length) a = Arrays.copyOf(a, n * 2);
        a[n] = at;
        times.put(k, a);
        sizes.put(k, n + 1);
        sorted = false;
        count++;
    }

    public int size() {
        return count;
    }

    /** Есть якорь того же посетителя в окне вокруг {@code at}. */
    public boolean covers(String ip, String ua, long at) {
        if (count == 0) return false;
        if (!sorted) seal();
        long[] a = times.get(key(ip, ua));
        if (a == null) return false;
        // ближайший якорь не раньше at − AFTER (строка после якоря) — не позже at + BEFORE (строка перед якорем)
        int i = Arrays.binarySearch(a, at - AFTER);
        if (i < 0) i = -i - 1;
        return i < a.length && a[i] <= at + BEFORE;
    }

    private void seal() {
        for (Map.Entry<Long, long[]> e : times.entrySet()) {
            long[] a = Arrays.copyOf(e.getValue(), sizes.get(e.getKey()));
            Arrays.sort(a);
            e.setValue(a);
        }
        sorted = true;
    }
}
