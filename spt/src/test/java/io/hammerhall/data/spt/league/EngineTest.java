package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.spt.people.Names;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Модель матча: xG учебной модели, счёт = голы в событиях, минуты, замены, детерминизм. */
class EngineTest {
    static int ids = 1;

    static League.Player player(String pos, double rating) {
        League.Player p = new League.Player();
        p.id = ids++;
        p.pos = pos;
        p.country = "RUS";
        p.foot = "right";
        p.rating = rating;
        p.birth = LocalDate.of(1998, 1, 1);
        p.name = new Names.Name("Иван", "Петров", "Ivan", "Petrov");
        p.shirt = p.id;
        return p;
    }

    static Engine.Team team(double power) {
        Engine.Team t = new Engine.Team();
        String[] pos = {"GK", "DF", "DF", "DF", "DF", "MF", "MF", "MF", "FW", "FW", "FW"};
        for (String p : pos) {
            t.starters.add(player(p, 70));
            t.startPos.add(p);
        }
        t.bench.add(player("GK", 65));
        for (String p : new String[]{"DF", "DF", "MF", "MF", "MF", "FW", "FW", "FW"}) t.bench.add(player(p, 66));
        t.captain = t.starters.get(5);
        t.power = power;
        t.foreignLimit = 7;
        return t;
    }

    static Engine.Spec spec(boolean knockout) {
        Engine.Spec s = new Engine.Spec();
        s.kickoffMs = 1_780_000_000_000L;
        s.home = team(0.25);
        s.away = team(0);
        s.knockout = knockout;
        return s;
    }

    @Test
    void xgModel() {
        assertEquals(0.79, Engine.xg(11, 36.5, 0, 3));
        assertTrue(Engine.xg(6, 60, 0, 0) > Engine.xg(16, 25, 0, 0));
        assertTrue(Engine.xg(16, 25, 0, 0) > Engine.xg(25, 15, 0, 0));
        assertTrue(Engine.xg(10, 40, 2, 0) < Engine.xg(10, 40, 0, 0), "головой — меньше");
        assertEquals(11.0, Engine.distance(94, 34), 1e-9);
        assertTrue(Engine.angle(94, 34) > 30 && Engine.angle(94, 34) < 40);
    }

    @Test
    void scoreMinutesSubs() {
        for (int seed = 1; seed <= 30; seed++) {
            Engine.Spec s = spec(seed % 3 == 0);
            Engine.Result r = Engine.play(s, new Rng(seed));
            int[] g = new int[2];
            int[] subs = new int[2];
            Set<Long>[] windows = new Set[]{new HashSet<Long>(), new HashSet<Long>()};
            for (int i = 0; i < r.n; i++) {
                if (r.kind[i] == Engine.GOAL) g[r.team[i]]++;
                if (r.kind[i] == Engine.OWN_GOAL) g[1 - r.team[i]]++;
                if (r.kind[i] == Engine.SUB) {
                    subs[r.team[i]]++;
                    if (r.periodMs[i] > 0) windows[r.team[i]].add(((long) r.period[i] << 32) | r.periodMs[i]);
                }
            }
            assertEquals(r.hg, g[0], "голы хозяев по событиям");
            assertEquals(r.ag, g[1], "голы гостей по событиям");
            int dur = r.extraTime ? 120 : 90;
            for (int t = 0; t < 2; t++) {
                assertTrue(subs[t] <= (r.extraTime ? 6 : 5), "замен " + subs[t]);
                assertTrue(windows[t].size() <= (r.extraTime ? 4 : 3), "окон " + windows[t].size());
                int sum = 0, lost = 0;
                for (Engine.Line l : r.lines) {
                    if (l.team != t || l.onMin < 0) continue;
                    sum += l.minutes;
                    if (l.red) lost += dur - l.offMin;
                }
                assertEquals(11 * dur - lost, sum, "Σ минут команды");
            }
            if (s.knockout && r.hg == r.ag) assertTrue(r.hPens >= 0 && r.hPens != r.aPens, "кубок: победитель по пенальти");
        }
    }

    @Test
    void deterministic() {
        Engine.Result a = Engine.play(spec(false), new Rng(42)), b = Engine.play(spec(false), new Rng(42));
        assertEquals(a.n, b.n);
        assertEquals(a.hg, b.hg);
        assertEquals(a.ag, b.ag);
        assertEquals(a.received[a.n - 1], b.received[b.n - 1]);
    }
}
