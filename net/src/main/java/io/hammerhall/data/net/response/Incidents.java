package io.hammerhall.data.net.response;

import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.alerts.AlertSink;
import io.hammerhall.data.net.change.Plan;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Rules;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Инциденты из плана отказов: обнаружение — первая тревога или опрос по задетым сервисам после начала (раньше — ничего:
 * тревога ещё не горела), тихий отказ — клиентом через часы, иначе — инженером или клиентом; подтверждение — по вызову;
 * ведущий — дежурный команды главного сервиса; у SEV1–2 — разбор и пункты. Хронология — по-русски, из словаря.
 */
final class Incidents {
    private Incidents() {
    }

    static List<ResponseModule.Incident> write(GenContext ctx, World w, Plan plan, AlertSink sink, List<AlertSink.Alert> all,
                                               Map<AlertSink.Alert, Integer> ids, Map<Integer, Long> ackOfAlert,
                                               List<Integer> itemIncidents) throws IOException {
        Clock clock = w.clock;
        RandomStreams.Stream st = ctx.stream("response.incidents");
        List<ResponseModule.Incident> out = new ArrayList<>();
        TableSink inc = ctx.streamSink("incidents"), svcs = ctx.streamSink("incident_services");
        // тревоги по сервисам — для поиска обнаружения (в порядке начала)
        Map<Integer, List<AlertSink.Alert>> bySvc = new LinkedHashMap<>();
        for (AlertSink.Alert a : all) {
            Rules.Rule r = w.rules.get(a.rule() - 1);
            Integer s = a.service() != null ? a.service() : r.service();
            if (s != null) bySvc.computeIfAbsent(s, k -> new ArrayList<>()).add(a);
            if (a.host() != null) bySvc.computeIfAbsent(-a.host(), k -> new ArrayList<>()).add(a);
        }
        record Ev(int incident, long at, String kind, int author, String text) {
        }
        List<Ev> events = new ArrayList<>();
        List<long[]> items = new ArrayList<>();
        List<String> itemTitles = new ArrayList<>();
        for (Plan.Fault f : plan.faults) {
            Rng r = st.at(f.no());
            long detected = 0;
            String by = "engineer";
            AlertSink.Alert first = null;
            if (!f.detect().equals("customer")) {
                Set<Integer> keys = new HashSet<>();
                for (Plan.Impact i : f.impacts()) keys.add(i.service());
                for (Plan.HostEvent e : plan.hostEvents) {
                    if (e.start() >= f.start() - 120 && e.start() <= f.start() + 120 && !e.kind().equals("ntp")) keys.add(-e.host());
                }
                for (int k : keys) {
                    for (AlertSink.Alert a : bySvc.getOrDefault(k, List.of())) {
                        if (a.started() < f.start()) continue;
                        if (a.started() > f.mitigated() + 1800) break;
                        Rules.Rule rr = w.rules.get(a.rule() - 1);
                        if (rr.metric().equals("cert_days_left") || rr.metric().equals("instances_ratio")) continue;
                        if (first == null || a.started() < first.started()) first = a;
                        break;
                    }
                }
            }
            if (first != null) {
                detected = first.started();
                by = w.rules.get(first.rule() - 1).scope().equals("probe") ? "probe" : "alert";
            } else if (f.detect().equals("customer")) {
                detected = f.start() + 3 * 3600 + r.nextInt(3 * 3600);
                by = "customer";
            } else if (r.nextDouble() < 0.88) {
                // заметил инженер: у выкатки — сразу, иначе — на дашборде
                detected = f.start() + (f.deploy() != null ? 240 + r.nextInt(900) : 600 + r.nextInt(1800));
                by = "engineer";
            } else {
                detected = f.start() + 1200 + r.nextInt(4800);
                by = "customer";
            }
            Catalog.Service main = Catalog.SERVICES.get(f.service() - 1);
            int team = main.team();
            Integer alertId = first == null ? null : ids.get(first);
            Long ackFromPage = alertId == null ? null : ackOfAlert.get(alertId);
            long ack = ackFromPage != null ? ackFromPage : detected + (long) Math.max(60, r.logNormal(Clock.mskHour(detected) < 8 ? 900 : 360, 0.5));
            ack = Math.max(ack, detected);
            long mitigated = Math.max(f.mitigated(), ack + 60);
            long resolved = Math.max(f.resolved(), mitigated + 300);
            if (resolved >= clock.now) resolved = Math.max(mitigated + 60, clock.now - 60);
            int commander = w.onCall(team, "primary", detected);
            if (f.severity() == 1) commander = w.onCall(Catalog.TEAMS.get(6).id(), "primary", detected);
            Long pm = null;
            if (f.severity() <= 2 || (f.severity() == 3 && r.nextDouble() < 0.4)) {
                long t = resolved + 86_400L * (1 + r.nextInt(5)) + 3600L * (10 + r.nextInt(7));
                if (t < clock.now) pm = t;
                else if (f.severity() <= 2) pm = Math.min(clock.now - 600, resolved + 7200);
            }
            int id = out.size() + 1;
            out.add(new ResponseModule.Incident(id, f, detected, by, alertId, ack, mitigated, resolved, commander, pm));
            inc.add(id, (short) f.severity(), f.title(), f.tenant(), f.service(), f.start(), detected, by, alertId, ack, mitigated,
                    resolved, f.cause(), f.deploy(), f.change(), commander, pm);
            Set<Integer> seen = new java.util.TreeSet<>();
            List<Plan.Impact> imp = new ArrayList<>(f.impacts());
            imp.sort((a, b) -> Integer.compare(a.service(), b.service()));
            for (Plan.Impact i : imp) if (seen.add(i.service())) svcs.add(id, i.service(), i.impact());
            // хронология
            int author = commander;
            long declared = Math.max(ack, detected);
            events.add(new Ev(id, declared, "declared", author, "Объявлен инцидент SEV" + f.severity() + ": " + f.title()));
            String[] opening = {"Собираем команду, смотрим дашборды", "Проверяем последние выкатки и изменения",
                    "Смотрим журналы и трассы задетых сервисов", "Ищем общий узел и площадку у ошибок"};
            events.add(new Ev(id, declared + 60 + r.nextInt(120), "update", author, opening[r.nextInt(opening.length)]));
            if (f.severity() <= 3 && r.nextDouble() < 0.18) {
                long t = declared + 300 + r.nextInt(900);
                if (t < mitigated) events.add(new Ev(id, t, "severity_changed", author, "Тяжесть повышена до SEV" + f.severity()
                        + ": ущерб шире, чем казалось"));
            }
            if (f.severity() <= 3 && f.tenant() != Catalog.HVERGELMIR) {
                events.add(new Ev(id, declared + 120 + r.nextInt(480), "status_page", author,
                        "Опубликовано на статус-странице: «Наблюдаем сбой, разбираемся»"));
            }
            long t = declared + 300 + r.nextInt(600);
            String[] upd = {"Нашли причину, готовим исправление", "Откатываем последнюю выкатку", "Переключили трафик на соседний ЦОД",
                    "Ошибок меньше, наблюдаем", "Подключили команду платформы", "Ждём восстановления зависимости"};
            boolean reopened = f.has(Plan.REOPENED);
            long falseClose = reopened ? declared + (mitigated - declared) / 3 : 0;
            while (t < mitigated - 60) {
                if (reopened && t > falseClose) break;
                events.add(new Ev(id, t, "update", author, upd[r.nextInt(upd.length)]));
                t += 300 + r.nextInt(600);
            }
            if (reopened && falseClose > declared && falseClose < mitigated - 1200) {
                events.add(new Ev(id, falseClose, "resolved", author, "Ошибки ушли, закрываем"));
                long again = falseClose + 900 + r.nextInt(900);
                events.add(new Ev(id, again, "reopened", author, "Открыт снова: ошибки вернулись, причина не устранена"));
                ctx.planted().add("incident.reopened.events", id);
            }
            events.add(new Ev(id, mitigated, "mitigated", author, "Ущерб остановлен"));
            if (f.severity() <= 3 && f.tenant() != Catalog.HVERGELMIR) {
                events.add(new Ev(id, mitigated + 60, "status_page", author, "Статус-страница: «Работает в штатном режиме, наблюдаем»"));
            }
            events.add(new Ev(id, resolved, "resolved", author, "Решён"));
            if (pm != null) {
                events.add(new Ev(id, pm, "postmortem", author, "Разбор без поиска виноватых проведён"));
                int n = f.severity() <= 2 ? 2 + r.nextInt(3) : 1 + r.nextInt(2);
                String[] what = {"Добавить тревогу на долю ошибок", "Добавить инструкцию к тревоге", "Канарейка — дольше и с автоматическим откатом",
                        "Нагрузочный тест перед распродажей", "Повторы с отступом и разбросом в клиенте", "Лимиты памяти и проверка утечек",
                        "Автоматическое продление сертификатов", "Проверка правок DNS на втором резолвере", "Запас ёмкости на пик",
                        "Разделить пул соединений базы", "Тревога на скорость сгорания бюджета", "Дежурный — подтверждение в 5 минут"};
                for (int k = 0; k < n; k++) {
                    Rng g = st.at(f.no(), k);
                    LocalDate due = Clock.mskDate(pm).plusDays(14 + g.nextInt(31));
                    LocalDate done = null;
                    if (g.nextDouble() < 0.7) {
                        LocalDate d = Clock.mskDate(pm).plusDays(3 + g.nextInt(45));
                        if (d.isBefore(Clock.mskDate(clock.now))) done = d;
                    }
                    int who = ResponseModule.engineerOf(w, team, Clock.mskDate(pm), g);
                    items.add(new long[]{id, who, due.toEpochDay(), done == null ? Long.MIN_VALUE : done.toEpochDay()});
                    itemTitles.add(what[g.nextInt(what.length)]);
                }
            }
        }
        ctx.close("incidents");
        ctx.close("incident_services");
        events.sort((a, b) -> a.at() != b.at() ? Long.compare(a.at(), b.at()) : Integer.compare(a.incident(), b.incident()));
        TableSink ev = ctx.streamSink("incident_events");
        int eid = 0;
        for (Ev e : events) {
            if (e.at() >= clock.now) continue;
            ev.add(++eid, e.incident(), e.at(), e.kind(), e.author(), e.text());
        }
        ctx.close("incident_events");
        TableSink ai = ctx.streamSink("action_items");
        for (int i = 0; i < items.size(); i++) {
            long[] x = items.get(i);
            itemIncidents.add((int) x[0]);
            ai.add(i + 1, (int) x[0], (int) x[1], itemTitles.get(i), LocalDate.ofEpochDay(x[2]),
                    x[3] == Long.MIN_VALUE ? null : LocalDate.ofEpochDay(x[3]));
        }
        ctx.close("action_items");
        return out;
    }
}
