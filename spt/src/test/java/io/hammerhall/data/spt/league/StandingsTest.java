package io.hammerhall.data.spt.league;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Таблица: очки 3/1/0 минус снятые; при равенстве — личные встречи, затем победы, разница, забитые. */
class StandingsTest {
    @Test
    void headToHeadFirst() {
        // 1 и 2 — по 4 очка; 2 выиграл личную встречу, хотя у 1 разница лучше
        List<Standings.Result> res = List.of(
                new Standings.Result(2, 1, 1, 0),
                new Standings.Result(1, 3, 5, 0),
                new Standings.Result(2, 3, 0, 0),
                new Standings.Result(3, 1, 0, 0));
        List<Standings.Row> rows = Standings.rank(Standings.rows(List.of(1, 2, 3), res, Map.of()), res);
        assertEquals(2, rows.get(0).club);
        assertEquals(1, rows.get(1).club);
        assertEquals(4, rows.get(0).points);
        assertEquals(4, rows.get(1).points);
    }

    @Test
    void deductionCounts() {
        List<Standings.Result> res = List.of(new Standings.Result(1, 2, 2, 0));
        List<Standings.Row> rows = Standings.rank(Standings.rows(List.of(1, 2), res, Map.of(1, 6)), res);
        assertEquals(2, rows.get(0).club, "у 1 сняли 6 очков: 3 − 6 = −3");
        assertEquals(-3, rows.get(1).points);
        assertEquals(6, rows.get(1).deducted);
    }
}
