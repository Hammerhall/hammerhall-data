package io.hammerhall.data.mov.player;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Правила плеера по одному: лестница, версии и раскатка, точки CDN, ход сессии, неудачная сессия. */
class PlayerRulesTest {
    static final long CUTOFF = Instant.parse("2027-09-01T00:00:00Z").toEpochMilli();

    @Test
    @DisplayName("Лестница: 13 ступеней, битрейт растёт по ступеням сессии; верхняя — по качеству, кодеку и HDR")
    void ladder() {
        assertEquals(13, Renditions.KBPS.length);
        assertEquals(4, Renditions.top(0, false, false));
        assertEquals(8, Renditions.top(2, false, false));
        assertEquals(10, Renditions.top(2, true, false));
        assertEquals(12, Renditions.top(3, true, true));
        for (int top = 0; top < 13; top++) {
            if (top >= 5 && top <= 8 && Renditions.HEVC[top]) continue;
            int[] l = Renditions.ladder(top);
            assertEquals(top, l[l.length - 1]);
            for (int i = 1; i < l.length; i++) assertTrue(Renditions.KBPS[l[i]] > Renditions.KBPS[l[i - 1]], "ступень " + top);
        }
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 9, 10, 11}, Renditions.ladder(11));
    }

    static Versions.V find(List<Versions.V> vs, int platform, String version) {
        for (Versions.V v : vs) if (v.platform() == platform && v.version().equals(version)) return v;
        throw new AssertionError("нет " + PlayerSchema.PLATFORMS[platform] + " " + version);
    }

    @Test
    @DisplayName("Версии: поезда раз в 3 недели; Android TV 7.4.0 — 09.08.2027, отозвана с 7.4.1 13.08; сайт 6.8.0 — сутки до 6.8.1")
    void versions() {
        List<Versions.V> vs = Versions.build(new RandomStreams(20261123L));
        for (int i = 1; i < vs.size(); i++) assertTrue(vs.get(i).released() >= vs.get(i - 1).released(), "по выпуску");
        Versions.V bad = find(vs, Versions.ANDROID_TV, "7.4.0"), fix = find(vs, Versions.ANDROID_TV, "7.4.1");
        assertEquals(Versions.msk(LocalDateTime.of(2027, 8, 9, 12, 0)), bad.released());
        assertEquals(Versions.msk(LocalDateTime.of(2027, 8, 13, 12, 0)), bad.withdrawn());
        assertEquals(bad.withdrawn(), fix.released());
        assertEquals(bad.released() + 3 * Versions.DAY, bad.rollout(), "раскатка 7.4.0 — трое суток");
        assertEquals(bad.released(), Installs.eligible(bad, 0.05), "первые 10 % — в день выпуска");
        assertEquals(bad.rollout(), Installs.eligible(bad, 1.0));
        Versions.V web = find(vs, Versions.WEB, "6.8.0"), web1 = find(vs, Versions.WEB, "6.8.1");
        assertEquals(24 * Versions.HOUR, web.withdrawn() - web.released());
        assertEquals(web.withdrawn(), web1.released());
        assertArrayEquals(new long[]{web.released(), web.withdrawn()}, Versions.webLicenseOutage());
        assertEquals(Versions.msk(LocalDateTime.of(2027, 2, 22, 13, 0)), web.released());
        // телефоны — каждый поезд, раз в 21 сутки
        Versions.V a1 = find(vs, Versions.ANDROID, "7.3.0"), a2 = find(vs, Versions.ANDROID, "7.4.0");
        assertEquals(21 * Versions.DAY, a2.released() - a1.released());
        long before = vs.stream().filter(v -> v.released() < CUTOFF).count();
        assertTrue(before >= 190 && before <= 240, "версий до «сейчас»: " + before);
        Set<String> names = new HashSet<>();
        for (Versions.V v : vs) assertTrue(names.add(v.platform() + " " + v.version()), "версия дважды: " + v);
        // те же версии при другом seed (кроме случайных заплаток) и при том же — те же
        assertEquals(vs, Versions.build(new RandomStreams(20261123L)));
    }

    @Test
    @DisplayName("Платформа устройства: по виду, ОС и модели")
    void platform() {
        assertEquals(Versions.WEB, Versions.platform("browser", "macos", false));
        assertEquals(Versions.IOS, Versions.platform("tablet", "ipados", false));
        assertEquals(Versions.ANDROID_TV, Versions.platform("set_top_box", "android_tv", false));
        assertEquals(Versions.BOX, Versions.platform("set_top_box", "android_tv", true));
        assertEquals(Versions.TVOS, Versions.platform("set_top_box", "tvos", false));
        assertEquals(Versions.TIZEN, Versions.platform("tv", "tizen", false));
    }

    @Test
    @DisplayName("Страны зрителей и их веса — те же, что у синтетики site")
    void countryWeightsMatchSite() throws ReflectiveOperationException {
        Class<?> rules = Class.forName("io.hammerhall.data.mov.site.SiteRules");
        Field c = rules.getDeclaredField("COUNTRIES"), w = rules.getDeclaredField("COUNTRY_WEIGHTS");
        c.setAccessible(true);
        w.setAccessible(true);
        assertArrayEquals((String[]) c.get(null), Geo.COUNTRIES);
        assertArrayEquals((double[]) w.get(null), Geo.COUNTRY_WEIGHTS);
    }

    /** Города кинотеатра с выдуманными координатами (по id) и аэропортами — у всех. */
    static Geo fakeGeo() {
        Geo probe = new Geo(Map.of(), Map.of());
        Map<Integer, double[]> c = new HashMap<>();
        Map<Integer, String> a = new HashMap<>();
        for (int i = 0; i < probe.size(); i++) {
            int id = probe.city[i];
            boolean rus = Geo.COUNTRIES[probe.country[i]].equals("RUS");
            c.put(id, new double[]{rus ? 45 + (id % 1500) / 100.0 : 30 + (id % 700) / 100.0, rus ? 30 + (id % 9000) / 100.0 : -20 + (id % 4000) / 100.0});
            a.put(id, "A" + (char) ('A' + i / 26 % 26) + (char) ('A' + i % 26));
        }
        return new Geo(c, a);
    }

    @Test
    @DisplayName("Точки CDN: 24 в России и 6 за рубежом, коды разные, четыре открываются в окне, одна закрыта; ближайшая — своей стороны")
    void edges() {
        Geo g = fakeGeo();
        Edges e = new Edges(g, new RandomStreams(20261123L));
        assertEquals(30, e.edges.size());
        assertEquals(24, e.edges.stream().filter(Edges.Edge::domestic).count());
        Set<String> codes = new HashSet<>();
        for (Edges.Edge x : e.edges) assertTrue(codes.add(x.code()), x.code());
        long w0 = Instant.parse("2025-10-01T00:00:00Z").toEpochMilli();
        assertEquals(4, e.edges.stream().filter(x -> x.opened() > w0).count());
        assertEquals(1, e.edges.stream().filter(x -> x.closed() != Long.MAX_VALUE).count());
        assertEquals(1, e.down, "лежит вторая в России");
        int foreign = -1, rus = -1;
        for (int i = 0; i < g.size(); i++) {
            if (Geo.COUNTRIES[g.country[i]].equals("RUS")) rus = i;
            else foreign = i;
        }
        long t = Instant.parse("2027-01-10T12:00:00Z").toEpochMilli();
        assertFalse(e.edges.get(e.nearest(foreign, t, false)).domestic());
        assertTrue(e.edges.get(e.nearest(rus, t, false)).domestic());
        assertTrue(e.isDown(1, e.downFrom) && !e.isDown(1, e.downTo) && !e.isDown(0, e.downFrom));
        // мимо лежащей — другая точка
        assertNotEquals(1, e.nearest(rus, e.downFrom, true));
    }

    static Timeline.In view(int watched, int runtimeMin, boolean completed) {
        Timeline.In in = new Timeline.In();
        in.t0 = Instant.parse("2026-05-05T18:00:00Z").toEpochMilli() + 123;
        in.deadline = in.t0 + 30 * 3_600_000L;
        in.cutoff = CUTOFF;
        in.watched = watched;
        in.runtimeMs = runtimeMin * 60_000;
        in.completed = completed;
        in.platform = Versions.ANDROID_TV;
        in.kind = Published.TV;
        in.network = 0;
        in.top = Renditions.top(2, true, false);
        in.bandwidth = 20_000;
        return in;
    }

    static void ordered(Timeline tl) {
        for (int i = 1; i < tl.ne; i++) assertTrue(tl.eT[i] >= tl.eT[i - 1], "события по времени");
        assertEquals(Timeline.REQUEST, tl.eKind[0]);
        assertEquals(Timeline.FIRST_FRAME, tl.eKind[1]);
    }

    @Test
    @DisplayName("Ход сессии: игра — минуты ± 30 с; досмотр — конец ≥ 90 %, недосмотр — < 90 %; пересмотр — перемотка к началу")
    void sessionRules() {
        RandomStreams.Stream s = new RandomStreams(1).stream("player.test");
        Timeline tl = new Timeline();
        for (int k = 0; k < 300; k++) {
            Rng r = s.at(k);
            boolean done = k % 2 == 0;
            int runtime = 20 + r.nextInt(150);
            int watched = done ? (int) Math.round(runtime * r.uniform(0.92, 1.0)) : Math.max(1, (int) Math.round(runtime * r.uniform(0.04, 0.84)));
            if (k % 10 == 4) watched = (int) Math.round(runtime * r.uniform(1.35, 2.35));
            Timeline.In in = view(watched, runtime, done || k % 10 == 4);
            in.free = k % 7 == 0;
            in.series = k % 5 == 0;
            in.network = k % 3;
            tl.play(in, s.at(k, 1));
            ordered(tl);
            assertTrue(tl.ended);
            assertTrue(Math.abs(tl.playMs - 60_000L * watched) <= 30_000, "игра " + tl.playMs + " при " + watched + " мин");
            assertEquals(in.completed, tl.endPos >= in.runtimeMs * 9L / 10, "конец " + tl.endPos + " из " + in.runtimeMs);
            assertTrue(tl.endPos <= in.runtimeMs);
            assertEquals(Renditions.top(2, true, false), tl.topRend, "верхняя ступень достигнута");
            assertTrue(tl.endMs < in.deadline);
            assertEquals(Timeline.END, tl.eKind[tl.ne - 1]);
        }
    }

    @Test
    @DisplayName("Тесный промежуток до следующей сессии: паузы и реклама урезаны, конец — до неё, игра — не меньше минут − 30 с")
    void tightDeadline() {
        Timeline tl = new Timeline();
        for (int k = 0; k < 50; k++) {
            Timeline.In in = view(90, 100, true);
            in.free = true;
            in.deadline = in.t0 + 90 * 60_000L + 60_000;
            tl.play(in, new RandomStreams(2).stream("player.test").at(k));
            assertTrue(tl.endMs <= in.deadline - 1000, "конец " + (tl.endMs - in.deadline));
            assertTrue(tl.playMs >= 90 * 60_000L - 30_000);
        }
    }

    @Test
    @DisplayName("Идущая на срез: без конца, отрезки — до среза, игра — минуты ± 30 с")
    void transit() {
        Timeline tl = new Timeline();
        for (int k = 0; k < 50; k++) {
            Timeline.In in = view(40, 100, false);
            in.transit = true;
            in.cutoff = in.t0 - 123 + 40 * 60_000L + 1000L * (k % 60);
            tl.play(in, new RandomStreams(3).stream("player.test").at(k));
            assertFalse(tl.ended);
            assertEquals(in.cutoff, tl.endMs);
            for (int i = 0; i < tl.ns; i++) assertTrue(tl.sTo[i] <= in.cutoff);
            assertTrue(Math.abs(tl.playMs - 40 * 60_000L) <= 30_000, "игра до среза " + tl.playMs);
            for (int i = 0; i < tl.ne; i++) assertNotEquals(Timeline.END, tl.eKind[i]);
        }
    }

    @Test
    @DisplayName("Неудачная сессия: запрос → ошибка старта → конец; уход — запрос → конец")
    void attempt() {
        Timeline tl = new Timeline();
        tl.attempt(1_000_000, 2_500, 30_000, Timeline.E_HTTP, CUTOFF);
        assertEquals(3, tl.ne);
        assertEquals(Timeline.ERROR, tl.eKind[1]);
        assertEquals(Timeline.R_ERROR, tl.endReason);
        assertEquals(1_002_500, tl.endMs);
        tl.attempt(1_000_000, 4_000, 0, (byte) -1, CUTOFF);
        assertEquals(2, tl.ne);
        assertEquals(Timeline.R_EXIT, tl.endReason);
        assertEquals(-1, tl.startupMs);
    }

    @Test
    @DisplayName("Прошивка приставки ставится ночью: 03:00–05:00 по Москве после попадания под раскатку")
    void boxAtNight() {
        RandomStreams.Stream s = new RandomStreams(4).stream("player.test");
        long e = Versions.msk(LocalDateTime.of(2026, 4, 2, 14, 30));
        for (int k = 0; k < 100; k++) {
            long t = e + Installs.delay(s.at(k), Versions.BOX, false, e, false);
            ZonedDateTime z = Instant.ofEpochMilli(t).atZone(Period.MOSCOW);
            assertTrue(t > e && z.getHour() >= 3 && z.getHour() < 5, z.toString());
        }
    }
}
