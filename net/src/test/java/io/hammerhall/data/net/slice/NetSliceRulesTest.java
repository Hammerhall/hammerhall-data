package io.hammerhall.data.net.slice;

import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.Table;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;
import io.hammerhall.data.net.NetSchema;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила среза {@code net} на поддельных строках. */
class NetSliceRulesTest {
    static final Schema S = NetSchema.build();
    static final Instant NOW = Instant.parse("2027-09-01T00:00:00Z");
    static final long T = 1_800_000_000L, RAW = NOW.getEpochSecond() - 2 * 86_400L;

    static Map<String, Map<String, Map<String, String>>> routes() {
        Map<String, Map<String, String>> r = new LinkedHashMap<>();
        r.put("1", Map.of());                                  // GET kremen.example/ — без номера
        r.put("3", Map.of("ref_kind", "product"));
        r.put("25", Map.of("ref_kind", "order"));
        r.put("43", Map.of("ref_kind", "view"));
        r.put("46", Map.of("ref_kind", "login"));
        Map<String, Map<String, Map<String, String>>> l = new HashMap<>();
        l.put("routes", r);
        return l;
    }

    static SliceRule rule(String name, Table t, Map<String, OwnKeys> own, Map<String, Map<String, Map<String, String>>> lookups,
                          double share) {
        SliceRule r = new SliceRules().rules().get(name);
        RuleContext ctx = FakeSlice.context("net", t, own, lookups, share, NOW);
        r.bind(ctx);
        return r;
    }

    static String req(long id, long at, int route, String ref, String ip, String ua) {
        return id + "\t" + at + "\t0\t" + (at + 2) + "\t1\t" + route + "\t" + ref + "\t200\t40\t900\t" + ip + "\t" + ua + "\tpass\t\t1\t1";
    }

    static Map<String, OwnKeys> neighbours() {
        Map<String, OwnKeys> own = new HashMap<>();
        own.put("mov.views.id", FakeSlice.keys(777L));
        own.put("sto.orders.id", FakeSlice.keys(5L));
        own.put("bnk.logins.id", FakeSlice.keys(9L));
        return own;
    }

    @Test
    void requestWithNeighbourNumberFollowsNeighbourOnlyEvenWhenTheVisitIsDrawn() {
        Table t = S.table("http_requests");
        SliceRule all = rule("NetRequests", t, neighbours(), routes(), 1.0);
        assertTrue(all.keep(FakeSlice.row(t, req(1, T, 43, "777", "198.18.0.1", "svartalfheim/4.1 (android)"))));
        assertTrue(all.keep(FakeSlice.row(t, req(2, T, 25, "5", "198.18.0.1", "kremen-app/3.1 (ios)"))));
        assertTrue(all.keep(FakeSlice.row(t, req(3, T, 46, "9", "198.18.0.1", "draupnir-app/6.2 (android)"))));
        // чужой просмотр, заказ, вход — не в срез, даже если посещение выиграло жребий
        assertFalse(all.keep(FakeSlice.row(t, req(4, T, 43, "778", "198.18.0.1", "svartalfheim/4.1 (android)"))));
        assertFalse(all.keep(FakeSlice.row(t, req(5, T, 25, "6", "198.18.0.1", "kremen-app/3.1 (ios)"))));
        assertFalse(all.keep(FakeSlice.row(t, req(6, T, 46, "10", "198.18.0.1", "draupnir-app/6.2 (android)"))));
    }

    @Test
    void requestWithoutNeighbourNumberIsDrawnByVisit() {
        Table t = S.table("http_requests");
        SliceRule all = rule("NetRequests", t, neighbours(), routes(), 1.0), none = rule("NetRequests", t, neighbours(), routes(), 0.0);
        String[] rows = {req(1, T, 1, "", "198.18.0.1", "kremen-web/26.1 (desktop; windows)"),
                req(2, T, 3, "1234", "198.18.0.1", "findex-bot/2.1 (+https://findex.example/bot)"),
                req(3, T, 43, "", "198.18.0.1", "svartalfheim/4.1 (android)")};   // неудачная попытка старта — без номера
        for (String r : rows) {
            assertTrue(all.keep(FakeSlice.row(t, r)));
            assertFalse(none.keep(FakeSlice.row(t, r)));
        }
    }

    @Test
    void visitDrawIsOneDecisionPerClientAndUtcDay() {
        Table t = S.table("http_requests");
        double s = WorldSlice.SMALL;
        SliceRule r = rule("NetRequests", t, neighbours(), routes(), s);
        long day0 = Math.floorDiv(T, 86_400L) * 86_400L;
        int kept = 0;
        for (int v = 0; v < 4000; v++) {
            String ip = "198.18." + (v / 250) + "." + (v % 250), ua = "kremen-web/26." + (v % 7) + " (desktop; windows)";
            boolean first = r.keep(FakeSlice.row(t, req(10, day0 + 10, 1, "", ip, ua)));
            assertEquals(first, r.keep(FakeSlice.row(t, req(11, day0 + 86_399, 3, "17", ip, ua))), "одно посещение — одно решение");
            assertEquals(WorldSlice.drawOwn(SliceRules.VISITS, WorldSlice.SEED, SliceRules.visitKey(ip, ua, day0)) < s, first);
            if (first) kept++;
        }
        assertTrue(kept > 0 && kept < 60, "доля ≈ s: " + kept + " из 4000");
    }

    @Test
    void sessionByViewOrByVisit() {
        Table t = S.table("playback_sessions");
        Map<String, OwnKeys> own = Map.of("mov.views.id", FakeSlice.keys(777L));
        SliceRule all = rule("NetSessions", t, own, Map.of(), 1.0), none = rule("NetSessions", t, own, Map.of(), 0.0);
        String view = "1\t777\tview\t5\t" + T + "\t198.18.0.1\tsvartalfheim/4.1 (android)\t900\tFHD\t5000\t100\t10\t0\t0\t0.9\t";
        String other = "2\t778\tview\t5\t" + T + "\t198.18.0.1\tsvartalfheim/4.1 (android)\t900\tFHD\t5000\t100\t10\t0\t0\t0.9\t";
        String failed = "3\t\tfailed\t5\t" + T + "\t198.18.0.1\tsvartalfheim/4.1 (android)\t\t\t\t0\t0\t0\t0\t\thttp_5xx";
        assertTrue(none.keep(FakeSlice.row(t, view)));
        assertFalse(all.keep(FakeSlice.row(t, other)));
        assertTrue(all.keep(FakeSlice.row(t, failed)));
        assertFalse(none.keep(FakeSlice.row(t, failed)));
    }

    /** Справочник узлов: площадки 1 и 2, роли k8s и db; узел 2 — не всё окно (введён позже), 4 — выведен. */
    static Map<String, Map<String, Map<String, String>>> hosts() {
        long before = 1_700_000_000L, later = 1_790_000_000L;
        Map<String, Map<String, String>> h = new LinkedHashMap<>();
        h.put("1", host(1, "k8s", before, null));
        h.put("2", host(1, "k8s", later, null));
        h.put("3", host(1, "db", before, null));
        h.put("4", host(2, "k8s", before, later));
        h.put("5", host(2, "k8s", before, null));
        Map<String, Map<String, Map<String, String>>> l = new HashMap<>();
        l.put("hosts", h);
        return l;
    }

    static Map<String, String> host(int site, String role, long from, Long to) {
        Map<String, String> m = new HashMap<>();
        m.put("site_id", Integer.toString(site));
        m.put("role", role);
        m.put("commissioned_at", Long.toString(from));
        m.put("decommissioned_at", to == null ? null : Long.toString(to));
        return m;
    }

    @Test
    void smallParkIsOneHostPerSiteAndRolePreferringWholeWindow() {
        boolean[] park = SliceRules.smallPark(FakeSlice.context("net", S.table("host_metrics"), Map.of(), hosts(), 0.005, NOW));
        assertTrue(park[1], "весь срок — раньше введённого позже");
        assertFalse(park[2]);
        assertTrue(park[3]);
        assertFalse(park[4], "выведенный уступает живому");
        assertTrue(park[5]);
    }

    @Test
    void hostRowsAreParkWholeAndAllHostsInRawWindow() {
        Table t = S.table("host_metrics");
        SliceRule r = rule("NetHostRows", t, Map.of(), hosts(), 0.005);
        String tail = "\t60\t10.00\t20.0\t30.00\t40.0\t50.0\t1.00\t2.00";
        assertTrue(r.keep(FakeSlice.row(t, "1\t" + T + tail)));
        assertFalse(r.keep(FakeSlice.row(t, "2\t" + T + tail)));
        assertTrue(r.keep(FakeSlice.row(t, "2\t" + RAW + tail)));
        assertFalse(r.keep(FakeSlice.row(t, "2\t" + (RAW - 3600) + tail)));
    }

    @Test
    void logLineFollowsItsRequestElseParkOrRawWindow() {
        Table t = S.table("log_lines");
        Map<String, OwnKeys> own = Map.of("http_requests", FakeSlice.keys(42L));
        SliceRule r = rule("NetLogs", t, own, hosts(), 0.005);
        String access = "1\t2\taccess\t" + T + "\t0\t" + T + "\t/var/log/edge/access.log\t0\t42\tline";
        String foreign = "2\t1\tapp\t" + T + "\t0\t" + RAW + "\t/var/log/pods/x/app.log\t0\t43\tline";
        String syslogPark = "3\t1\tsyslog\t" + T + "\t0\t" + T + "\t/var/log/syslog\t0\t\tline";
        String syslogRaw = "4\t2\tsyslog\t" + RAW + "\t0\t" + RAW + "\t/var/log/syslog\t0\t\tline";
        String syslogOld = "5\t2\tsyslog\t" + T + "\t0\t" + T + "\t/var/log/syslog\t0\t\tline";
        assertTrue(r.keep(FakeSlice.row(t, access)));
        assertFalse(r.keep(FakeSlice.row(t, foreign)), "строка чужого запроса — нет, хоть узел в парке и в окне");
        assertTrue(r.keep(FakeSlice.row(t, syslogPark)));
        assertTrue(r.keep(FakeSlice.row(t, syslogRaw)));
        assertFalse(r.keep(FakeSlice.row(t, syslogOld)));
    }

    @Test
    void scannedAnchorsKeepTheSeedVisitAroundItsNumberedRow() {
        Table t = S.table("http_requests");
        String ip = "198.18.3.4", ua = "kremen-web/26.3 (desktop; windows)";
        List<String> full = List.of(req(100, T, 25, "5", ip, ua),             // свой заказ — якорь
                req(101, T, 25, "6", "198.18.9.9", ua),                         // чужой заказ — не якорь
                req(102, T - 600, 1, "", ip, ua));                              // строка без номера — не якорь
        FakeSlice.WithScan ctx = (FakeSlice.WithScan) FakeSlice.withScan(FakeSlice.context("net", t, neighbours(), routes(), 0.0, NOW),
                Map.of("http_requests", full));
        SliceRules.Requests r = (SliceRules.Requests) new SliceRules().rules().get("NetRequests");
        r.bind(ctx);
        assertEquals(1, ctx.scans);
        assertEquals(1, r.anchors().size());
        assertTrue(r.keep(FakeSlice.row(t, req(1, T - 3600, 3, "17", ip, ua))), "карточка товара за час до заказа");
        assertTrue(r.keep(FakeSlice.row(t, req(2, T - 5, 25, "", ip, ua))), "неудачная попытка заказа перед итоговой");
        assertTrue(r.keep(FakeSlice.row(t, req(3, T + 1800, 1, "", ip, ua))));
        assertFalse(r.keep(FakeSlice.row(t, req(4, T - 3 * 3600, 1, "", ip, ua))), "раньше окна");
        assertFalse(r.keep(FakeSlice.row(t, req(5, T + 7200, 1, "", ip, ua))), "позже окна");
        assertFalse(r.keep(FakeSlice.row(t, req(6, T - 60, 1, "", ip, "kremen-app/3.1 (ios)"))), "другой клиент");
        assertFalse(r.keep(FakeSlice.row(t, req(7, T - 60, 1, "", "198.18.9.9", ua))), "у чужого заказа посещения нет");
        assertFalse(r.keep(FakeSlice.row(t, req(8, T, 25, "6", ip, ua))), "чужой номер — никогда, даже в посещении зерна");
    }

    @Test
    void withoutScanThereAreNoAnchors() {
        Table t = S.table("http_requests");
        SliceRules.Requests r = (SliceRules.Requests) rule("NetRequests", t, neighbours(), routes(), 0.0);
        assertEquals(0, r.anchors().size());
        assertFalse(r.keep(FakeSlice.row(t, req(2, T - 5, 25, "", "198.18.3.4", "kremen-web/26.3 (desktop; windows)"))));
    }

    @Test
    void scannedAnchorsKeepFailedStartsAndPreviewsOfOwnView() {
        Table t = S.table("playback_sessions");
        Map<String, OwnKeys> own = Map.of("mov.views.id", FakeSlice.keys(777L));
        String ip = "198.18.0.7", ua = "svartalfheim-tv/5.2 (tizen)";
        String view = "10\t777\tview\t5\t" + T + "\t" + ip + "\t" + ua + "\t900\tFHD\t5000\t100\t10\t0\t0\t0.9\t";
        String failed = "9\t\tfailed\t5\t" + (T - 9) + "\t" + ip + "\t" + ua + "\t\t\t\t0\t0\t0\t0\t\tstart_timeout";
        String preview = "8\t\tpreview\t5\t" + (T - 400) + "\t" + ip + "\t" + ua + "\t700\tHD\t3000\t50\t5\t0\t0\t1.0\t";
        String elsewhere = "7\t\tabandoned\t5\t" + (T - 400) + "\t198.18.0.8\t" + ua + "\t700\tHD\t3000\t50\t5\t0\t0\t1.0\t";
        SliceRule r = new SliceRules().rules().get("NetSessions");
        r.bind(FakeSlice.withScan(FakeSlice.context("net", t, own, Map.of(), 0.0, NOW), Map.of("playback_sessions", List.of(elsewhere, preview, failed, view))));
        assertTrue(r.keep(FakeSlice.row(t, failed)));
        assertTrue(r.keep(FakeSlice.row(t, preview)));
        assertTrue(r.keep(FakeSlice.row(t, view)));
        assertFalse(r.keep(FakeSlice.row(t, elsewhere)));
    }

    @Test
    void anchorsWindowEdges() {
        Anchors a = new Anchors();
        assertFalse(a.covers("x", "y", T), "без подготовки — пусто");
        a.add("x", "y", T);
        a.add("x", "y", T + 10 * 3600);
        assertEquals(2, a.size());
        assertTrue(a.covers("x", "y", T - Anchors.BEFORE));
        assertFalse(a.covers("x", "y", T - Anchors.BEFORE - 1));
        assertTrue(a.covers("x", "y", T + Anchors.AFTER));
        assertFalse(a.covers("x", "y", T + Anchors.AFTER + 1));
        assertTrue(a.covers("x", "y", T + 10 * 3600 - 60));
    }

    @Test
    void rowsAreUnchangedRowObjects() {
        Row r = FakeSlice.row(S.table("http_requests"), req(1, T, 1, "", "198.18.0.1", "x"));
        assertTrue(r.isNull(6));
    }
}
