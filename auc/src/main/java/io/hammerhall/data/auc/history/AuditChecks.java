package io.hammerhall.data.auc.history;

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
 * Самопроверка аудита по тексту выпуска (спецификация Р3.4, §3, §6): ревизии — 1 … n по моменту, у правки из CRM —
 * сотрудник, работавший в тот день; у клиента — ревизии по возрастанию, первая — вставка в {@code registered_at},
 * {@code revend} — следующая ревизия клиента (у последней — пусто); заполнение {@code verified_at},
 * {@code enhanced_verified_at}, {@code blocked_at} — ревизия ровно в этот момент; последняя ревизия = строка
 * {@code clients} (кроме почты); в окне меняются только поля-моменты выпуска; каждая ревизия — ровно у одного клиента.
 */
final class AuditChecks {
    private AuditChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long w0 = ctx.period().startEpoch();
        Map<Integer, int[]> staff = new HashMap<>();
        ClientHistory.lines(dir.resolve("staff.tsv.gz"), (h, f) -> {
            String left = f[h.indexOf("left_on")];
            staff.put(Integer.parseInt(f[h.indexOf("id")]), new int[]{(int) LocalDate.parse(f[h.indexOf("hired_on")]).toEpochDay(),
                    left.isEmpty() ? Integer.MAX_VALUE : (int) LocalDate.parse(left).toEpochDay()});
        });
        // revinfo
        long[][] ts = {new long[1 << 16]};
        long[] info = new long[4]; // ревизий, нарушений порядка, нарушений сотрудника, последний момент
        List<String> revBad = new ArrayList<>(), staffBad = new ArrayList<>();
        ClientHistory.lines(dir.resolve("revinfo.tsv.gz"), (h, f) -> {
            int rev = Integer.parseInt(f[h.indexOf("rev")]);
            long t = Long.parseLong(f[h.indexOf("revtstmp")]);
            if (rev != info[0] + 1 || t < info[3]) {
                if (info[1]++ < 5) revBad.add("ревизия " + rev + " после " + info[0]);
            }
            info[0] = rev;
            info[3] = t;
            if (rev >= ts[0].length) ts[0] = Arrays.copyOf(ts[0], Math.max(rev + 1, ts[0].length * 2));
            ts[0][rev] = t;
            String s = f[h.indexOf("staff_id")];
            if (!s.isEmpty()) {
                int[] w = staff.get(Integer.parseInt(s));
                long day = Math.floorDiv(Math.floorDiv(t, 1000) + 3 * ClientHistory.HOUR, ClientHistory.DAY);
                if ((w == null || day < w[0] || day >= w[1]) && info[2]++ < 5) staffBad.add("ревизия " + rev + ": сотрудник " + s + " не работал");
            }
        });
        int nRev = (int) info[0];
        long[] revTs = ts[0];
        byte[] used = new byte[nRev + 2];

        // clients_aud и clients — оба по id
        List<String> chainBad = new ArrayList<>(), momentBad = new ArrayList<>(), lastBad = new ArrayList<>(), windowBad = new ArrayList<>();
        long[] cnt = new long[8]; // цепочка, моменты, последняя, окно, клиентов, строк, моментов проверено
        String[] audFields = {"kind", "first_name", "patronymic", "last_name", "company_name", "gender", "birth_year", "city_id",
                "language", "is_dealer", "registered_at", "verified_at", "enhanced_verified_at", "marketing_consent", "blocked_at",
                "block_reason"};
        String[] moments = {"verified_at", "enhanced_verified_at", "blocked_at"};
        String[] invented = {"city_id", "language", "is_dealer", "marketing_consent"};
        try (BufferedReader rc = ClientHistory.open(dir.resolve("clients.tsv.gz"));
             BufferedReader ra = ClientHistory.open(dir.resolve("clients_aud.tsv.gz"))) {
            List<String> hc = List.of(rc.readLine().split("\t", -1)), ha = List.of(ra.readLine().split("\t", -1));
            int aId = ha.indexOf("id"), aRev = ha.indexOf("rev"), aType = ha.indexOf("revtype"), aEnd = ha.indexOf("revend");
            int[] ac = new int[audFields.length], cc = new int[audFields.length];
            for (int i = 0; i < audFields.length; i++) {
                ac[i] = ha.indexOf(audFields[i]);
                cc[i] = hc.indexOf(audFields[i]);
            }
            String pending = ra.readLine();
            for (String cl; (cl = rc.readLine()) != null; ) {
                String[] c = cl.split("\t", -1);
                String id = c[hc.indexOf("id")];
                List<String[]> rows = new ArrayList<>();
                while (pending != null) {
                    String[] a = pending.split("\t", -1);
                    if (!a[aId].equals(id)) break;
                    rows.add(a);
                    pending = ra.readLine();
                }
                cnt[4]++;
                cnt[5] += rows.size();
                if (rows.isEmpty()) {
                    if (cnt[0]++ < 5) chainBad.add("клиент " + id + ": ревизий нет");
                    continue;
                }
                String[] prev = null;
                for (int j = 0; j < rows.size(); j++) {
                    String[] a = rows.get(j);
                    int rev = Integer.parseInt(a[aRev]);
                    if (rev < 1 || rev > nRev || used[rev]++ > 0) {
                        if (cnt[0]++ < 5) chainBad.add("клиент " + id + ": ревизия " + rev + " не из revinfo или повторно");
                        continue;
                    }
                    long sec = Math.floorDiv(revTs[rev], 1000);
                    boolean chainOk = a[aType].equals(j == 0 ? "0" : "1")
                            && a[aEnd].equals(j + 1 < rows.size() ? rows.get(j + 1)[aRev] : "")
                            && (j == 0 ? sec == Long.parseLong(c[hc.indexOf("registered_at")])
                            : Integer.parseInt(rows.get(j - 1)[aRev]) < rev);
                    if (!chainOk && cnt[0]++ < 5) chainBad.add("клиент " + id + ": ревизия " + rev + " — тип, конец или порядок");
                    for (String m : moments) {
                        String now = a[ha.indexOf(m)], was = prev == null ? "" : prev[ha.indexOf(m)];
                        if (!now.equals(was)) {
                            cnt[6]++;
                            if (now.isEmpty() || Long.parseLong(now) != sec) {
                                if (cnt[1]++ < 5) momentBad.add("клиент " + id + ": " + m + " " + now + " — ревизия в " + sec);
                            }
                        }
                    }
                    if (prev != null && sec >= w0) {
                        for (String m : invented) {
                            if (!a[ha.indexOf(m)].equals(prev[ha.indexOf(m)]) && cnt[3]++ < 5) {
                                windowBad.add("клиент " + id + ": " + m + " меняется в окне (ревизия " + rev + ")");
                            }
                        }
                    }
                    prev = a;
                }
                for (int i = 0; i < audFields.length; i++) {
                    if (prev != null && !prev[ac[i]].equals(c[cc[i]])) {
                        if (cnt[2]++ < 5) lastBad.add("клиент " + id + ": " + audFields[i] + " последней ревизии ≠ clients");
                        break;
                    }
                }
            }
            if (pending != null && cnt[0]++ < 5) chainBad.add("ревизии клиента не из clients");
        }
        long unused = 0;
        for (int r = 1; r <= nRev; r++) if (used[r] != 1) unused++;
        report.expectNone("аудит: ревизии 1 … n по моменту", info[1], revBad, "ревизий " + nRev);
        report.expectNone("аудит: правка из CRM — сотрудник, работавший в тот день", info[2], staffBad, "");
        report.expectNone("аудит: цепочка ревизий клиента (REVTYPE, REVEND, порядок, вставка в registered_at)", cnt[0], chainBad,
                "клиентов " + cnt[4] + ", строк " + cnt[5]);
        report.expectNone("аудит: каждая ревизия — ровно у одного клиента", unused, List.of("ревизий без клиента или у двух: " + unused), "");
        report.expectNone("аудит: verified_at, enhanced_verified_at, blocked_at — ревизия ровно в этот момент", cnt[1], momentBad,
                "переходов проверено " + cnt[6]);
        report.expectNone("аудит: последняя ревизия = строка clients (кроме почты)", cnt[2], lastBad, "");
        report.expectNone("аудит: в окне город, язык, дилер и согласие не меняются", cnt[3], windowBad, "");
    }
}
