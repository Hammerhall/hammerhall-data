package io.hammerhall.data.net.slice;

import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.slice.Draw;
import io.hammerhall.data.core.slice.OwnKeys;
import io.hammerhall.data.core.slice.Row;
import io.hammerhall.data.core.slice.RuleContext;
import io.hammerhall.data.core.slice.SliceRule;
import io.hammerhall.data.core.world.WorldSlice;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetDataset;
import io.hammerhall.data.net.world.Fleet;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Особые случаи среза мира набора {@code net} (роль {@code rule} в {@code net/slice-roles.csv}). Генератор набора этот
 * класс не зовёт — файлы выпуска не меняются.
 *
 * <ul>
 *   <li>{@code NetRequests} — запрос на краю: строка с деловым номером соседа ({@code routes.ref_kind} = {@code view},
 *       {@code order}, {@code login}) — «своя», если номер — просмотр, заказ или вход среза (чужой — никогда); прочие
 *       строки (чтения, неудачные попытки, каталог, фон, роботы, атаки) — посещение зерна ({@link Anchors}: тот же
 *       адрес и клиент в окне вокруг своей строки с номером; якоря — чтением своей таблицы в {@code bind},
 *       {@link Scan}) или жребий посещения {@value #VISITS} по ключу {@link #visitKey}.</li>
 *   <li>{@code NetSessions} — сессия видео: у просмотра — по {@code view_id}; брошенные, неудачные и превью — посещение
 *       своего просмотра (как у запросов) или тот же жребий посещения (тот же ключ: посещение — вместе с его
 *       запросами).</li>
 * </ul>
 *
 * <p><b>Вариант «парк {@code small}»</b> (по умолчанию в файле ролей не включён: ряды и журналы узлов — окном сырья,
 * ролью {@code window}; включается заменой роли на {@code rule}, ≈ +1,5 млн строк в обоих размерах):
 * <ul>
 *   <li>{@code NetLogs} — строка журнала: с {@code request_id} — за своим запросом; прочие — у парка {@code small}
 *       (узел на площадку и роль) за всё окно и у всех узлов за {@value #RAW_DAYS} суток сырья до «сейчас» (по
 *       приходу в хранилище).</li>
 *   <li>{@code NetHostRows} — узел × час: парк {@code small} за всё окно и все узлы за сутки сырья.</li>
 * </ul>
 */
public final class SliceRules implements io.hammerhall.data.core.slice.SliceRules {
    /** Поток жребия посещений вне истины (фон, атаки, роботы и посещения без делового номера). */
    public static final String VISITS = "slice.net.visits";
    /** Суток сырья до «сейчас» — как у профиля {@code small} ({@link Clock#rawDays}). */
    public static final int RAW_DAYS = 2;

    @Override
    public Map<String, SliceRule> rules() {
        return Map.of("NetRequests", new Requests(), "NetSessions", new Sessions(), "NetLogs", new Logs(),
                "NetHostRows", new HostRows());
    }

    /** Ключ посещения для жребия: адрес клиента, клиент и сутки UTC момента — строки одного посетителя за сутки вместе. */
    public static String visitKey(String clientIp, String userAgent, long at) {
        return clientIp + "\t" + userAgent + "\t" + Math.floorDiv(at, 86_400L);
    }

    /** Начало сырья: «сейчас» набора минус {@value #RAW_DAYS} суток. */
    static long rawFrom(RuleContext ctx) {
        return ctx.now().getEpochSecond() - RAW_DAYS * 86_400L;
    }

    /**
     * Парк профиля {@code small}: тот же отбор, что у генератора ({@link Fleet#select}) — по узлу на площадку и роль,
     * узлы всего окна раньше, затем жребий {@code world.hosts.profile} seed выпуска; узлы — из справочника {@code hosts}.
     */
    static boolean[] smallPark(RuleContext ctx) {
        Map<String, String> site = ctx.lookup("hosts", "id", "site_id"), role = ctx.lookup("hosts", "id", "role"),
                from = ctx.lookup("hosts", "id", "commissioned_at"), to = ctx.lookup("hosts", "id", "decommissioned_at");
        List<Fleet.Host> hosts = new ArrayList<>();
        for (int id = 1; site.containsKey(Integer.toString(id)); id++) {
            String k = Integer.toString(id), end = to.get(k);
            hosts.add(new Fleet.Host(id, Integer.parseInt(site.get(k)), "", role.get(k), 0, 0, 0, "", "",
                    Long.parseLong(from.get(k)), end == null || end.isEmpty() ? null : Long.valueOf(end), 0, 0));
        }
        if (hosts.size() != site.size()) throw new IllegalStateException("hosts: id не подряд с 1 (" + hosts.size() + " из " + site.size() + ")");
        NetDataset ds = new NetDataset();
        return Fleet.select(hosts, Profile.SMALL, new Clock(ds.period(), Profile.SMALL), new RandomStreams(NetDataset.DEFAULT_SEED));
    }

    static boolean in(boolean[] park, long host) {
        return host > 0 && host < park.length && park[(int) host];
    }

    /** Запросы на краю. */
    static final class Requests implements SliceRule {
        static final int NONE = 0, VIEW = 1, ORDER = 2, LOGIN = 3;
        private int at, route, ref, ip, ua;
        private byte[] kind;
        private OwnKeys views, orders, logins;
        private Draw visits;
        private final Anchors anchors = new Anchors();

        @Override
        public void bind(RuleContext ctx) {
            at = ctx.col("at");
            route = ctx.col("route_id");
            ref = ctx.col("ref");
            ip = ctx.col("client_ip");
            ua = ctx.col("user_agent");
            Map<String, String> kinds = ctx.lookup("routes", "id", "ref_kind");
            int max = 0;
            for (String k : kinds.keySet()) max = Math.max(max, Integer.parseInt(k));
            kind = new byte[max + 1];
            for (Map.Entry<String, String> e : kinds.entrySet()) {
                String v = e.getValue() == null ? "" : e.getValue();
                kind[Integer.parseInt(e.getKey())] = (byte) switch (v) {
                    case "view" -> VIEW;
                    case "order" -> ORDER;
                    case "login" -> LOGIN;
                    default -> NONE;
                };
            }
            views = ctx.own("mov.views.id");
            orders = ctx.own("sto.orders.id");
            logins = ctx.own("bnk.logins.id");
            visits = ctx.draw(VISITS, WorldSlice.SEED);
            // якоря посещений зерна: свои строки с номером — до решения строк (нужны и строки раньше якоря)
            Scan.run(ctx, "http_requests", List.of("route_id", "ref", "client_ip", "user_agent", "at"), f -> {
                String n = Scan.text(f[1]);
                if (n != null && business(Long.parseLong(f[0]), Long.parseLong(n)) == Boolean.TRUE) {
                    anchors.add(f[2], f[3], Long.parseLong(f[4]));
                }
            });
        }

        /** Строка с номером соседа: своя ли; {@code null} — у маршрута нет номера соседа. */
        private Boolean business(long r, long n) {
            int k = r >= 0 && r < kind.length ? kind[(int) r] : NONE;
            if (k == NONE) return null;
            return switch (k) {
                case VIEW -> views.contains(n);
                case ORDER -> orders.contains(n);
                default -> logins.contains(n);
            };
        }

        /** Якоря посещений (после {@code bind}). */
        Anchors anchors() {
            return anchors;
        }

        @Override
        public boolean keep(Row row) {
            Boolean b = row.isNull(ref) ? null : business(row.asLong(route), row.asLong(ref));
            // дело соседа: только своё — строка с чужим просмотром, заказом или входом в срез не идёт
            if (b != null) return b;
            long t = row.asLong(at);
            return anchors.covers(row.text(ip), row.text(ua), t) || visits.pick(visitKey(row.text(ip), row.text(ua), t));
        }
    }

    /** Сессии видео на точках. */
    static final class Sessions implements SliceRule {
        private int view, started, ip, ua;
        private OwnKeys views;
        private Draw visits;
        private final Anchors anchors = new Anchors();

        @Override
        public void bind(RuleContext ctx) {
            view = ctx.col("view_id");
            started = ctx.col("started_at");
            ip = ctx.col("client_ip");
            ua = ctx.col("user_agent");
            views = ctx.own("mov.views.id");
            visits = ctx.draw(VISITS, WorldSlice.SEED);
            // якоря: сессии своих просмотров (неудачные старты и превью — перед ними)
            Scan.run(ctx, "playback_sessions", List.of("view_id", "client_ip", "user_agent", "started_at"), f -> {
                String v = Scan.text(f[0]);
                if (v != null && views.contains(Long.parseLong(v))) anchors.add(f[1], f[2], Long.parseLong(f[3]));
            });
        }

        Anchors anchors() {
            return anchors;
        }

        @Override
        public boolean keep(Row row) {
            if (!row.isNull(view)) return views.contains(row.asLong(view));
            long t = row.asLong(started);
            return anchors.covers(row.text(ip), row.text(ua), t) || visits.pick(visitKey(row.text(ip), row.text(ua), t));
        }
    }

    /** Строки журналов узлов. */
    static final class Logs implements SliceRule {
        private int host, received, request;
        private OwnKeys requests;
        private boolean[] park;
        private long rawFrom;

        @Override
        public void bind(RuleContext ctx) {
            host = ctx.col("host_id");
            received = ctx.col("received_at");
            request = ctx.col("request_id");
            requests = ctx.own("http_requests");
            park = smallPark(ctx);
            rawFrom = rawFrom(ctx);
        }

        @Override
        public boolean keep(Row row) {
            // access и ошибки приложений — за своим запросом (и строка access разбирается ровно в него)
            if (!row.isNull(request)) return requests.contains(row.asLong(request));
            return in(park, row.asLong(host)) || row.asLong(received) >= rawFrom;
        }
    }

    /** Узел × час. */
    static final class HostRows implements SliceRule {
        private int host, at;
        private boolean[] park;
        private long rawFrom;

        @Override
        public void bind(RuleContext ctx) {
            host = ctx.col("host_id");
            at = ctx.col("at");
            park = smallPark(ctx);
            rawFrom = rawFrom(ctx);
        }

        @Override
        public boolean keep(Row row) {
            return in(park, row.asLong(host)) || row.asLong(at) >= rawFrom;
        }
    }
}
