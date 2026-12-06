package io.hammerhall.data.spt.league;

import io.hammerhall.data.spt.league.League.Match;

import java.util.Locale;

/** Сводка модели матча для журнала сборки и калибровки: голы, исходы, удары, xG, события, карточки. */
public final class Calibration {
    private Calibration() {
    }

    public static String summary(League L) {
        int n = 0, h = 0, d = 0, a = 0, goals = 0, goalsHt = 0, shots = 0, events = 0, yellows = 0, reds = 0, pens = 0;
        double xg = 0;
        for (Match m : L.matches) {
            if (m.play == null || !m.season().league()) continue;
            Engine.Result r = m.play;
            n++;
            if (r.hg > r.ag) h++;
            else if (r.hg == r.ag) d++;
            else a++;
            goals += r.hg + r.ag;
            goalsHt += r.hgHt + r.agHt;
            shots += r.shots.size();
            events += r.n;
            xg += r.xgHome + r.xgAway;
            for (int[] s : r.shots) if (s[2] == 3) pens++;
            for (int i = 0; i < r.n; i++) {
                if (r.kind[i] == Engine.YELLOW) yellows++;
                if (r.kind[i] == Engine.RED || r.kind[i] == Engine.SECOND_YELLOW) reds++;
            }
        }
        if (n == 0) return "матчей дивизионов нет";
        return String.format(Locale.ROOT, "матчей дивизионов %d: голов %.2f (в первом тайме %.0f %%), xG %.2f, ударов %.1f, "
                        + "пенальти %.2f, событий %.0f, жёлтых %.2f, удалений %.2f; хозяева %.1f %%, ничьи %.1f %%, гости %.1f %%",
                n, (double) goals / n, 100.0 * goalsHt / StrictMath.max(1, goals), xg / n, (double) shots / n, (double) pens / n,
                (double) events / n, (double) yellows / n, (double) reds / n, 100.0 * h / n, 100.0 * d / n, 100.0 * a / n);
    }
}
