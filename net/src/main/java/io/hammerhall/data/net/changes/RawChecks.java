package io.hammerhall.data.net.changes;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.Json;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Самопроверка {@code alert_webhooks} по тексту выпуска (спецификация Р3.4, §3, §6): строки — ровно расписание
 * маршрута по выпущенным тревогам ({@link Webhooks}: загорелась, повторы каждые 4 ч, погасла на такте группы, до
 * «сейчас»), тело — как поля строки и тревоги (получатель, ключ группы, статус, начало и конец, метки); у тревоги page
 * первая отправка — в секунду вызова дежурного ({@code notifications.sent_at}); дубли — только от второй реплики, то
 * же тело через 15–20 с, сколько заложено; адресов узлов (IP) в телах нет.
 */
final class RawChecks {
    private static final Pattern IP = Pattern.compile("\\b\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b");

    private RawChecks() {
    }

    static void run(GenContext ctx, CheckReport report) throws IOException {
        Path dir = ctx.config().out();
        long cutoff = RawModule.cutoff(ctx);
        String domain = Webhooks.providerDomain(dir);
        List<Webhooks.Alert> alerts = Webhooks.load(dir);
        Map<Integer, Webhooks.Alert> byId = new HashMap<>();
        for (Webhooks.Alert a : alerts) byId.put(a.id, a);
        List<Webhooks.Send> want = Webhooks.sends(alerts, cutoff, ctx.stream("raw.webhooks"));
        // вызовы дежурных: первый вызов основного по тревоге
        Map<Integer, Long> paged = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("notifications.tsv.gz"))) {
            int cA = r.col("alert_id"), cRole = r.col("role"), cS = r.col("sent_at");
            while (r.next()) if (r.is(cRole, "primary")) paged.merge(r.getInt(cA), r.getLong(cS), Math::min);
        }
        List<String> rows = new ArrayList<>(), body = new ArrayList<>(), page = new ArrayList<>(), dup = new ArrayList<>(),
                ip = new ArrayList<>(), sched = new ArrayList<>();
        long nRows = 0, nBody = 0, nPage = 0, nDup = 0, nIp = 0, nSched = 0, n = 0, dups = 0;
        Map<String, Long> firstBody = new HashMap<>();
        Map<Integer, int[]> perAlert = new HashMap<>();
        try (TsvReader r = TsvReader.open(dir.resolve("alert_webhooks.tsv.gz"))) {
            int cId = r.col("id"), cA = r.col("alert_id"), cK = r.col("kind"), cR = r.col("receiver"), cG = r.col("group_key"),
                    cRep = r.col("replica"), cS = r.col("sent_at"), cMs = r.col("sent_ms"), cB = r.col("body");
            List<String> kinds = List.of(ChangesTables.KINDS);
            while (r.next()) {
                Webhooks.Send w = n < want.size() ? want.get((int) n) : null;
                n++;
                int alert = r.getInt(cA);
                byte kind = (byte) kinds.indexOf(r.get(cK));
                long ms = r.getLong(cS) * 1000 + r.getInt(cMs);
                String b = r.get(cB);
                boolean replica1 = r.is(cRep, "am-1");
                if ((w == null || r.getLong(cId) != n || w.alert().id != alert || w.kind() != kind || w.sentMs() != ms
                        || w.replica() != (replica1 ? 1 : 0)) && nRows++ < 5) {
                    rows.add("строка " + n + ": не по расписанию маршрута (тревога " + alert + ", " + r.get(cK) + ")");
                }
                Webhooks.Alert a = byId.get(alert);
                if (a == null) continue;
                Map<?, ?> m = (Map<?, ?>) Json.parse(b);
                Map<?, ?> al = (Map<?, ?>) ((List<?>) m.get("alerts")).getFirst();
                String status = kind == 2 ? "resolved" : "firing";
                boolean ok = r.get(cR).equals(m.get("receiver")) && r.get(cR).equals(Webhooks.receiver(a))
                        && r.get(cG).equals(m.get("groupKey")) && r.get(cG).equals(Webhooks.groupKey(a))
                        && status.equals(m.get("status")) && status.equals(al.get("status"))
                        && Webhooks.iso(a.started).equals(al.get("startsAt"))
                        && (kind == 2 ? Webhooks.iso(a.ended) : Webhooks.iso(Webhooks.ZERO_TIME)).equals(al.get("endsAt"))
                        && a.labels.equals(al.get("labels")) && a.labels.equals(m.get("commonLabels"))
                        && b.equals(Json.compact(Webhooks.body(new Webhooks.Send(a, kind, 0, (byte) 0, ms), domain)));
                if (!ok && nBody++ < 5) body.add("строка " + n + ": тело не как поля строки и тревоги");
                if (IP.matcher(b).find() && nIp++ < 5) ip.add("строка " + n);
                // расписание: секунды отправки относительно тревоги
                long sec = r.getLong(cS);
                boolean timeOk = switch (kind) {
                    case 0 -> sec == a.started || replica1;
                    case 1 -> (sec - a.started) % Webhooks.REPEAT == 0 && sec > a.started && (a.ended < 0 || sec < a.ended) || replica1;
                    default -> sec == Webhooks.resolvedAt(a) && sec >= a.ended && sec < a.ended + Webhooks.TICK || replica1;
                };
                if ((!timeOk || sec >= cutoff) && nSched++ < 5) sched.add("строка " + n + ": момент не по маршруту");
                if (!replica1) {
                    int[] c = perAlert.computeIfAbsent(alert, x -> new int[3]);
                    c[kind]++;
                    firstBody.put(alert + "|" + kind + "|" + b.hashCode() + "|" + (kind == 1 ? (sec - a.started) / Webhooks.REPEAT : 0), ms);
                    if (kind == 0 && a.severity.equals("page") && paged.containsKey(alert) && paged.get(alert) != sec && nPage++ < 5) {
                        page.add("тревога " + alert + ": firing в " + sec + ", вызов дежурного в " + paged.get(alert));
                    }
                } else {
                    dups++;
                    // дубль — через 15–20 с, граница 4 ч между ним и отправкой am-0 не проходит
                    Long orig = firstBody.get(alert + "|" + kind + "|" + b.hashCode() + "|"
                            + (kind == 1 ? (sec - a.started) / Webhooks.REPEAT : 0));
                    if ((orig == null || ms - orig < 15_000 || ms - orig > 20_000) && nDup++ < 5) {
                        dup.add("строка " + n + ": дубль без отправки am-0 с тем же телом за 15–20 с до него");
                    }
                }
            }
        }
        // у каждой тревоги: одна firing, повторов — по длительности, resolved — у погасших до «сейчас»
        long nCount = 0;
        List<String> count = new ArrayList<>();
        for (Webhooks.Alert a : alerts) {
            int[] c = perAlert.getOrDefault(a.id, new int[3]);
            long end = a.ended < 0 ? cutoff : Math.min(a.ended, cutoff);
            int reps = 0;
            for (int k = 1; a.started + Webhooks.REPEAT * k < end; k++) reps++;
            int res = a.ended >= 0 && Webhooks.resolvedAt(a) < cutoff ? 1 : 0;
            if ((c[0] != (a.started < cutoff ? 1 : 0) || c[1] != reps || c[2] != res) && nCount++ < 5) {
                count.add("тревога " + a.id + ": firing/repeat/resolved " + c[0] + "/" + c[1] + "/" + c[2] + ", надо 1/" + reps + "/" + res);
            }
        }
        report.expectNone("raw: вебхуки — по расписанию маршрута (firing, повтор каждые 4 ч, resolved на такте 5 мин), "
                + "id — по моменту", nRows + (n == want.size() ? 0 : 1), rows, "вебхуков " + n + ", тревог " + alerts.size());
        report.expectNone("raw: у тревоги — одна firing, повторы по длительности, resolved у погасших до «сейчас»", nCount,
                count, "");
        report.expectNone("raw: моменты — срабатывание, +4 ч × k, первый такт после конца; ничего после «сейчас»", nSched,
                sched, "");
        report.expectNone("raw: тело — как поля строки и тревоги (получатель, ключ группы, статус, начало, конец, метки)",
                nBody, body, "");
        report.expectNone("raw: тревога page — firing в секунду вызова дежурного (notifications.sent_at)", nPage, page,
                "тревог с вызовом " + paged.size());
        long planted = ctx.planted().count("alert_webhook_duplicate");
        report.expect("raw: дубли — только вторая реплика, то же тело через 15–20 с, сколько заложено",
                dup.isEmpty() && dups == planted && dups > 0, "дублей " + dups + ", заложено " + planted
                        + (dup.isEmpty() ? "" : "; " + dup.getFirst()));
        report.expectNone("raw: в телах нет адресов IP (узел — по имени)", nIp, ip, "");
    }
}
