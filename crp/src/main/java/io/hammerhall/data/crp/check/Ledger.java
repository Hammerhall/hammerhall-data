package io.hammerhall.data.crp.check;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

/**
 * Проводки и резервы на конец суток: {@code balance_after} — нарастающая сумма по пользователю и активу (по id), не
 * меньше нуля; остаток по проводкам = остатку повтора; обязательства в {@code reserves_daily} = Σ остатков повтора;
 * средства площадки ≥ обязательств по активу и дню. Поправки ({@code correction}, заложенное) — к остаткам повтора.
 */
final class Ledger implements Closeable {
    private final Replay r;
    private final Ref ref;
    private final Violations v;
    private final Tsv t, res;
    private final int cU, cA, cAt, cAmt, cBal, cKind, cDep;
    private final int rDay, rAsset, rLiab, rDw, rHot, rCold, rTr;
    private final long[] running;
    private boolean has, hasRes;
    private final int na;
    long rows;

    Ledger(Replay r, Path dir) throws IOException {
        this.r = r;
        this.ref = r.ref();
        this.v = r.violations();
        na = ref.assetCodes.size();
        running = new long[ref.users * na];
        t = new Tsv(dir, "ledger_entries");
        cU = t.col("user_id");
        cA = t.col("asset");
        cAt = t.col("at");
        cAmt = t.col("amount");
        cBal = t.col("balance_after");
        cKind = t.col("kind");
        cDep = t.col("deposit_id");
        has = t.next();
        res = new Tsv(dir, "reserves_daily");
        rDay = res.col("day");
        rAsset = res.col("asset");
        rLiab = res.col("liabilities");
        rDw = res.col("deposit_wallets");
        rHot = res.col("hot");
        rCold = res.col("cold");
        rTr = res.col("in_transit");
        hasRes = res.next();
    }

    /** Конец суток {@code d}: проводки с моментом раньше {@code endSec}. */
    void dayEnd(LocalDate d, long endSec) throws IOException {
        Set<Integer> touched = new HashSet<>();
        long prevAt = Long.MIN_VALUE;
        while (has && t.l(cAt) < endSec) {
            int u = (int) t.l(cU) - 1;
            int a = ref.asset.get(t.s(cA));
            int sc = ref.scale[a];
            long amt = t.u(cAmt, sc, 0), bal = t.u(cBal, sc, 0);
            int i = u * na + a;
            running[i] += amt;
            if (running[i] != bal) v.add("проводки: остаток после ≠ нарастающей сумме", "пользователь " + (u + 1));
            if (bal < 0) v.add("проводки: остаток меньше нуля", "пользователь " + (u + 1));
            long at = t.l(cAt);
            if (at < prevAt) v.add("проводки: момент меньше предыдущей (id не по моменту)", "пользователь " + (u + 1));
            prevAt = at;
            if (t.s(cKind).equals("correction")) {
                long dep = t.lOr(cDep, -1);
                if (!r.planted().has("reorg_double_credit", dep)) v.add("поправка вне заложенного", "депозит " + dep);
                r.change(u, a, amt, "поправка");
            }
            touched.add(i);
            rows++;
            has = t.next();
        }
        Set<Integer> all = r.takeDirty();
        all.addAll(touched);
        for (int i : all) {
            if (running[i] != r.total(i / na, i % na)) {
                v.add("остаток по проводкам ≠ остатку повтора на конец суток", "пользователь " + (i / na + 1) + " "
                        + ref.assetCodes.get(i % na) + " " + d);
            }
        }
        // резервы дня
        while (hasRes && LocalDate.parse(res.s(rDay)).isBefore(d)) {
            v.add("резервы: лишняя строка", res.s(rDay));
            hasRes = res.next();
        }
        while (hasRes && LocalDate.parse(res.s(rDay)).equals(d)) {
            int a = ref.asset.get(res.s(rAsset));
            int sc = ref.scale[a];
            long liab = res.u(rLiab, sc, 0);
            long have = res.u(rDw, sc, 0) + res.u(rHot, sc, 0) + res.u(rCold, sc, 0) + res.u(rTr, sc, 0);
            if (liab != r.liabilities(a)) v.add("резервы: обязательства ≠ Σ остатков повтора", d + " " + res.s(rAsset));
            if (have < liab) v.add("резервы меньше обязательств", d + " " + res.s(rAsset));
            hasRes = res.next();
        }
    }

    void finish() {
        if (has) v.add("проводки после «сейчас»", "");
        if (hasRes) v.add("резервы после «сейчас»", "");
    }

    @Override
    public void close() throws IOException {
        t.close();
        res.close();
    }
}
