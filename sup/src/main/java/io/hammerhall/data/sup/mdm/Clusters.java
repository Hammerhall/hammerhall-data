package io.hammerhall.data.sup.mdm;

import java.util.Arrays;

/**
 * Кластеры единого клиента с историей: у каждой записи — свой единый клиент с момента появления (запись заведена, но не
 * раньше начала окна); слияние переносит членов младшего клиента к старшему (младший упраздняется); разделение выносит
 * запись в нового клиента. История членства — строки (с, клиент, как).
 *
 * <p>Компактно (в {@code full} — миллионы записей): одиночный клиент членов не хранит (член — сама запись), первая строка
 * истории записи — в столбцах, следующие — в общем журнале; моменты — секунды эпохи в {@code int}.
 */
final class Clusters {
    private final int n;
    private final int[] created0;
    /** Первая строка истории: клиент и как (0 — новый; слияние в тот же момент перезаписывает). */
    private final int[] initG;
    private final byte[] initCode;
    private final int[] cur;
    /** Последняя строка журнала записи или −1. */
    private final int[] lastH;
    // клиенты: создан, упразднён (0 — нет), создатель, члены (null — только создатель), число членов
    private int ng;
    private int[] gCreated, gRetired, gCreator, size;
    private int[][] members;
    // журнал истории: запись, с, клиент, как
    private int hn;
    private int[] hRec = new int[1024], hT = new int[1024], hG = new int[1024];
    private byte[] hCode = new byte[1024];

    Clusters(MdmModule.R r, long from) {
        n = r.n;
        created0 = new int[n];
        initG = new int[n];
        initCode = new byte[n];
        cur = new int[n];
        lastH = new int[n];
        int cap = n + n / 16 + 16;
        gCreated = new int[cap];
        gRetired = new int[cap];
        gCreator = new int[cap];
        size = new int[cap];
        members = new int[cap][];
        for (int i = 0; i < n; i++) {
            created0[i] = (int) Math.max(r.created[i], from);
            initG[i] = i;
            cur[i] = i;
            lastH[i] = -1;
            gCreated[i] = created0[i];
            gCreator[i] = i;
            size[i] = 1;
        }
        ng = n;
    }

    private int newGolden(int t, int creator) {
        if (ng == gCreated.length) {
            int c = ng + ng / 4 + 16;
            gCreated = Arrays.copyOf(gCreated, c);
            gRetired = Arrays.copyOf(gRetired, c);
            gCreator = Arrays.copyOf(gCreator, c);
            size = Arrays.copyOf(size, c);
            members = Arrays.copyOf(members, c);
        }
        int g = ng++;
        gCreated[g] = t;
        gCreator[g] = creator;
        members[g] = new int[4];
        size[g] = 0;
        return g;
    }

    int goldens() {
        return ng;
    }

    int current(int i) {
        return cur[i];
    }

    int firstMember(int g) {
        return gCreator[g];
    }

    long joinedAt(int i) {
        return lastH[i] >= 0 ? hT[lastH[i]] : created0[i];
    }

    long createdAt(int g) {
        return gCreated[g];
    }

    long retiredAt(int g) {
        return gRetired[g];
    }

    private int[] membersOf(int g) {
        if (members[g] == null) members[g] = new int[]{gCreator[g], 0, 0, 0};
        return members[g];
    }

    void merge(int a, int b, long t, String how) {
        int ga = cur[a], gb = cur[b];
        if (ga == gb) return;
        int keep = Math.min(ga, gb), gone = Math.max(ga, gb);
        int code = how.equals("auto") ? 1 : 2;
        int[] mg = membersOf(gone);
        int sz = size[gone];
        for (int k = 0; k < sz; k++) move(mg[k], keep, (int) t, code);
        // члены упразднённого — последние, какие были (для золотой записи на момент упразднения)
        members[gone] = Arrays.copyOf(mg, sz);
        size[gone] = -sz;
        gRetired[gone] = (int) t;
    }

    private void move(int i, int g, int t, int code) {
        cur[i] = g;
        int h = lastH[i];
        if (h >= 0 && hT[h] == t) {
            hG[h] = g;
            hCode[h] = (byte) code;
        } else if (h < 0 && created0[i] == t) {
            initG[i] = g;
            initCode[i] = (byte) code;
        } else {
            if (hn == hRec.length) {
                int c = hn * 2;
                hRec = Arrays.copyOf(hRec, c);
                hT = Arrays.copyOf(hT, c);
                hG = Arrays.copyOf(hG, c);
                hCode = Arrays.copyOf(hCode, c);
            }
            hRec[hn] = i;
            hT[hn] = t;
            hG[hn] = g;
            hCode[hn] = (byte) code;
            lastH[i] = hn++;
        }
        int[] m = membersOf(g);
        if (size[g] == m.length) members[g] = m = Arrays.copyOf(m, Math.max(4, size[g] * 2));
        m[size[g]++] = i;
    }

    void split(int i, long t) {
        int g = cur[i];
        int[] m = membersOf(g);
        int k = 0;
        while (k < size[g] && m[k] != i) k++;
        if (k == size[g]) return;
        m[k] = m[--size[g]];
        int ng2 = newGolden((int) t, i);
        move(i, ng2, (int) t, 3);
    }

    /** Члены на конец (у упразднённого — на момент упразднения), по возрастанию номера. */
    int[] membersAtEnd(int g) {
        int sz = size[g];
        int[] m;
        if (members[g] == null) m = new int[]{gCreator[g]};
        else if (sz > 0) m = Arrays.copyOf(members[g], sz);
        else if (sz < 0) m = members[g].clone();
        else m = new int[]{gCreator[g]};
        Arrays.sort(m);
        return m;
    }

    /** Номера клиентов по порядку: по моменту создания, затем по внутреннему номеру. */
    int[] order() {
        long[] packed = new long[ng];
        for (int g = 0; g < ng; g++) packed[g] = ((long) gCreated[g] << 25) | g;
        Arrays.sort(packed);
        int[] o = new int[ng];
        for (int k = 0; k < ng; k++) o[k] = (int) (packed[k] & 0x1ffffff);
        return o;
    }

    /** Окончательные номера: по порядку {@link #order()}. */
    int[] finalIds() {
        int[] o = order();
        int[] f = new int[ng];
        for (int k = 0; k < ng; k++) f[o[k]] = k + 1;
        return f;
    }

    // ---- история для записи выпуска и поиска клиента на момент

    int created0(int i) {
        return created0[i];
    }

    int initGolden(int i) {
        return initG[i];
    }

    int initCode(int i) {
        return initCode[i];
    }

    /** Журнал по записям (порядок внутри записи — порядок событий): начала, моменты, клиенты, как. */
    Journal journal() {
        int[] start = new int[n + 1];
        for (int h = 0; h < hn; h++) start[hRec[h] + 1]++;
        for (int i = 0; i < n; i++) start[i + 1] += start[i];
        int[] fill = Arrays.copyOf(start, n);
        int[] t = new int[hn], g = new int[hn];
        byte[] c = new byte[hn];
        for (int h = 0; h < hn; h++) {
            int at = fill[hRec[h]]++;
            t[at] = hT[h];
            g[at] = hG[h];
            c[at] = hCode[h];
        }
        hRec = hT = hG = new int[0];
        hCode = new byte[0];
        return new Journal(start, t, g, c);
    }

    record Journal(int[] start, int[] t, int[] g, byte[] code) {
    }
}
