package io.hammerhall.data.sup.flow;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.sup.causes.Plan;

import java.util.Arrays;

/**
 * Номера заявок всего мира — по моменту создания (у всех профилей одни: заявка профиля — та же заявка {@code full}).
 * Заявка — у обращения с исходом «заявка», «обратный звонок» и «проблема»; заложенный повтор события соседа —
 * вторая заявка через секунды–минуты после первой.
 */
public final class Tickets {
    public final int n;
    /** Номер заявки обращения (0 — без заявки) и номер заявки-повтора (0 — нет). */
    public final int[] id, dupId;
    /** Момент повтора (0 — нет); моменты — эпоха, секунды. */
    public final int[] dupAt;
    /** Обращение по номеру заявки − 1 (повтор — отрицательный: −(обращение + 1)). */
    public final int[] intentOf;
    public final int[] createdOf;

    public Tickets(Plan p, Queues q, long seed, long now) {
        RandomStreams.Stream st = new RandomStreams(seed).stream("sup.tickets.dup");
        int m = 0;
        dupAt = new int[p.n];
        for (int i = 0; i < p.n; i++) {
            if (!has(q, i)) continue;
            m++;
            if (p.ev[i] >= 0 && p.person[i] >= 0 && st.at(i).chance(0.0015)) {
                dupAt[i] = q.created[i] + 5 + st.at(i, 1).nextInt(1800);
                if (dupAt[i] < now) m++;
                else dupAt[i] = 0;
            }
        }
        long[] keys = new long[m];
        int[] who = new int[m];
        int k = 0;
        for (int i = 0; i < p.n; i++) {
            if (!has(q, i)) continue;
            keys[k] = created(q, i);
            who[k++] = i;
            if (dupAt[i] > 0) {
                keys[k] = dupAt[i];
                who[k++] = -(i + 1);
            }
        }
        long[] packed = new long[m];
        for (int x = 0; x < m; x++) packed[x] = (keys[x] << 25) | code(who[x]);
        Arrays.sort(packed);
        int[] byCode = new int[2 * p.n + 2];
        for (int x = 0; x < m; x++) byCode[code(who[x])] = x;
        int[] o = new int[m];
        for (int x = 0; x < m; x++) o[x] = byCode[(int) (packed[x] & 0x1ffffff)];
        n = m;
        id = new int[p.n];
        dupId = new int[p.n];
        intentOf = new int[m];
        createdOf = new int[m];
        for (int x = 0; x < m; x++) {
            int w = who[o[x]];
            intentOf[x] = w;
            createdOf[x] = (int) keys[o[x]];
            if (w >= 0) id[w] = x + 1;
            else dupId[-w - 1] = x + 1;
        }
    }

    private static int code(int w) {
        return w >= 0 ? 2 * w : 2 * (-w - 1) + 1;
    }

    public static boolean has(Queues q, int i) {
        return q.outcome[i] == Queues.TICKET || q.outcome[i] == Queues.CALLBACK || q.outcome[i] == Queues.PROBLEM;
    }

    public static long created(Queues q, int i) {
        return q.outcome[i] == Queues.CALLBACK ? q.callbackAt[i] : q.created[i];
    }
}
