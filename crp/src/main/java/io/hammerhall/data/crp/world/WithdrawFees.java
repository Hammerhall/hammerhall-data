package io.hammerhall.data.crp.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static io.hammerhall.data.crp.world.Defs.ASSETS;
import static io.hammerhall.data.crp.world.Defs.RUB;

/**
 * Комиссии вывода по активу с момента (полночь по Москве): обычная — меняется по понедельникам; в дни загрузки сети —
 * ×5 ({@code congested}), и транзакции ждут блока дольше. Загрузка — по сети: чаще в шторм.
 */
public final class WithdrawFees {
    public record Row(int asset, long from, long fee, long min, boolean congested) {
    }

    private final List<Row> rows;
    private final List<List<Row>> byAsset = new ArrayList<>();
    /** Загружена ли сеть в день (индекс дня от начала окна): 0 — bitcoin, 1 — ethereum. */
    private final boolean[][] congestedDay;
    private final LocalDate first;

    private WithdrawFees(List<Row> rows, boolean[][] congestedDay, LocalDate first) {
        this.rows = rows;
        this.congestedDay = congestedDay;
        this.first = first;
        for (int a = 0; a < ASSETS; a++) byAsset.add(new ArrayList<>());
        for (Row r : rows) byAsset.get(r.asset()).add(r);
    }

    public List<Row> rows() {
        return rows;
    }

    /** Строка, действующая в момент {@code t}. */
    public Row at(int asset, long t) {
        List<Row> l = byAsset.get(asset);
        int lo = 0, hi = l.size() - 1, ans = 0;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (l.get(mid).from() <= t) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return l.get(ans);
    }

    public boolean congested(String chain, long t) {
        int i = (int) (Defs.mskDate(t).toEpochDay() - first.toEpochDay());
        boolean[] d = congestedDay[chain.equals("bitcoin") ? 0 : 1];
        return i >= 0 && i < d.length && d[i];
    }

    public static WithdrawFees build(RandomStreams rs, byte[] regime, long start, long now) {
        LocalDate first = Defs.mskDate(start);
        LocalDate last = Defs.mskDate(now - 1);
        int days = (int) (last.toEpochDay() - first.toEpochDay()) + 1;
        boolean[][] cong = new boolean[2][days];
        for (int c = 0; c < 2; c++) {
            Rng r = rs.stream("world.congestion").at(c);
            int left = 0;
            for (int d = 0; d < days; d++) {
                int reg = regime[Math.min(regime.length - 1, d)];
                if (left == 0 && r.chance(reg == 2 ? 0.08 : 0.006)) left = 1 + r.nextInt(3);
                if (left > 0) {
                    cong[c][d] = true;
                    left--;
                }
            }
        }
        List<Row> rows = new ArrayList<>();
        for (Defs.Asset a : Defs.ASSET_LIST) {
            if (a.idx() == RUB) continue;
            long base = Defs.baseWithdrawFee(a.idx());
            int ch = a.chain().equals("bitcoin") ? 0 : 1;
            long cur = -1;
            boolean curCong = false;
            long weekly = base;
            for (int d = 0; d < days; d++) {
                LocalDate day = first.plusDays(d);
                if (d == 0 || day.getDayOfWeek() == DayOfWeek.MONDAY) {
                    Rng r = rs.stream("world.withdraw_fee").at(a.idx(), day.toEpochDay());
                    double f = StrictMath.exp(0.2 * r.gaussian());
                    long step = Math.max(1, base / 20);
                    weekly = Math.max(step, Math.round(base * f / step) * step);
                }
                boolean cg = cong[ch][d];
                long fee = cg ? weekly * 5 : weekly;
                if (fee != cur || cg != curCong) {
                    long from = d == 0 ? Math.max(start, a.listedAt()) : Defs.mskMidnight(day);
                    if (d == 0 && from > start) from = start;
                    rows.add(new Row(a.idx(), from, fee, fee * 2, cg));
                    cur = fee;
                    curCong = cg;
                }
            }
        }
        rows.sort((x, y) -> x.from() != y.from() ? Long.compare(x.from(), y.from()) : Integer.compare(x.asset(), y.asset()));
        return new WithdrawFees(rows, cong, first);
    }
}
