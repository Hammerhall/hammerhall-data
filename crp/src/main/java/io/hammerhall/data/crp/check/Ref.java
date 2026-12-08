package io.hammerhall.data.crp.check;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Справочное для самопроверки — прочитано из таблиц выпуска (не из генератора): активы, пары, шкала комиссий, правила
 * по датам, пользователи, одобрения L2, индекс по точкам, комиссии вывода.
 */
final class Ref {
    static final ZoneId MSK = ZoneId.of("Europe/Moscow");

    final List<String> assetCodes = new ArrayList<>();
    final Map<String, Integer> asset = new HashMap<>();
    int[] scale;
    long[] listedAt, delistedAt;
    LocalDate[] liquidFrom;

    record Market(int id, int base, int quote, long tick, long lot, long min, int band, long open, long openedAt, long closedAt) {
        long quote(long price, long qty, long baseUnit) {
            return Math.multiplyExact(Math.multiplyExact(price / tick, qty / lot), Math.multiplyExact(tick, lot) / baseUnit);
        }
    }

    final Map<Integer, Market> markets = new HashMap<>();

    record Fee(LocalDate from, String tier, long minKop, int maker, int taker) {
    }

    final List<Fee> fees = new ArrayList<>();

    record Rule(LocalDate from, String audience, String kind, long value4) {
    }

    final List<Rule> rules = new ArrayList<>();

    // пользователи: индекс = id − 1
    String[] kind;
    long[] registered, testAt, blockedAt, l2At;
    LocalDate[] qualifiedFrom;
    int users;

    long start;
    int points;
    long[][] rub, usd;

    /** Комиссии вывода: актив → [момент, комиссия, минимум]. */
    final Map<Integer, List<long[]>> wfees = new HashMap<>();

    static LocalDate mskDate(long sec) {
        return LocalDateTime.ofEpochSecond(sec, 0, MSK.getRules().getOffset(java.time.Instant.ofEpochSecond(sec))).toLocalDate();
    }

    static long mskMidnight(LocalDate d) {
        return d.atStartOfDay(MSK).toEpochSecond();
    }

    long unit(int a) {
        long u = 1;
        for (int i = 0; i < scale[a]; i++) u *= 10;
        return u;
    }

    int point(long sec) {
        long k = Math.floorDiv(sec - start, 300);
        return (int) Math.max(0, Math.min(points - 1, k));
    }

    /** Сумма актива в копейках по индексу (у рубля — как есть), половина — вверх. */
    long kop(int a, long units, int k) {
        if (assetCodes.get(a).equals("RUB")) return units;
        return mulDivHalfUp(units, rub[a][k], unit(a) * 1_000_000L);
    }

    static long mulDivHalfUp(long a, long b, long d) {
        java.math.BigInteger[] qr = java.math.BigInteger.valueOf(a).multiply(java.math.BigInteger.valueOf(b))
                .divideAndRemainder(java.math.BigInteger.valueOf(d));
        long q = qr[0].longValueExact();
        return qr[1].shiftLeft(1).compareTo(java.math.BigInteger.valueOf(d)) >= 0 ? q + 1 : q;
    }

    /** Значение правила на дату (последнее не позже) или −1. */
    long rule(String audience, String kind, LocalDate d) {
        long v = -1;
        LocalDate best = null;
        for (Rule r : rules) {
            if (r.audience().equals(audience) && r.kind().equals(kind) && !r.from().isAfter(d) && (best == null || r.from().isAfter(best))) {
                best = r.from();
                v = r.value4();
            }
        }
        return v;
    }

    /** Первая дата, с которой правило имеет значение {@code v4}. */
    LocalDate ruleFrom(String audience, String kind, long v4) {
        LocalDate best = null;
        for (Rule r : rules) {
            if (r.audience().equals(audience) && r.kind().equals(kind) && r.value4() == v4 && (best == null || r.from().isBefore(best))) {
                best = r.from();
            }
        }
        return best;
    }

    long[] withdrawFee(int a, long sec) {
        long[] ans = null;
        for (long[] r : wfees.get(a)) if (r[0] <= sec) ans = r;
        return ans;
    }

    static Ref load(Path dir, long start, long now) throws IOException {
        Ref r = new Ref();
        r.start = start;
        try (Tsv t = new Tsv(dir, "assets")) {
            int code = t.col("code"), sc = t.col("scale"), la = t.col("listed_at"), da = t.col("delisted_at"), lf = t.col("liquid_from");
            List<int[]> tmp = new ArrayList<>();
            List<long[]> times = new ArrayList<>();
            List<LocalDate> liq = new ArrayList<>();
            while (t.next()) {
                r.asset.put(t.s(code), r.assetCodes.size());
                r.assetCodes.add(t.s(code));
                tmp.add(new int[]{(int) t.l(sc)});
                times.add(new long[]{t.l(la), t.lOr(da, Long.MAX_VALUE)});
                liq.add(t.nul(lf) ? null : LocalDate.parse(t.s(lf)));
            }
            int n = r.assetCodes.size();
            r.scale = new int[n];
            r.listedAt = new long[n];
            r.delistedAt = new long[n];
            r.liquidFrom = liq.toArray(new LocalDate[0]);
            for (int i = 0; i < n; i++) {
                r.scale[i] = tmp.get(i)[0];
                r.listedAt[i] = times.get(i)[0];
                r.delistedAt[i] = times.get(i)[1];
            }
        }
        try (Tsv t = new Tsv(dir, "markets")) {
            int id = t.col("id"), b = t.col("base"), q = t.col("quote"), tk = t.col("tick_size"), lt = t.col("lot_size"),
                    mn = t.col("min_notional"), bd = t.col("price_band_pct"), op = t.col("open_price"), oa = t.col("opened_at"),
                    ca = t.col("closed_at");
            while (t.next()) {
                int base = r.asset.get(t.s(b)), quote = r.asset.get(t.s(q));
                int qs = r.scale[quote], bs = r.scale[base];
                r.markets.put((int) t.l(id), new Market((int) t.l(id), base, quote, t.u(tk, qs, 0), t.u(lt, bs, 0), t.u(mn, qs, 0),
                        (int) (Tsv.units(t.s(bd), 2) / 100), t.u(op, qs, 0), t.l(oa), t.lOr(ca, Long.MAX_VALUE)));
            }
        }
        try (Tsv t = new Tsv(dir, "fee_schedule")) {
            int vf = t.col("valid_from"), tr = t.col("tier"), mv = t.col("min_volume_30d_rub"), mk = t.col("maker_pct"), tk = t.col("taker_pct");
            while (t.next()) {
                r.fees.add(new Fee(LocalDate.parse(t.s(vf)), t.s(tr), Tsv.units(t.s(mv), 2), (int) Tsv.units(t.s(mk), 4),
                        (int) Tsv.units(t.s(tk), 4)));
            }
        }
        try (Tsv t = new Tsv(dir, "limits")) {
            int vf = t.col("valid_from"), au = t.col("audience"), k = t.col("kind"), v = t.col("value");
            while (t.next()) r.rules.add(new Rule(LocalDate.parse(t.s(vf)), t.s(au), t.s(k), Tsv.units(t.s(v), 4)));
        }
        List<long[]> us = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        List<LocalDate> qf = new ArrayList<>();
        try (Tsv t = new Tsv(dir, "users")) {
            int id = t.col("id"), k = t.col("kind"), reg = t.col("registered_at"), ta = t.col("test_passed_at"),
                    q = t.col("qualified_from"), bl = t.col("blocked_at");
            while (t.next()) {
                if (t.l(id) != us.size() + 1) throw new IllegalStateException("users: id не подряд");
                us.add(new long[]{t.l(reg), t.lOr(ta, 0), t.lOr(bl, 0)});
                kinds.add(t.s(k));
                qf.add(t.nul(q) ? null : LocalDate.parse(t.s(q)));
            }
        }
        r.users = us.size();
        r.kind = kinds.toArray(new String[0]);
        r.registered = new long[r.users];
        r.testAt = new long[r.users];
        r.blockedAt = new long[r.users];
        r.l2At = new long[r.users];
        r.qualifiedFrom = qf.toArray(new LocalDate[0]);
        for (int i = 0; i < r.users; i++) {
            r.registered[i] = us.get(i)[0];
            r.testAt[i] = us.get(i)[1];
            r.blockedAt[i] = us.get(i)[2];
        }
        try (Tsv t = new Tsv(dir, "kyc_checks")) {
            int u = t.col("user_id"), lv = t.col("level"), res = t.col("result"), da = t.col("decided_at");
            while (t.next()) {
                if (t.s(lv).equals("l2") && t.s(res).equals("approved")) {
                    int i = (int) t.l(u) - 1;
                    long at = t.l(da);
                    if (r.l2At[i] == 0 || at < r.l2At[i]) r.l2At[i] = at;
                }
            }
        }
        r.points = (int) ((now - start) / 300);
        int n = r.assetCodes.size();
        r.rub = new long[n][r.points];
        r.usd = new long[n][r.points];
        try (Tsv t = new Tsv(dir, "index_prices")) {
            int at = t.col("at"), as = t.col("asset"), u = t.col("usd"), rb = t.col("rub");
            while (t.next()) {
                long sec = t.l(at);
                if ((sec - start) % 300 != 0) throw new IllegalStateException("индекс не на сетке 5 минут: " + sec);
                int k = (int) ((sec - start) / 300);
                int a = r.asset.get(t.s(as));
                r.usd[a][k] = Tsv.units(t.s(u), 8);
                r.rub[a][k] = Tsv.units(t.s(rb), 8);
            }
        }
        try (Tsv t = new Tsv(dir, "withdraw_fees")) {
            int as = t.col("asset"), vf = t.col("valid_from"), f = t.col("fee"), mn = t.col("min_amount");
            while (t.next()) {
                int a = r.asset.get(t.s(as));
                r.wfees.computeIfAbsent(a, k -> new ArrayList<>()).add(new long[]{t.l(vf), t.u(f, r.scale[a], 0), t.u(mn, r.scale[a], 0)});
            }
        }
        for (List<long[]> l : r.wfees.values()) l.sort((x, y) -> Long.compare(x[0], y[0]));
        return r;
    }
}
