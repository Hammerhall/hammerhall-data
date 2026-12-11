package io.hammerhall.data.spt.raw;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.check.LongKeys;
import io.hammerhall.data.core.io.Json;
import io.hammerhall.data.core.random.Rng;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/**
 * Самопроверка тел ленты по тексту выпуска (спецификация Р3.4, §3, §6): 1 : 1 с {@code feed_messages} (те же id,
 * поставщик, матч); поля тела = поля строки (номер, матч, действие, вид, минута и добавленное, клуб, игрок, отправлено);
 * у «скальда» часы и период дают ту же минуту; событие тела есть в протоколе матча — независимо от правила номеров
 * (у «руны» — матч, минута, добавленное, вид; у «скальда» — матч, период, секунда часов, вид); у дублей сообщения —
 * одно и то же тело; форма — постоянный набор ключей каждой формы.
 */
final class RawChecks {
    private RawChecks() {
    }

    static final List<String> RUNA_KEYS = List.of("eventId", "matchId", "action", "type", "minute", "addedTime", "teamId",
            "playerId", "sentAt");
    static final List<String> SKALD_KEYS = List.of("feed", "msg_type", "fixture_id", "event", "sent_ts");

    static BufferedReader open(Path f) throws IOException {
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f), 1 << 16),
                StandardCharsets.UTF_8), 1 << 16);
    }

    static long h(long... v) {
        long x = 0x51ED27L;
        for (long a : v) x = Rng.mix64(x ^ a);
        return x;
    }

    static Long num(Object o) {
        return o instanceof Long l ? l : null;
    }

    static void run(Path dir, CheckReport report) throws IOException {
        // протокол: (матч, минута, добавленное, вид) и (матч, период, секунда часов, вид) событий ленты
        LongKeys byMinute = new LongKeys(), byClock = new LongKeys();
        Set<String> want = new HashSet<>(FeedForms.KINDS);
        try (BufferedReader r = open(dir.resolve("match_events.tsv.gz"))) {
            List<String> h = List.of(r.readLine().split("\t", -1));
            int cM = h.indexOf("match_id"), cP = h.indexOf("period"), cMs = h.indexOf("period_ms"), cK = h.indexOf("kind"),
                    cO = h.indexOf("outcome");
            for (String line; (line = r.readLine()) != null; ) {
                String[] v = line.split("\t", -1);
                String kind = v[cK];
                if (!want.contains(kind)) continue;
                int p = Integer.parseInt(v[cP]), ms = Integer.parseInt(v[cMs]);
                if (kind.equals("shot") && p == 5) continue;
                if (kind.equals("shot") && v[cO].equals("cancelled")) kind = "goal";
                long m = Long.parseLong(v[cM]), k = FeedForms.KINDS.indexOf(kind);
                int[] mm = FeedForms.minute(p, ms);
                byMinute.add(h(m, mm[0], mm[1], k));
                byClock.add(h(m, p, FeedForms.clockSeconds(FeedForms.clock(p, ms)), k));
            }
        }

        List<String> pair = new ArrayList<>(), fields = new ArrayList<>(), proto = new ArrayList<>(), form = new ArrayList<>(),
                dups = new ArrayList<>();
        long nPair = 0, nFields = 0, nProto = 0, nForm = 0, nDup = 0, rows = 0, runa = 0, skald = 0, dupGroups = 0;
        Map<String, Long> firstBody = new HashMap<>();
        try (BufferedReader fm = open(dir.resolve("feed_messages.tsv.gz"));
             BufferedReader fp = open(dir.resolve("feed_payloads.tsv.gz"))) {
            List<String> hm = List.of(fm.readLine().split("\t", -1)), hp = List.of(fp.readLine().split("\t", -1));
            int mId = hm.indexOf("id"), mProv = hm.indexOf("provider"), mEv = hm.indexOf("provider_event_id"),
                    mMatch = hm.indexOf("match_id"), mAct = hm.indexOf("action"), mKind = hm.indexOf("kind"),
                    mMin = hm.indexOf("minute"), mSt = hm.indexOf("stoppage"), mClub = hm.indexOf("club_id"),
                    mPl = hm.indexOf("player_id"), mSent = hm.indexOf("sent_at"), mSentMs = hm.indexOf("sent_ms");
            int pId = hp.indexOf("feed_message_id"), pProv = hp.indexOf("provider"), pMatch = hp.indexOf("match_id"),
                    pBody = hp.indexOf("body");
            while (true) {
                String a = fm.readLine(), b = fp.readLine();
                if (a == null && b == null) break;
                if (a == null || b == null) {
                    nPair++;
                    pair.add(a == null ? "тело без сообщения" : "сообщение без тела");
                    break;
                }
                rows++;
                String[] m = a.split("\t", -1), p = b.split("\t", -1);
                String id = m[mId];
                if (!id.equals(p[pId]) || !m[mProv].equals(p[pProv]) || !m[mMatch].equals(p[pMatch])) {
                    if (nPair++ < 5) pair.add("строка " + rows + ": сообщение " + id + ", тело " + p[pId]);
                    continue;
                }
                Map<?, ?> body = (Map<?, ?>) Json.parse(p[pBody]);
                int kind = FeedForms.KINDS.indexOf(m[mKind]), action = FeedForms.ACTIONS.indexOf(m[mAct]);
                long match = Long.parseLong(m[mMatch]), sent = Long.parseLong(m[mSent]) * 1000 + Long.parseLong(m[mSentMs]);
                Long club = m[mClub].isEmpty() ? null : Long.parseLong(m[mClub]), player = m[mPl].isEmpty() ? null : Long.parseLong(m[mPl]);
                long minute = Long.parseLong(m[mMin]), stoppage = m[mSt].isEmpty() ? -1 : Long.parseLong(m[mSt]);
                boolean ok;
                boolean inProto;
                if (m[mProv].equals("runa")) {
                    runa++;
                    if (!new ArrayList<>(body.keySet()).equals(RUNA_KEYS) && nForm++ < 5) form.add(id + ": ключи " + body.keySet());
                    Long added = num(body.get("addedTime"));
                    ok = m[mEv].equals(body.get("eventId")) && Objects.equals(match, num(body.get("matchId")))
                            && m[mAct].equals(body.get("action")) && FeedForms.RUNA_TYPES.get(kind).equals(body.get("type"))
                            && Objects.equals(minute, num(body.get("minute"))) && (added == null ? -1 : added) == stoppage
                            && (stoppage < 0) == (body.get("addedTime") == null)
                            && Objects.equals(club, num(body.get("teamId"))) && Objects.equals(player, num(body.get("playerId")))
                            && FeedForms.isoMs(sent).equals(body.get("sentAt"));
                    inProto = byMinute.contains(h(match, minute, stoppage, kind));
                } else {
                    skald++;
                    if (!new ArrayList<>(body.keySet()).equals(SKALD_KEYS) && nForm++ < 5) form.add(id + ": ключи " + body.keySet());
                    Map<?, ?> ev = body.get("event") instanceof Map<?, ?> e ? e : Map.of();
                    Long period = num(ev.get("period"));
                    String clock = String.valueOf(ev.get("clock"));
                    int[] mm = period == null ? null : FeedForms.minuteOfClock(period.intValue(), clock);
                    Long team = ev.get("team") instanceof Map<?, ?> t ? num(t.get("id")) : null;
                    Long pl = ev.get("player") instanceof Map<?, ?> t ? num(t.get("id")) : null;
                    ok = "skald".equals(body.get("feed")) && m[mEv].equals(ev.get("id"))
                            && Objects.equals(match, num(body.get("fixture_id")))
                            && FeedForms.SKALD_TYPES.get(action).equals(body.get("msg_type"))
                            && FeedForms.SKALD_CATEGORIES.get(kind).equals(ev.get("category"))
                            && mm != null && mm[0] == minute && mm[1] == stoppage
                            && (club == null) == !ev.containsKey("team") && Objects.equals(club, team)
                            && (player == null) == !ev.containsKey("player") && Objects.equals(player, pl)
                            && Objects.equals(sent, num(body.get("sent_ts")));
                    inProto = period != null && byClock.contains(h(match, period, FeedForms.clockSeconds(clock), kind));
                }
                if (!ok && nFields++ < 5) fields.add(id + ": тело " + p[pBody] + " ≠ строке");
                if (!inProto && nProto++ < 5) proto.add(id + ": события тела нет в протоколе матча " + match);
                String key = m[mProv] + "|" + m[mEv] + "|" + m[mAct] + "|" + m[mSent] + "|" + m[mSentMs];
                long bh = Rng.mix64(p[pBody].hashCode()) ^ p[pBody].length();
                Long prev = firstBody.putIfAbsent(key, bh);
                if (prev != null) {
                    dupGroups++;
                    if (prev != bh && nDup++ < 5) dups.add(id + ": повтор сообщения с другим телом");
                }
            }
        }
        report.expectNone("тела ленты: 1 : 1 с feed_messages (id, поставщик, матч)", nPair, pair, "строк " + rows);
        report.expectNone("тела ленты: поля тела = поля строки ленты", nFields, fields, "runa " + runa + ", skald " + skald);
        report.expectNone("тела ленты: событие тела — в протоколе матча (минута или часы, период, вид)", nProto, proto,
                "событий протокола " + byMinute.size());
        report.expectNone("тела ленты: постоянный набор ключей формы поставщика", nForm, form, "");
        report.expectNone("тела ленты: у повтора сообщения — то же тело", nDup, dups, "повторов " + dupGroups);
        report.expect("тела ленты: обе формы есть", runa > 0 && skald > 0, "runa " + runa + ", skald " + skald);
    }
}
