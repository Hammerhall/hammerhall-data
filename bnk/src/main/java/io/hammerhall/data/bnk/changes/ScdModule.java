package io.hammerhall.data.bnk.changes;

import io.hammerhall.data.bnk.life.LifeModule;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;

/**
 * История сегмента клиента (SCD2, {@code client_segments}). Модуль расширения: идёт после {@code life}, берёт
 * опубликованные таблицы прогона из папки выпуска (жизнь клиентов не повторяет), случайности нет.
 *
 * <p>Версия 1 — с суток, когда клиент пришёл ({@code clients.joined_on}): у пришедших до начала данных (01.10.2025) —
 * сегмент первой загрузки хранилища, 01.11.2025, по среднему остатку октября 2025 (раньше проводок в выпуске нет); у
 * пришедших позже — {@code mass} до первого пересчёта. Дальше 1-го числа каждого месяца (00:00 по Москве) — пересчёт по
 * среднему дневному остатку прошлого месяца ({@link Balances}) и порогам валюты банка ({@link Segments}); сменился
 * сегмент — новая версия с этих суток. Пересчёт — и после ухода клиента (счета закрыты — остаток 0, {@code mass}).
 * Суррогатный ключ — по началу версии, затем по клиенту: так его выдаёт хранилище, загружающее изменения по мере
 * появления.
 */
public final class ScdModule implements Module {
    public static final String NAME = "scd";
    public static final List<String> TABLES = List.of("client_segments");

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(LifeModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    /** Последний момент с полными данными: «сейчас» или конец укороченного окна. */
    static long cutoff(GenContext ctx) {
        return Math.min(ctx.period().nowEpoch(), ctx.period().endEpochExclusive());
    }

    /** Версии всех клиентов: массивы по номеру версии (клиент, номер, сегмент, остаток или −1, начало). */
    static final class Versions {
        int n;
        int[] client = new int[1 << 16], from = new int[1 << 16];
        short[] no = new short[1 << 16];
        byte[] seg = new byte[1 << 16];
        long[] avg = new long[1 << 16];

        void add(int c, int k, byte s, long a, int f) {
            if (n == client.length) {
                int cap = n + (n >> 1);
                client = Arrays.copyOf(client, cap);
                from = Arrays.copyOf(from, cap);
                no = Arrays.copyOf(no, cap);
                seg = Arrays.copyOf(seg, cap);
                avg = Arrays.copyOf(avg, cap);
            }
            client[n] = c;
            no[n] = (short) k;
            seg[n] = s;
            avg[n] = a;
            from[n] = f;
            n++;
        }
    }

    /** Версии по правилу (класс — общий с самопроверкой). */
    static Versions build(Balances b) {
        Versions v = new Versions();
        int[] ms = b.monthStart;
        for (int c = 1; c <= b.maxClient; c++) {
            if (!b.present[c]) continue;
            String cur = b.bankCurrency.get(b.bank[c]);
            int j = b.joined[c], k = 1;
            byte seg = Segments.MASS;
            long avg = -1;
            if (j < ms[0] && b.hasMonths()) {
                avg = b.average(c, 0);
                seg = Segments.of(cur, avg);
            }
            v.add(c, k, seg, avg, j);
            for (int m = 1; m <= b.months; m++) {
                if (ms[m] <= j) continue;
                long a = b.average(c, m - 1);
                byte s = Segments.of(cur, a);
                if (s != seg) {
                    seg = s;
                    v.add(c, ++k, s, a, ms[m]);
                }
            }
        }
        return v;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Balances b = Balances.load(ctx.config().out(), ctx.period().from(), cutoff(ctx));
        Versions v = build(b);
        // ключ — по началу действия, затем по клиенту (индекс уже по клиенту и номеру версии)
        long[] order = new long[v.n];
        for (int i = 0; i < v.n; i++) order[i] = ((long) (v.from[i] + (1 << 20)) << 32) | i;
        Arrays.sort(order);
        TableSink out = ctx.streamSink("client_segments");
        int[] perSeg = new int[ChangesTables.SEGMENTS.length];
        for (int sk = 1; sk <= v.n; sk++) {
            int i = (int) order[sk - 1];
            boolean last = i + 1 == v.n || v.client[i + 1] != v.client[i];
            if (last) perSeg[v.seg[i]]++;
            out.add((long) sk, (long) v.client[i], v.no[i], ChangesTables.SEGMENTS[v.seg[i]], v.avg[i] < 0 ? null : v.avg[i],
                    b.bankCurrency.get(b.bank[v.client[i]]), LocalDate.ofEpochDay(v.from[i]),
                    last ? null : LocalDate.ofEpochDay(v.from[i + 1]), last);
        }
        ctx.close("client_segments");
        ran = true;
        ctx.log("scd: клиентов " + countClients(b) + ", версий " + v.n
                + ", месяцев с полными остатками " + b.months + ", счетов в другой валюте " + b.fxAccounts
                + ", проводок " + b.entries + "; на «сейчас» " + Arrays.toString(perSeg) + " " + Arrays.toString(ChangesTables.SEGMENTS));
    }

    static int countClients(Balances b) {
        int n = 0;
        for (boolean p : b.present) if (p) n++;
        return n;
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("scd: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            ScdChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("scd: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(countEq("client_segments", "is_current", "t"), countEq("client_segments", "segment", "mass"),
                countEq("client_segments", "segment", "affluent"), countEq("client_segments", "segment", "premium"),
                countEq("client_segments", "segment", "private"), max("client_segments", "version"),
                min("client_segments", "valid_from"), max("client_segments", "valid_from"));
    }
}
