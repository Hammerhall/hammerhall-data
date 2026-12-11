package io.hammerhall.data.auc.history;

import io.hammerhall.data.auc.world.Horizon;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Самопроверка хранилища по тексту выпуска (спецификация Р3.4, §5, §6): чистая история пересчитывается по
 * {@code clients_aud} и {@code revinfo} (состояние на конец суток по Москве, новая версия — когда оно изменилось), и
 * <ul>
 *   <li>дефекты найдены запросом ровно у заложенных клиентов, по каждому виду — то же число: наложения, две текущих,
 *       нулевая длина, строки сбоя (с даты восстановления, пакет той ночи); выгрузок сбойных ночей нет;</li>
 *   <li>у клиентов без дефектов строки = чистая история (даты, состояние, текущая — последняя);</li>
 *   <li>у всех клиентов последняя строка — состояние на конец последнего выгруженного дня.</li>
 * </ul>
 */
final class DwhChecks {
    private DwhChecks() {
    }

    record Ver(LocalDate from, LocalDate to, boolean current, String state, int batch, int sk) {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        LocalDate last = DwhModule.lastDay(Horizon.cut(ctx.period()), ctx.stream("scd.load"));
        // момент ревизии
        long[][] ts = {new long[1 << 16]};
        ClientHistory.lines(dir.resolve("revinfo.tsv.gz"), (h, f) -> {
            int rev = Integer.parseInt(f[0]);
            if (rev >= ts[0].length) ts[0] = Arrays.copyOf(ts[0], Math.max(rev + 1, ts[0].length * 2));
            ts[0][rev] = Long.parseLong(f[h.indexOf("revtstmp")]);
        });
        // строки хранилища по клиенту
        Map<Integer, List<Ver>> dwh = new HashMap<>();
        int[] batches = new int[4096];
        ClientHistory.lines(dir.resolve("client_history_dwh.tsv.gz"), (h, f) -> {
            int b = Integer.parseInt(f[h.indexOf("load_batch")]);
            if (b >= 0 && b < batches.length) batches[b]++;
            String to = f[h.indexOf("valid_to")];
            dwh.computeIfAbsent(Integer.parseInt(f[h.indexOf("client_id")]), k -> new ArrayList<>()).add(new Ver(
                    LocalDate.parse(f[h.indexOf("valid_from")]), to.isEmpty() ? null : LocalDate.parse(to),
                    f[h.indexOf("is_current")].equals("t"), state(f[h.indexOf("city_id")], f[h.indexOf("language")],
                    f[h.indexOf("is_dealer")], f[h.indexOf("verification")], f[h.indexOf("marketing_consent")],
                    f[h.indexOf("block_reason")]), b, Integer.parseInt(f[h.indexOf("client_sk")])));
        });
        // чистая история из аудита: клиент за клиентом (clients_aud — по id и ревизии)
        long[] found = new long[4], cnt = new long[4];
        List<String> cleanBad = new ArrayList<>(), lastBad = new ArrayList<>();
        int recoveryBatch = DwhModule.batch(DwhModule.RECOVERY);
        try (BufferedReader r = ClientHistory.open(dir.resolve("clients_aud.tsv.gz"))) {
            List<String> h = List.of(r.readLine().split("\t", -1));
            int cId = h.indexOf("id"), cRev = h.indexOf("rev");
            String line = r.readLine();
            while (line != null) {
                String[] f = line.split("\t", -1);
                int id = Integer.parseInt(f[cId]);
                List<String[]> revs = new ArrayList<>();
                while (line != null) {
                    String[] g = line.split("\t", -1);
                    if (Integer.parseInt(g[cId]) != id) break;
                    revs.add(g);
                    line = r.readLine();
                }
                // версии: состояние на конец суток по Москве
                List<LocalDate> from = new ArrayList<>();
                List<String> st = new ArrayList<>();
                LocalDate day = null;
                String endOfDay = null;
                for (String[] g : revs) {
                    LocalDate d = DwhModule.msk(Math.floorDiv(ts[0][Integer.parseInt(g[cRev])], 1000));
                    if (d.isAfter(last)) break;
                    String s = state(g[h.indexOf("city_id")], g[h.indexOf("language")], g[h.indexOf("is_dealer")],
                            !g[h.indexOf("enhanced_verified_at")].isEmpty() ? "enhanced" : !g[h.indexOf("verified_at")].isEmpty()
                                    ? "basic" : "none", g[h.indexOf("marketing_consent")], g[h.indexOf("block_reason")]);
                    if (day != null && !d.equals(day)) {
                        if (st.isEmpty() || !st.getLast().equals(endOfDay)) {
                            from.add(day);
                            st.add(endOfDay);
                        }
                    }
                    day = d;
                    endOfDay = s;
                }
                if (day != null && (st.isEmpty() || !st.getLast().equals(endOfDay))) {
                    from.add(day);
                    st.add(endOfDay);
                }
                List<Ver> rows = dwh.getOrDefault(id, List.of());
                rows = new ArrayList<>(rows);
                rows.sort((a, b) -> a.from().equals(b.from()) ? Integer.compare(a.sk(), b.sk()) : a.from().compareTo(b.from()));
                cnt[0]++;
                // дефекты по строкам
                long current = rows.stream().filter(Ver::current).count();
                boolean two = current >= 2, zero = false, overlap = false, outage = false;
                for (int i = 0; i < rows.size(); i++) {
                    Ver v = rows.get(i);
                    if (v.to() != null && v.to().equals(v.from())) zero = true;
                    if (v.from().equals(DwhModule.RECOVERY) && v.batch() == recoveryBatch) outage = true;
                    if (i > 0 && !two) {
                        Ver p = rows.get(i - 1);
                        if (p.to() != null && p.to().isAfter(v.from()) && !p.to().equals(p.from())) overlap = true;
                    }
                }
                if (outage) found[0]++;
                if (zero) found[1]++;
                if (overlap) found[2]++;
                if (two) found[3]++;
                if (!two && !zero && !overlap && !outage) {
                    boolean ok = rows.size() == from.size();
                    for (int i = 0; ok && i < rows.size(); i++) {
                        Ver v = rows.get(i);
                        LocalDate to = i + 1 < from.size() ? from.get(i + 1) : null;
                        ok = v.from().equals(from.get(i)) && java.util.Objects.equals(v.to(), to) && v.state().equals(st.get(i))
                                && v.current() == (to == null);
                    }
                    cnt[1]++;
                    if (!ok && cnt[2]++ < 5) cleanBad.add("клиент " + id + ": строки " + rows + ", чистая история " + from + " " + st);
                }
                if (!st.isEmpty() && (rows.isEmpty() || !rows.getLast().state().equals(st.getLast()))) {
                    if (cnt[3]++ < 5) lastBad.add("клиент " + id + ": последняя строка ≠ состоянию на " + last);
                }
            }
        }
        String[] codes = {"dwh_outage", "dwh_zero_length", "dwh_overlap", "dwh_two_current"};
        String[] what = {"строки сбоя", "нулевой длины", "наложения", "две текущих"};
        List<String> defBad = new ArrayList<>();
        StringBuilder sum = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            long p = ctx.planted().count(codes[i]);
            if (p != found[i]) defBad.add(what[i] + ": найдено " + found[i] + ", заложено " + p);
            sum.append(what[i]).append(' ').append(found[i]).append(String.format(java.util.Locale.ROOT, " (%.2f %%)", 100.0 * found[i] / Math.max(1, cnt[0])))
                    .append(i < 3 ? ", " : "");
        }
        int failed1 = DwhModule.batch(DwhModule.RECOVERY.minusDays(2)), failed2 = DwhModule.batch(DwhModule.RECOVERY.minusDays(1));
        boolean outageInRange = !DwhModule.RECOVERY.isAfter(last.plusDays(1));
        if (outageInRange && (batches[failed1] != 0 || batches[failed2] != 0)) defBad.add("строки сбойных выгрузок " + failed1 + ", " + failed2);
        report.expectNone("хранилище: дефекты — ровно заложенные (сбой, нулевая длина, наложения, две текущих)", defBad.size(),
                defBad, sum.toString());
        report.expectNone("хранилище: без дефектов — строки = чистая история по clients_aud", cnt[2], cleanBad,
                "клиентов " + cnt[1] + " из " + cnt[0] + "; выгружено по " + last);
        report.expectNone("хранилище: последняя строка — состояние на конец последнего выгруженного дня", cnt[3], lastBad, "");
        report.expect("хранилище: заложенное видно", !outageInRange || (found[0] > 0 && found[1] > 0 && found[2] > 0 && found[3] > 0),
                sum.toString());
    }

    static String state(String city, String language, String dealer, String verification, String consent, String reason) {
        return city + "|" + language + "|" + dealer + "|" + verification + "|" + consent + "|" + reason;
    }
}
