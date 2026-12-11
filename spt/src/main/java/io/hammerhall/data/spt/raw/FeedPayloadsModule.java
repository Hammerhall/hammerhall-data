package io.hammerhall.data.spt.raw;

import io.hammerhall.data.core.check.Aggregate;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.spt.io.TsvIn;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Модуль {@code raw} ({@code spt-gen 0.2.0}): тела сообщений ленты поставщиков ({@code feed_payloads}) — 1 : 1 с
 * выпущенной {@code feed_messages}, в форме поставщика ({@link FeedForms}). Модуль расширения: идёт последним, читает
 * опубликованные таблицы прогона из папки выпуска ({@code feed_messages}, {@code match_events}), случайности нет.
 *
 * <p>Часы матча «скальда» («ММ:СС») и период — из протокола: номер события у поставщика — порядковый номер события
 * ленты в протоколе матча ({@code match_events} по {@code seq}, виды ленты, без ударов серии пенальти): у «руны» —
 * {@code R<матч>-<номер>}, у «скальда» — 40 бит FNV-1a от {@code "<матч>/<номер>"}. Сопоставление проверяется при
 * сборке: минута и добавленное время строки ленты = минута события протокола, вид — тот же (гол, отменённый VAR, в
 * протоколе — удар с исходом {@code cancelled}).
 */
public final class FeedPayloadsModule implements Module {
    public static final String NAME = "raw";
    public static final List<String> TABLES = RawTables.TABLES;

    private boolean ran;

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("events");
    }

    @Override
    public List<String> tables() {
        return TABLES;
    }

    /** Сообщения ленты выпуска — массивами, в порядке id. */
    static final class Messages {
        int n;
        long[] id = new long[1 << 16], sentMs = new long[1 << 16];
        byte[] prov = new byte[1 << 16], action = new byte[1 << 16], kind = new byte[1 << 16], period = new byte[1 << 16];
        short[] minute = new short[1 << 16], stoppage = new short[1 << 16];
        int[] match = new int[1 << 16], club = new int[1 << 16], player = new int[1 << 16], periodMs = new int[1 << 16];
        String[] eventId = new String[1 << 16];

        void grow() {
            int c = id.length * 2;
            id = Arrays.copyOf(id, c);
            sentMs = Arrays.copyOf(sentMs, c);
            prov = Arrays.copyOf(prov, c);
            action = Arrays.copyOf(action, c);
            kind = Arrays.copyOf(kind, c);
            period = Arrays.copyOf(period, c);
            minute = Arrays.copyOf(minute, c);
            stoppage = Arrays.copyOf(stoppage, c);
            match = Arrays.copyOf(match, c);
            club = Arrays.copyOf(club, c);
            player = Arrays.copyOf(player, c);
            periodMs = Arrays.copyOf(periodMs, c);
            eventId = Arrays.copyOf(eventId, c);
        }
    }

    static int index(List<String> l, String v, String what) {
        int i = l.indexOf(v);
        if (i < 0) throw new IllegalStateException(what + " «" + v + "» не из " + l);
        return i;
    }

    static Messages readMessages(Path dir) throws IOException {
        Messages m = new Messages();
        List<String> provs = List.of("runa", "skald");
        TsvIn.read(dir.resolve("feed_messages.tsv.gz"), r -> {
            if (m.n == m.id.length) m.grow();
            int i = m.n++;
            m.id[i] = r.getLong("id");
            m.prov[i] = (byte) index(provs, r.get("provider"), "поставщик");
            m.eventId[i] = r.get("provider_event_id");
            m.match[i] = r.getInt("match_id");
            m.action[i] = (byte) index(FeedForms.ACTIONS, r.get("action"), "действие");
            m.kind[i] = (byte) index(FeedForms.KINDS, r.get("kind"), "вид");
            m.minute[i] = (short) r.getInt("minute");
            m.stoppage[i] = (short) (r.isNull("stoppage") ? -1 : r.getInt("stoppage"));
            m.club[i] = r.isNull("club_id") ? 0 : r.getInt("club_id");
            m.player[i] = r.isNull("player_id") ? 0 : r.getInt("player_id");
            m.sentMs[i] = r.getLong("sent_at") * 1000 + r.getInt("sent_ms");
        });
        return m;
    }

    /** Номер события «скальда»: {@code sk-} и 40 бит FNV-1a от {@code "<матч>/<номер>"} (шестнадцатеричные, строчные). */
    static String skaldId(int match, int counter) {
        return "sk-" + Long.toHexString(RandomStreams.fnv64(match + "/" + counter) & 0xffffffffffL);
    }

    /**
     * Период и миллисекунды от его начала каждого сообщения — по событию протокола с тем же номером поставщика; ошибка,
     * если номер вне протокола или минута и вид не сходятся.
     */
    static void resolve(Path dir, Messages m) throws IOException {
        Map<Integer, List<Integer>> byMatch = new HashMap<>();
        for (int i = 0; i < m.n; i++) byMatch.computeIfAbsent(m.match[i], k -> new ArrayList<>()).add(i);
        Set<String> want = new HashSet<>(FeedForms.KINDS);
        int[] cur = {-1};
        int[][] buf = {new int[1024], new int[1024], new int[1024]};
        int[] len = {0};
        Set<Integer> seen = new HashSet<>();
        int cancelledShot = FeedForms.KINDS.indexOf("shot") + 100;
        Runnable flush = () -> {
            if (cur[0] < 0) return;
            List<Integer> msgs = byMatch.remove(cur[0]);
            if (msgs == null) return;
            Map<String, Integer> sk = new HashMap<>();
            for (int c = 1; c <= len[0]; c++) sk.put(skaldId(cur[0], c), c);
            for (int i : msgs) {
                String e = m.eventId[i];
                int c;
                if (m.prov[i] == 0) {
                    int dash = e.lastIndexOf('-');
                    c = e.startsWith("R" + cur[0] + "-") ? Integer.parseInt(e.substring(dash + 1)) : -1;
                } else {
                    c = sk.getOrDefault(e, -1);
                }
                if (c < 1 || c > len[0]) throw new IllegalStateException("лента: событие " + e + " матча " + cur[0] + " — не в протоколе");
                int p = buf[0][c - 1], ms = buf[1][c - 1], k = buf[2][c - 1];
                int[] mm = FeedForms.minute(p, ms);
                boolean kindOk = k == m.kind[i] || (k == cancelledShot && FeedForms.KINDS.get(m.kind[i]).equals("goal"));
                if (mm[0] != m.minute[i] || mm[1] != m.stoppage[i] || !kindOk) {
                    throw new IllegalStateException("лента: событие " + e + " матча " + cur[0] + " — минута или вид не как в протоколе");
                }
                m.period[i] = (byte) p;
                m.periodMs[i] = ms;
            }
        };
        TsvIn.read(dir.resolve("match_events.tsv.gz"), r -> {
            int match = r.getInt("match_id");
            if (match != cur[0]) {
                flush.run();
                if (!seen.add(match)) throw new IllegalStateException("протокол: события матча " + match + " не подряд");
                cur[0] = match;
                len[0] = 0;
            }
            String kind = r.get("kind");
            if (!want.contains(kind)) return;
            int period = r.getInt("period");
            if (kind.equals("shot") && period == 5) return;
            if (len[0] == buf[0].length) for (int j = 0; j < 3; j++) buf[j] = Arrays.copyOf(buf[j], len[0] * 2);
            buf[0][len[0]] = period;
            buf[1][len[0]] = r.getInt("period_ms");
            int k = FeedForms.KINDS.indexOf(kind);
            buf[2][len[0]] = kind.equals("shot") && "cancelled".equals(r.get("outcome")) ? cancelledShot : k;
            len[0]++;
        });
        flush.run();
        if (!byMatch.isEmpty()) throw new IllegalStateException("лента: матчей без протокола " + byMatch.size());
    }

    /** Тело сообщения {@code i} в форме его поставщика. */
    static Map<String, Object> body(Messages m, int i) {
        Integer club = m.club[i] == 0 ? null : m.club[i], player = m.player[i] == 0 ? null : m.player[i];
        if (m.prov[i] == 0) {
            return FeedForms.runa(m.eventId[i], m.match[i], m.action[i], m.kind[i], m.minute[i], m.stoppage[i], club, player,
                    m.sentMs[i]);
        }
        return FeedForms.skald(m.eventId[i], m.match[i], m.action[i], m.kind[i], m.period[i],
                FeedForms.clock(m.period[i], m.periodMs[i]), club, player, m.sentMs[i]);
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        Path dir = ctx.config().out();
        Messages m = readMessages(dir);
        resolve(dir, m);
        TableSink t = ctx.streamSink("feed_payloads");
        long[] perProv = new long[2];
        for (int i = 0; i < m.n; i++) {
            t.add(m.id[i], m.prov[i] == 0 ? "runa" : "skald", m.match[i], body(m, i));
            perProv[m.prov[i]]++;
        }
        ctx.close("feed_payloads");
        ran = true;
        ctx.log("тела ленты: " + m.n + " (runa " + perProv[0] + ", skald " + perProv[1] + ")");
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        if (!ran) {
            report.fail("тела ленты: самопроверка", "модуль не прогнан");
            return;
        }
        try {
            RawChecks.run(ctx.config().out(), report);
        } catch (IOException e) {
            report.fail("тела ленты: самопроверка", e.toString());
        }
    }

    @Override
    public List<Aggregate> aggregates() {
        return List.of(Aggregate.countEq("feed_payloads", "provider", "runa"), Aggregate.countEq("feed_payloads", "provider", "skald"),
                Aggregate.distinct("feed_payloads", "match_id"));
    }
}
