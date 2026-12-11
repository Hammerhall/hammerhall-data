package io.hammerhall.data.sto.changes;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.sto.StoKeys;
import io.hammerhall.data.sto.StoSchema;
import io.hammerhall.data.sto.customers.Customers;
import io.hammerhall.data.sto.ext.Facts;
import io.hammerhall.data.sto.orders.OrderModule;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static io.hammerhall.data.core.check.Aggregate.countEq;
import static io.hammerhall.data.core.check.Aggregate.max;
import static io.hammerhall.data.core.check.Aggregate.min;

/**
 * История клиентов «Кременъ» (SCD2, {@code customer_versions}). Модуль расширения: идёт после {@code orders}, берёт
 * опубликованные {@code customers} и {@code orders} из папки выпуска; переезды — из модели клиентов (только чтение:
 * момент и новый город — {@code Customers.movedAt}, {@code Customers.cityAt}); случайности нет.
 *
 * <p>Версия 1 — с регистрации: город регистрации ({@code customers.city_id} — город регистрации, а не нынешний),
 * сегмент {@code new} (у зарегистрированных до начала данных, 01.10.2025, — сегмент на начало данных: заказов раньше в
 * выпуске нет). Новая версия — переезд (с его момента; новый домашний адрес появляется через 0–5 суток) или смена
 * сегмента на 1-е число месяца в 00:00 по Москве ({@link Segments}); только до «сейчас» (клиенты, чья регистрация в
 * выпуске позже «сейчас», — одной версией). Суррогатный ключ — по началу действия версии (ничья — по клиенту): так
 * его выдаёт хранилище, загружающее изменения по мере появления, и продление окна дописывает ключи в хвост.
 */
public final class ScdModule implements Module {
    public static final String NAME = "scd";
    public static final List<String> TABLES = List.of("customer_versions");
    static final byte REGISTRATION = 0, SEGMENT = 1, MOVE = 2;

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(OrderModule.NAME);
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    /** Версии всех клиентов в массивах (индекс — номер версии в порядке клиента и времени). */
    static final class Versions {
        int n;
        int[] cust = new int[1 << 16], from = new int[1 << 16], city = new int[1 << 16];
        byte[] seg = new byte[1 << 16], reason = new byte[1 << 16];
        short[] no = new short[1 << 16];

        void add(int c, long f, int ct, byte s, byte why, int k) {
            if (n == cust.length) {
                int cap = n + (n >> 1);
                cust = Arrays.copyOf(cust, cap);
                from = Arrays.copyOf(from, cap);
                city = Arrays.copyOf(city, cap);
                seg = Arrays.copyOf(seg, cap);
                reason = Arrays.copyOf(reason, cap);
                no = Arrays.copyOf(no, cap);
            }
            cust[n] = c;
            from[n] = Math.toIntExact(f);
            city[n] = ct;
            seg[n] = s;
            reason[n] = why;
            no[n] = (short) k;
            n++;
        }
    }

    /**
     * Версии клиентов по выпуску и переездам; {@code start} — начало данных (00:00 по Москве 1-го числа первого месяца
     * периода: заказов раньше в выпуске нет), {@code cutoff} — «сейчас» фактов. У клиента, зарегистрированного до начала
     * данных, сегмент до него — тот, что на начало данных (первая загрузка хранилища), дальше — пересчёт на 1-е число.
     */
    static Versions build(Segments sg, Customers cs, long start, long cutoff) {
        long[] bounds = Segments.boundaries(start - 1, cutoff);
        long[] m3 = new long[bounds.length], m6 = new long[bounds.length], m12 = new long[bounds.length];
        for (int i = 0; i < bounds.length; i++) {
            LocalDate d = LocalDate.ofEpochDay(Math.floorDiv(bounds[i] + Facts.MSK, Facts.DAY));
            m3[i] = Segments.monthStart(d.minusMonths(3));
            m6[i] = Segments.monthStart(d.minusMonths(6));
            m12[i] = Segments.monthStart(d.minusMonths(12));
        }
        Versions v = new Versions();
        for (int c = 1; c <= sg.n; c++) {
            long reg = sg.registered[c];
            int city = sg.city[c], k = 1;
            byte seg = reg < start ? sg.at(c, start) : Segments.NEW;
            v.add(c, reg, city, seg, REGISTRATION, k);
            long move = cs.movedAt(c);
            boolean moves = move > reg && move < cutoff;
            int moveCity = moves ? cs.cityAt(c, move) : city;
            int bi = Arrays.binarySearch(bounds, reg);
            bi = bi >= 0 ? bi + 1 : -bi - 1;
            for (; bi < bounds.length || moves; ) {
                long b = bi < bounds.length ? bounds[bi] : Long.MAX_VALUE;
                if (moves && move <= b) {
                    city = moveCity;
                    byte s2 = seg;
                    if (move == b) {
                        s2 = sg.at(c, b, m3[bi], m6[bi], m12[bi]);
                        bi++;
                    }
                    seg = s2;
                    v.add(c, move, city, seg, MOVE, ++k);
                    moves = false;
                    continue;
                }
                byte s = sg.at(c, b, m3[bi], m6[bi], m12[bi]);
                if (s != seg) {
                    seg = s;
                    v.add(c, b, city, seg, SEGMENT, ++k);
                }
                bi++;
            }
        }
        return v;
    }

    /** Начало данных — 00:00 по Москве 1-го числа месяца начала периода (01.10.2025). */
    static long dataStart(GenContext ctx) {
        return Segments.monthStart(ctx.period().from());
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Segments sg = Segments.load(ctx.config().out());
        Customers cs = ctx.get(StoKeys.CUSTOMERS);
        if (cs.size() != sg.n) throw new IllegalStateException("клиентов в модели " + cs.size() + ", в выпуске " + sg.n);
        long cutoff = Facts.cutoff(ctx.period());
        Versions v = build(sg, cs, dataStart(ctx), cutoff);
        // ключ — по началу действия, ничья — по клиенту и номеру версии (индекс уже в этом порядке)
        long[] order = new long[v.n];
        for (int i = 0; i < v.n; i++) order[i] = ((long) v.from[i] << 32) | i;
        Arrays.sort(order);
        int[] next = new int[v.n];
        for (int i = 0; i < v.n; i++) next[i] = i + 1 < v.n && v.cust[i + 1] == v.cust[i] ? i + 1 : -1;
        TableSink out = ctx.streamSink("customer_versions");
        int moved = 0, segChanges = 0;
        for (int sk = 1; sk <= v.n; sk++) {
            int i = (int) order[sk - 1];
            int nx = next[i];
            out.add(sk, v.cust[i], v.no[i], v.city[i], StoSchema.SEGMENTS[v.seg[i]], sg.b2b[v.cust[i]], (long) v.from[i],
                    nx < 0 ? null : (Long) (long) v.from[nx], nx < 0, StoSchema.VERSION_REASONS[v.reason[i]]);
            if (v.reason[i] == MOVE) moved++;
            if (v.reason[i] == SEGMENT) segChanges++;
        }
        ctx.close("customer_versions");
        ran = true;
        ctx.log("scd: клиентов " + sg.n + ", версий " + v.n + " (переездов " + moved + ", смен сегмента " + segChanges + ")");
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
        return List.of(countEq("customer_versions", "is_current", "t"), countEq("customer_versions", "reason", "move"),
                countEq("customer_versions", "reason", "segment"), countEq("customer_versions", "segment", "loyal"),
                countEq("customer_versions", "segment", "lost"), max("customer_versions", "version"),
                min("customer_versions", "valid_from"), max("customer_versions", "valid_to"));
    }
}
