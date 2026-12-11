package io.hammerhall.data.auc.history;

import io.hammerhall.data.auc.world.Horizon;
import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Модуль {@code scd} ({@code auc-gen 0.2.0}): история клиентов в хранилище ({@code client_history_dwh}) — SCD2 по ночным
 * выгрузкам, нарочно «грязная». Ревизии клиента — те же, что у аудита ({@link ClientHistory}); потоки дефектов —
 * {@code scd.*}.
 *
 * <p><b>Как должно быть.</b> Версия — состояние клиента на конец суток по Москве (город, язык, дилер, уровень проверки,
 * согласие, блокировка); новая версия — с даты, когда оно изменилось; {@code valid_to} — дата следующей версии. Первая
 * загрузка (пакет 1, ночью на 02.10.2025) — вся история до 01.10.2025 включительно; дальше ночная выгрузка около 02:30 по
 * Москве берёт изменения прошлых суток (пакет — номер ночи). Изменения после полуночи по Москве на «сейчас» ещё не
 * выгружены.
 *
 * <p><b>Что заложено</b> (коды — в {@code Planted}, словами — в SOURCE.md):
 * <ul>
 *   <li>{@code dwh_zero_length} — с 06.04 по 17.05.2026 загрузчик писал версию на каждую ревизию дня: несколько правок
 *       за сутки — версии нулевой длины ({@code valid_from = valid_to});</li>
 *   <li>{@code dwh_outage} — выгрузки ночей на 14.03 и 15.03.2027 не прошли; ночью на 16.03 загрузчик взял накопленное
 *       и датировал изменения 13–15.03 днём загрузки — 16.03 (если в тот же день новое изменение — версия нулевой
 *       длины);</li>
 *   <li>{@code dwh_overlap} (≈ 1,5 % клиентов) — правка задним числом: версия начата раньше, а прежняя не закрыта
 *       раньше — интервалы наложились;</li>
 *   <li>{@code dwh_two_current} (≈ 0,3 %) — новая версия вставлена, прежняя не закрыта: две текущих.</li>
 * </ul>
 * Ловушка, а не дефект: даты — по Москве, моменты {@code revinfo} — UTC.
 */
public final class DwhModule implements Module {
    public static final String NAME = "scd";
    static final LocalDate FIRST_LOAD = LocalDate.of(2025, 10, 2);
    static final LocalDate BUG_FROM = LocalDate.of(2026, 4, 6), BUG_TO = LocalDate.of(2026, 5, 17);
    static final LocalDate OUT_FROM = LocalDate.of(2027, 3, 13), OUT_TO = LocalDate.of(2027, 3, 15),
            RECOVERY = LocalDate.of(2027, 3, 16);
    static final double OVERLAP_SHARE = 0.015, TWO_CURRENT_SHARE = 0.003;

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of(AuditModule.NAME);
    }

    @Override
    public List<String> tables() {
        return HistoryTables.SCD;
    }

    static LocalDate msk(long t) {
        return Period.localDate(t, Period.MOSCOW);
    }

    /** Номер ночной выгрузки по дате загрузки: 1 — первая (02.10.2025), дальше — по ночам (номера сбойных ночей пропущены). */
    static int batch(LocalDate load) {
        return 1 + (int) (load.toEpochDay() - FIRST_LOAD.toEpochDay());
    }

    /** Момент выгрузки: 02:30 по Москве даты загрузки и до 25 минут; восстановление после сбоя — 05:10. */
    static long loadedAt(LocalDate load, RandomStreams.Stream st) {
        LocalDateTime at = load.atTime(load.equals(RECOVERY) ? 5 : 2, load.equals(RECOVERY) ? 10 : 30);
        return Period.epochOf(at, Period.MOSCOW) + st.at(load.toEpochDay()).nextInt(25 * 60);
    }

    /** Последний день изменений, который уже выгружен на «сейчас»: выгрузка ночью на следующий день — раньше «сейчас». */
    static LocalDate lastDay(long now, RandomStreams.Stream st) {
        LocalDate d = msk(now);
        while (loadedAt(d, st) >= now) d = d.minusDays(1);
        return d.minusDays(1);
    }

    /** Строка хранилища до ключа: клиент, дата начала, конец (null — открыта), текущая, состояние, дата загрузки. */
    static final class Row {
        final int client;
        LocalDate from, to;
        boolean current;
        final ClientHistory.State state;
        final LocalDate load;
        final int seq;

        Row(int client, LocalDate from, ClientHistory.State state, LocalDate load, int seq) {
            this.client = client;
            this.from = from;
            this.state = state;
            this.load = load;
            this.seq = seq;
        }
    }

    /** Клиент в хранилище: строки и признаки заложенного. */
    static final class Client {
        final List<Row> rows = new ArrayList<>();
        boolean outage, zero;
        int overlapAt = -1;
    }

    /** Строки клиента до дефектов «наложение» и «две текущих» (выгрузка по правилам, сбой и ошибка загрузчика). */
    static Client load(int id, List<ClientHistory.Rev> revs, LocalDate last) {
        Client c = new Client();
        // ревизии по суткам (по Москве)
        List<LocalDate> days = new ArrayList<>();
        List<List<ClientHistory.State>> perDay = new ArrayList<>();
        for (ClientHistory.Rev r : revs) {
            LocalDate d = msk(r.t());
            if (d.isAfter(last)) break;
            if (days.isEmpty() || !days.getLast().equals(d)) {
                days.add(d);
                perDay.add(new ArrayList<>());
            }
            perDay.getLast().add(r.state());
        }
        String cur = null;
        int seq = 0;
        ClientHistory.State outageState = null;
        String beforeOutage = null;
        for (int i = 0; i < days.size(); i++) {
            LocalDate d = days.get(i);
            List<ClientHistory.State> st = perDay.get(i);
            ClientHistory.State end = st.getLast();
            if (!d.isBefore(OUT_FROM) && !d.isAfter(OUT_TO)) {
                if (outageState == null) beforeOutage = cur;
                outageState = end;
                continue;
            }
            if (outageState != null) {
                // сбой: накопленное — одной версией с даты восстановления
                if (!outageState.dwh().equals(beforeOutage)) {
                    c.rows.add(new Row(id, RECOVERY, outageState, RECOVERY, seq++));
                    c.outage = true;
                    cur = outageState.dwh();
                }
                outageState = null;
            }
            boolean nightly = !d.isBefore(FIRST_LOAD);
            LocalDate load = nightly ? d.plusDays(1) : FIRST_LOAD;
            if (nightly && !d.isBefore(BUG_FROM) && !d.isAfter(BUG_TO) && st.size() >= 2) {
                // ошибка загрузчика: версия на каждую ревизию дня
                for (ClientHistory.State s : st) c.rows.add(new Row(id, d, s, load, seq++));
                c.zero = true;
                cur = end.dwh();
                continue;
            }
            if (end.dwh().equals(cur)) continue;
            c.rows.add(new Row(id, d, end, load, seq++));
            cur = end.dwh();
        }
        if (outageState != null && !outageState.dwh().equals(beforeOutage) && !RECOVERY.isAfter(last)) {
            c.rows.add(new Row(id, RECOVERY, outageState, RECOVERY, seq));
            c.outage = true;
        }
        for (int i = 0; i < c.rows.size(); i++) {
            Row r = c.rows.get(i);
            r.to = i + 1 < c.rows.size() ? c.rows.get(i + 1).from : null;
            r.current = r.to == null;
            if (r.to != null && r.to.equals(r.from)) c.zero = true;
        }
        return c;
    }

    /** Наложение возможно: строка ночной выгрузки, на 2 дня и больше позже прежней. Индекс последней такой или −1. */
    static int overlapCandidate(Client c) {
        for (int i = c.rows.size() - 1; i >= 1; i--) {
            Row r = c.rows.get(i), p = c.rows.get(i - 1);
            if (r.load.isAfter(FIRST_LOAD) && r.from.toEpochDay() - p.from.toEpochDay() >= 2) return i;
        }
        return -1;
    }

    static boolean twoCurrentCandidate(Client c) {
        return c.rows.size() >= 2 && c.rows.getLast().load.isAfter(FIRST_LOAD);
    }

    interface PerClient {
        void accept(int id, Client c) throws IOException;
    }

    /** Обойти клиентов выпуска: ревизии (как у аудита) → строки хранилища до двух последних дефектов. */
    static void each(GenContext ctx, LocalDate last, PerClient h) throws IOException {
        Path dir = ctx.config().out();
        long w0 = ctx.period().startEpoch();
        ClientHistory.Roster roster = ClientHistory.Roster.read(dir);
        int[] cities = ClientHistory.cityIds(dir);
        RandomStreams.Stream stPlan = ctx.stream("audit.plan"), stSrc = ctx.stream("audit.source");
        ClientHistory.lines(dir.resolve("clients.tsv.gz"), (hd, f) -> {
            ClientHistory.Cols cols = ClientHistory.Cols.of(hd);
            int id = Integer.parseInt(f[cols.id()]);
            List<ClientHistory.Rev> revs = ClientHistory.plan(f, cols, roster, cities, stPlan.at(id), stSrc.at(id), w0, code -> {
            });
            h.accept(id, load(id, revs, last));
        });
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        RandomStreams.Stream stLoad = ctx.stream("scd.load"), stOverlap = ctx.stream("scd.overlap"),
                stCurrent = ctx.stream("scd.current");
        LocalDate last = lastDay(Horizon.cut(ctx.period()), stLoad);
        // 1. доли кандидатов — для «≈ 1,5 %» и «≈ 0,3 %» от всех клиентов
        long[] n = new long[4];
        each(ctx, last, (id, c) -> {
            n[0]++;
            boolean o = !c.outage && !c.zero && overlapCandidate(c) >= 0, t = !c.outage && !c.zero && twoCurrentCandidate(c);
            if (o) n[1]++;
            if (t) n[2]++;
            if (o && t) n[3]++;
        });
        double pOverlap = n[1] == 0 ? 0 : Math.min(1, OVERLAP_SHARE * n[0] / n[1]);
        // кандидат в обе — сначала наложение: до «двух текущих» доходят n2 − pOverlap · n12
        double reach = n[2] - pOverlap * n[3];
        double pCurrent = reach <= 0 ? 0 : Math.min(1, TWO_CURRENT_SHARE * n[0] / reach);
        // 2. строки с дефектами
        List<Row> all = new ArrayList<>();
        long[] planted = new long[4];
        each(ctx, last, (id, c) -> {
            if (!c.outage && !c.zero) {
                int i = overlapCandidate(c);
                Rng ro = stOverlap.at(id);
                if (i >= 0 && ro.chance(pOverlap)) {
                    Row r = c.rows.get(i), p = c.rows.get(i - 1);
                    int gap = (int) (r.from.toEpochDay() - p.from.toEpochDay());
                    r.from = r.from.minusDays(1 + ro.nextInt(Math.min(30, gap - 1)));
                    c.overlapAt = i;
                    ctx.planted().add("dwh_overlap", id);
                    planted[2]++;
                } else if (twoCurrentCandidate(c) && stCurrent.at(id).chance(pCurrent)) {
                    Row p = c.rows.get(c.rows.size() - 2);
                    p.to = null;
                    p.current = true;
                    ctx.planted().add("dwh_two_current", id);
                    planted[3]++;
                }
            }
            if (c.outage) {
                ctx.planted().add("dwh_outage", id);
                planted[0]++;
            }
            if (c.zero) {
                ctx.planted().add("dwh_zero_length", id);
                planted[1]++;
            }
            all.addAll(c.rows);
        });
        // 3. суррогатный ключ — по порядку загрузки: пакет, клиент, порядок строки
        all.sort(Comparator.<Row, LocalDate>comparing(r -> r.load).thenComparingInt(r -> r.client).thenComparingInt(r -> r.seq));
        TableSink t = ctx.streamSink("client_history_dwh");
        int sk = 0;
        LocalDate prevLoad = null;
        long at = 0;
        for (Row r : all) {
            if (!r.load.equals(prevLoad)) {
                prevLoad = r.load;
                at = loadedAt(r.load, stLoad);
            }
            ClientHistory.State s = r.state;
            t.add(++sk, r.client, Integer.parseInt(s.city()), s.language(), s.dealer().equals("t"), s.verification(),
                    s.consent().equals("t"), !s.reason().isEmpty(), s.reason().isEmpty() ? null : s.reason(), r.from, r.to,
                    r.current, batch(r.load), at);
        }
        ctx.close("client_history_dwh");
        ran = true;
        ctx.log("хранилище: строк " + all.size() + ", клиентов " + n[0] + "; выгружено по " + last + "; заложено: сбой " + planted[0]
                + ", нулевой длины " + planted[1] + ", наложений " + planted[2] + " (кандидатов " + n[1] + "), две текущих "
                + planted[3] + " (кандидатов " + n[2] + ")");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("хранилище: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            DwhChecks.run(ctx, report);
        } catch (IOException e) {
            report.fail("хранилище: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("client_history_dwh", "is_current", "t"),
                Aggregate.countEq("client_history_dwh", "verification", "enhanced"),
                Aggregate.distinct("client_history_dwh", "client_id"), Aggregate.max("client_history_dwh", "load_batch"));
    }
}
