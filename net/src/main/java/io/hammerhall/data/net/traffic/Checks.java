package io.hammerhall.data.net.traffic;

import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.net.Clock;
import io.hammerhall.data.net.NetInputs;
import io.hammerhall.data.net.io.TsvIn;
import io.hammerhall.data.net.world.Addresses;
import io.hammerhall.data.net.world.Allowed;
import io.hammerhall.data.net.world.Catalog;
import io.hammerhall.data.net.world.Geo;
import io.hammerhall.data.net.world.World;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Самопроверки края — по записанному файлу {@code http_requests.tsv.gz}, как их сделал бы пользователь: каждое деловое
 * событие соседа у человека профиля — ровно одна итоговая строка с тем же моментом и номером (кроме дыры журнала);
 * ошибки 5xx, 429 и деловые записи — со сводкой сервиса за час (full — точно), чтения с весом — в допуске; адреса — в
 * разрешённых сетях и внутри префикса геобазы; входы «Драупнира» из-за рубежа — геобаза подтверждает страну.
 */
final class Checks {
    private Checks() {
    }

    static void traffic(GenContext ctx, CheckReport report) {
        try {
            run(ctx, report);
        } catch (IOException e) {
            report.fail("край: чтение http_requests", e.toString());
        }
    }

    private static void run(GenContext ctx, CheckReport report) throws IOException {
        World w = ctx.get(World.KEY);
        TrafficModule.Out out = ctx.get(TrafficModule.OUT);
        NetInputs.Loaded in = w.in;
        Clock clock = w.clock;
        boolean full = ctx.profile() == Profile.FULL;
        int routes = Catalog.ROUTES.size() + 1;
        int svcN = Catalog.SERVICES.size() + 1;
        Catalog.Route play = Catalog.route("POST api.svartalfheim.example/api/playback"),
                order = Catalog.route("POST api.kremen.example/api/orders"),
                pay = Catalog.route("POST api.kremen.example/api/orders/{id}/pay"),
                refund = Catalog.route("POST backoffice.kremen.example/internal/orders/{id}/refund"),
                cancel = Catalog.route("POST backoffice.kremen.example/internal/orders/{id}/cancel-payment"),
                login = Catalog.route("POST api.draupnir.example/api/auth/login");
        int[] gateway = new int[routes];
        for (Catalog.Route r : Catalog.ROUTES) {
            for (Catalog.Service s : Catalog.SERVICES) if (r.host().equals(s.host()) && s.id() != r.service()) gateway[r.id()] = s.id();
        }
        int edgeGw = Catalog.service("edge-gateway").id(), cdn = Catalog.service("cdn-edge").id(),
                edgeWaf = Catalog.service("edge-waf").id();
        int maxView = 0, maxOrder = 0;
        for (int i = 0; i < in.views; i++) maxView = Math.max(maxView, in.viewId[i]);
        for (int i = 0; i < in.orders; i++) maxOrder = Math.max(maxOrder, in.ordId[i]);
        long maxLogin = 0;
        for (int i = 0; i < in.logins; i++) maxLogin = Math.max(maxLogin, in.loginId[i]);
        byte[] viewRows = new byte[maxView + 1], orderRows = new byte[maxOrder + 1], loginRows = new byte[(int) maxLogin + 1];
        int[] viewAt = new int[maxView + 1], orderAt = new int[maxOrder + 1];
        int[] loginAt = new int[(int) maxLogin + 1];
        short[] loginStatus = new short[(int) maxLogin + 1];
        long[][] payKeys = {new long[1 << 16]};
        int[] nPay = {0};
        int[] loginPos = new int[(int) maxLogin + 1];
        for (int i = 0; i < in.logins; i++) loginPos[(int) in.loginId[i]] = i;
        int[] monthOfHour = new int[clock.hours + 1];
        for (int hr = 0; hr <= clock.hours; hr++) monthOfHour[hr] = month(clock, clock.hourStart(hr));
        // часовые счётчики строк: 5xx, 429, деловые записи (вес) и все (вес) — по сервисам
        int hours = clock.hours + 1;
        long[][] h5 = new long[svcN][hours], h429 = new long[svcN][hours], hWrites = new long[svcN][hours];
        int months = 26;
        long[][] mAll = new long[svcN][months];
        List<String> addrBad = new ArrayList<>(), geoBad = new ArrayList<>(), order1 = new ArrayList<>();
        long[] counters = new long[8];
        long[][] v6 = new long[5][2];
        List<String> brands = new ArrayList<>();
        Geo geo = new Geo(w.addresses.subnets);
        long[] lastId = {0};
        java.nio.file.Path file = ctx.config().out().resolve("http_requests.tsv.gz");
        TsvIn.read(file, h -> {
            int cId = h.col("id"), cAt = h.col("at"), cRecv = h.col("received_at"), cSite = h.col("site_id"),
                    cRoute = h.col("route_id"), cRef = h.col("ref"), cStatus = h.col("status"), cIp = h.col("client_ip"),
                    cWaf = h.col("waf"), cRate = h.col("sample_rate"), cUa = h.col("user_agent");
            return row -> {
                long id = row.getLong(cId);
                if (id <= lastId[0]) order1.add("id " + id);
                lastId[0] = id;
                long at = row.getLong(cAt);
                int route = row.getInt(cRoute), status = row.getInt(cStatus), site = row.getInt(cSite);
                int rate = row.getInt(cRate);
                boolean pass = row.get(cWaf).equals("pass");
                if (row.getLong(cRecv) < at) counters[0]++;
                if (at >= clock.now || row.getLong(cRecv) >= clock.now) counters[3]++;
                String ip = row.get(cIp);
                if (!ip.startsWith("10.")) {
                    int half = (int) ((at - clock.from) / (182L * 86_400));
                    if (half < v6.length) {
                        v6[half][1] += rate;
                        if (ip.indexOf(':') >= 0) v6[half][0] += rate;
                    }
                }
                if ((id & 63) == 0) {
                    String b = io.hammerhall.data.net.world.Brands.find(row.get(cUa));
                    if (b != null) brands.add(b);
                }
                if (!Allowed.text(ip)) addrBad.add(ip);
                else if (!ip.startsWith("10.") && (id % 7 == 0)) {
                    Addresses.Subnet s = geo.find(ip, at);
                    counters[1]++;
                    if (s == null) addrBad.add(ip + " вне префиксов геобазы");
                }
                Catalog.Route r = Catalog.ROUTES.get(route - 1);
                int hr = clock.hour(at);
                int mo = monthOfHour[Math.min(hr, clock.hours)];
                int edge = w.site(site).dc() ? edgeGw : cdn;
                int[] svcs = {pass ? r.service() : 0, pass ? gateway[route] : 0, edge, edgeWaf};
                for (int s : svcs) {
                    if (s == 0) continue;
                    mAll[s][mo] += rate;
                    if (s == edgeWaf) continue;
                    // вход ЦОДа и точка видят и ответы защиты; сервис и шлюз — только пропущенное
                    if ((pass || s == edge) && status >= 500) h5[s][hr]++;
                    if ((pass || s == edge) && status == 429) h429[s][hr]++;
                    if (pass && !r.sampled()) hWrites[s][hr] += rate;
                }
                if (!pass || row.isNull(cRef)) return;
                long ref = row.getLong(cRef);
                if (route == play.id() && status == 200) {
                    viewRows[(int) ref]++;
                    viewAt[(int) ref] = (int) at;
                } else if (route == order.id() && status == 201) {
                    orderRows[(int) ref]++;
                    orderAt[(int) ref] = (int) at;
                } else if ((route == pay.id() && (status == 200 || status == 402)) || route == refund.id() || route == cancel.id()) {
                    int kind = route == pay.id() ? (status == 402 ? 1 : 0) : route == refund.id() ? 2 : 3;
                    if (nPay[0] == payKeys[0].length) payKeys[0] = growKeys(payKeys[0]);
                    payKeys[0][nPay[0]++] = (ref << 32) | ((at - clock.from) << 2) | kind;
                } else if (route == login.id() && status != 429 && status < 500) {
                    loginRows[(int) ref]++;
                    loginAt[(int) ref] = (int) at;
                    loginStatus[(int) ref] = (short) status;
                    String country = in.countries.get(in.loginCountry[loginPos[(int) ref]]);
                    if (!country.equals("RUS") && !ip.startsWith("10.")) {
                        counters[2]++;
                        Addresses.Subnet s = geo.find(ip, at);
                        if ((s == null || !s.country().equals(country)) && !ctx.planted().has("brute.passed_login", ref)
                                && !(s != null && ctx.planted().has("geo.stale", s.id()))) {
                            geoBad.add("вход " + ref + " из " + country + ", геобаза — " + (s == null ? "нет" : s.country()));
                        }
                    }
                }
            };
        });
        report.expectNone("http_requests: id по возрастанию, received_at ≥ at", order1.size() + counters[0], order1,
                "строк прочитано");
        report.expect("http_requests: ничего после «сейчас» (момент и приход)", counters[3] == 0, counters[3] + " строк");
        report.expectNone("клиенты запросов — без названий настоящих продуктов", brands, "выборка строк");
        StringBuilder sv = new StringBuilder();
        boolean grows = true;
        double prev = -1;
        for (long[] x : v6) {
            if (x[1] == 0) continue;
            double share = 100.0 * x[0] / x[1];
            sv.append(String.format(Locale.ROOT, "%.1f %% ", share));
            if (prev >= 0 && share < prev - 0.5) grows = false;
            prev = share;
        }
        report.expect("узор: доля IPv6 у адресов клиентов растёт по полугодиям", grows, sv.toString().trim());
        report.expectNone("адреса клиентов: только разрешённые сети; адрес — внутри префикса геобазы", addrBad,
                "проверено по геобазе " + counters[1]);
        report.expectNone("входы «Драупнира» из-за рубежа: геобаза подтверждает страну (кроме заложенного)", geoBad,
                "входов из-за рубежа " + counters[2]);
        long[] pk = Arrays.copyOf(payKeys[0], nPay[0]);
        Arrays.sort(pk);
        // каждое событие соседа у человека профиля — ровно одна итоговая строка (тот же момент и номер)
        List<String> miss = new ArrayList<>();
        long hole = 0;
        int nv = 0, no = 0, np = 0, nl = 0;
        for (int i = 0; i < in.views; i++) {
            if (in.viewStart[i] >= clock.now || !w.person(World.MOVIE | in.viewUser[i])) continue;
            nv++;
            int id = in.viewId[i];
            if (out.holeRefs().contains(100_000_000_000L + id)) {
                hole++;
                if (viewRows[id] != 0) miss.add("просмотр " + id + " в дыре журнала, а строка есть");
                continue;
            }
            if (viewRows[id] != 1 || viewAt[id] != in.viewStart[i]) miss.add("просмотр " + id + ": строк " + viewRows[id]);
        }
        for (int i = 0; i < in.orders; i++) {
            if (!w.person(World.STORE | in.ordCustomer[i])) continue;
            no++;
            int id = in.ordId[i];
            if (out.holeRefs().contains(2 * 100_000_000_000L + id)) {
                hole++;
                continue;
            }
            if (orderRows[id] != 1 || orderAt[id] != in.ordAt[i]) miss.add("заказ " + id + ": строк " + orderRows[id]);
        }
        int[] orderIdx = new int[maxOrder + 1];
        Arrays.fill(orderIdx, -1);
        for (int i = 0; i < in.orders; i++) orderIdx[in.ordId[i]] = i;
        for (int k = 0; k < in.payments; k++) {
            int oi = in.payOrder[k] < orderIdx.length ? orderIdx[in.payOrder[k]] : -1;
            if (oi < 0 || !w.person(World.STORE | in.ordCustomer[oi])) continue;
            String st = NetInputs.PAY_STATUSES[in.payStatus[k]], m = NetInputs.PAY_METHODS[in.payMethod[k]];
            int kind;
            if (in.payRefund[k]) kind = 2;
            else if (st.equals("cancelled")) kind = 3;
            else if (m.equals("cash_on_delivery")) continue;
            else kind = st.equals("failed") ? 1 : 0;
            np++;
            long key = ((long) in.payOrder[k] << 32) | ((in.payAt[k] - clock.from) << 2) | kind;
            int c = count(pk, key);
            long hk = (kind <= 1 ? 3 : 4) * 100_000_000_000L + in.payOrder[k];
            if (c == 0 && out.holeRefs().contains(hk)) {
                hole++;
                continue;
            }
            if (c != 1 && !dupSecond(in, k)) miss.add("платёж " + in.payId[k] + " (" + st + "): строк " + c);
        }
        for (int i = 0; i < in.logins; i++) {
            if (!w.person(World.BANK | in.loginClient[i])) continue;
            nl++;
            int id = (int) in.loginId[i];
            if (out.holeRefs().contains(5 * 100_000_000_000L + id)) {
                hole++;
                continue;
            }
            int want = in.loginResult[i] == 0 ? 200 : in.loginResult[i] == 1 ? 401 : 423;
            if (loginRows[id] != 1 || loginAt[id] != in.loginAt[i] || loginStatus[id] != want) miss.add("вход " + id + ": строк " + loginRows[id]);
        }
        report.expectNone("просмотр, заказ, оплата и возврат, вход у человека профиля — ровно одна итоговая строка (кроме дыры журнала)",
                miss.size(), miss, String.format(Locale.ROOT, "просмотров %d, заказов %d, оплат %d, входов %d; в дыре журнала %d",
                        nv, no, np, nl, hole));
        // сводки: 5xx, 429 и деловые записи по часам — точно в full; в прочих — вес строк против сводки за месяц
        long[][][] hourAgg = out.hour();
        List<String> exact = new ArrayList<>();
        List<String> tol = new ArrayList<>();
        int checked = 0;
        long holeFrom = clock.hour(ctx.get(io.hammerhall.data.net.change.Plan.KEY).logHoleFrom),
                holeTo = clock.hour(ctx.get(io.hammerhall.data.net.change.Plan.KEY).logHoleTo);
        for (Catalog.Service s : Catalog.SERVICES) {
            int i = s.id();
            if (i == cdn) continue;
            for (int hr = 0; hr < clock.hours; hr++) {
                if (hr >= holeFrom && hr <= holeTo) continue;
                if (full) {
                    checked++;
                    if (h5[i][hr] != hourAgg[ServiceAgg.F_5XX][i][hr] && !derived(i)) exact.add(s.code() + " час " + hr + ": 5xx строк "
                            + h5[i][hr] + ", в сводке " + hourAgg[ServiceAgg.F_5XX][i][hr]);
                    if (h429[i][hr] != hourAgg[ServiceAgg.F_THR][i][hr] && !derived(i) && i != Catalog.service("edge-waf").id()) {
                        exact.add(s.code() + " час " + hr + ": 429 строк " + h429[i][hr] + ", в сводке " + hourAgg[ServiceAgg.F_THR][i][hr]);
                    }
                    if (hWrites[i][hr] != hourAgg[ServiceAgg.F_WRITES][i][hr] && !derived(i)) exact.add(s.code() + " час " + hr
                            + ": деловых записей " + hWrites[i][hr] + ", в сводке " + hourAgg[ServiceAgg.F_WRITES][i][hr]);
                }
            }
        }
        if (full) report.expectNone("сводка сервиса за час — точно: 5xx, 429 и деловые записи против строк", exact,
                checked + " сервисо-часов");
        double limit = full ? 0.06 : ctx.profile() == Profile.MEDIUM ? 0.15 : 0.40;
        long minReq = full ? 200_000 : ctx.profile() == Profile.MEDIUM ? 2_000_000 : 20_000_000;
        int checkedM = 0;
        double worst = 0;
        for (Catalog.Service s : Catalog.SERVICES) {
            int i = s.id();
            if (derived(i) || i == cdn) continue;
            for (int mo = 0; mo < months; mo++) {
                long req = 0;
                for (int hr = 0; hr < clock.hours; hr++) if (monthOfHour[hr] == mo) req += hourAgg[ServiceAgg.F_REQ][i][hr];
                if (req < minReq) continue;
                checkedM++;
                double dev = Math.abs(mAll[i][mo] - req) / (double) req;
                worst = Math.max(worst, dev);
                if (dev > limit) tol.add(String.format(Locale.ROOT, "%s месяц %d: вес строк %d, в сводке %d (%.1f %%)", s.code(), mo,
                        mAll[i][mo], req, 100 * dev));
            }
        }
        report.expectNone(String.format(Locale.ROOT, "строки с весом sample_rate против сводки сервиса за месяц — в допуске ±%.0f %%",
                100 * limit), tol, String.format(Locale.ROOT, "%d сервисо-месяцев, худшее %.1f %%", checkedM, 100 * worst));
    }

    /** Сервисы без маршрутов на краю — их сводка из внутреннего трафика, строк нет. */
    static boolean derived(int svc) {
        Catalog.Service s = Catalog.SERVICES.get(svc - 1);
        if (s.code().equals("edge-gateway") || s.code().equals("edge-waf") || s.code().equals("cdn-edge")) return false;
        for (Catalog.Route r : Catalog.ROUTES) {
            if (r.kind().equals("internal") || r.kind().equals("probe")) continue;
            if (r.service() == svc || r.host().equals(s.host())) return false;
        }
        return true;
    }

    /** Два платежа одного заказа одного вида в одну секунду — бывают у соседа; строк тогда две. */
    private static boolean dupSecond(NetInputs.Loaded in, int k) {
        for (int d = -3; d <= 3; d++) {
            int j = k + d;
            if (d == 0 || j < 0 || j >= in.payments) continue;
            if (in.payOrder[j] == in.payOrder[k] && in.payAt[j] == in.payAt[k]) return true;
        }
        return false;
    }

    static int month(Clock clock, long t) {
        java.time.LocalDate d = Clock.mskDate(Math.max(clock.from, t));
        java.time.LocalDate f = clock.period.from();
        return Math.min(25, (d.getYear() - f.getYear()) * 12 + d.getMonthValue() - f.getMonthValue());
    }

    private static int count(long[] a, long key) {
        int i = Arrays.binarySearch(a, key);
        if (i < 0) return 0;
        int lo = i, hi = i;
        while (lo > 0 && a[lo - 1] == key) lo--;
        while (hi < a.length - 1 && a[hi + 1] == key) hi++;
        return hi - lo + 1;
    }

    private static long[] growKeys(long[] a) {
        return Arrays.copyOf(a, a.length * 2);
    }

}
