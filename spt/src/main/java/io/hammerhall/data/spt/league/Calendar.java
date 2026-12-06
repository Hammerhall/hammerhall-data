package io.hammerhall.data.spt.league;

import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.time.Period;
import io.hammerhall.data.spt.league.League.Club;
import io.hammerhall.data.spt.league.League.Match;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Календарь: даты сезона (старт, зимняя пауза, окна сборных, недели кубка, финал, стыки, окна регистрации), окна туров
 * (пятница — понедельник, при нехватке — среди недели), круговое расписание по методу Бергера, выбор дня и времени
 * матча: между матчами клуба — не меньше двух суток по датам, на стадионе — один матч в день, начало — с 13:00 до
 * 20:45 по Москве и в разумное местное время.
 */
public final class Calendar {
    public static final ZoneId MOSCOW = Period.MOSCOW;

    /** Даты сезона, начинающегося в году {@code y}. */
    public static final class Dates {
        public final int y;
        public final LocalDate prep, regStart, summerFrom, summerTo, winterFrom, winterTo, asgardFirst, midgardFirst,
                leagueEnd, supercup, cupFinal, playoff1, playoff2, seasonEnd, nextPrep;
        public final LocalDate[] winterBreak;
        public final List<LocalDate[]> fifa = new ArrayList<>();
        /** Недели кубка: вторник стадии (prelim, r32, r16, qf, sf). */
        public final LocalDate[] cupWeeks;

        Dates(int y) {
            this.y = y;
            prep = LocalDate.of(y, 6, 10);
            regStart = LocalDate.of(y, 6, 15);
            summerFrom = regStart;
            summerTo = regStart.plusWeeks(12).minusDays(1);
            winterFrom = LocalDate.of(y + 1, 1, 26);
            winterTo = winterFrom.plusWeeks(4).minusDays(1);
            asgardFirst = switch (y) {
                case 2025 -> LocalDate.of(2025, 7, 18);
                case 2026 -> LocalDate.of(2026, 7, 24);
                default -> LocalDate.of(y, 7, 16);
            };
            midgardFirst = asgardFirst.minusWeeks(1);
            supercup = asgardFirst.minusDays(6);
            LocalDate may24 = LocalDate.of(y + 1, 5, 24);
            leagueEnd = may24.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY));
            cupFinal = leagueEnd.plusDays(6);
            playoff1 = cupFinal.plusDays(4);
            playoff2 = cupFinal.plusDays(8);
            seasonEnd = playoff2.plusDays(1);
            nextPrep = LocalDate.of(y + 1, 6, 10);
            winterBreak = new LocalDate[]{LocalDate.of(y, 12, 1).with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY)).plusDays(7),
                    LocalDate.of(y + 1, 2, 26)};
            LocalDate sep = LocalDate.of(y, 9, 1).with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY));
            LocalDate oct = LocalDate.of(y, 10, 1).with(TemporalAdjusters.firstInMonth(DayOfWeek.MONDAY));
            LocalDate nov = LocalDate.of(y, 11, 1).with(TemporalAdjusters.dayOfWeekInMonth(2, DayOfWeek.MONDAY));
            LocalDate mar = LocalDate.of(y + 1, 3, 31).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(1);
            for (LocalDate d : new LocalDate[]{sep, oct, nov, mar}) fifa.add(new LocalDate[]{d, d.plusDays(8)});
            cupWeeks = new LocalDate[]{
                    tuesdayOf(midgardFirst.plusWeeks(4)), tuesdayOf(sep.plusWeeks(3)), tuesdayOf(oct.plusWeeks(3)),
                    tuesdayOf(mar.minusWeeks(2)), tuesdayOf(LocalDate.of(y + 1, 4, 21))};
        }

        static LocalDate tuesdayOf(LocalDate d) {
            return d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).plusDays(1);
        }

        /** День — в паузе или окне сборных (лиговых матчей нет). */
        public boolean blocked(LocalDate d) {
            if (!d.isBefore(winterBreak[0]) && !d.isAfter(winterBreak[1])) return true;
            for (LocalDate[] w : fifa) if (!d.isBefore(w[0]) && !d.isAfter(w[1])) return true;
            return false;
        }

        boolean cupWeek(LocalDate tue) {
            for (LocalDate c : cupWeeks) if (c.equals(tue)) return true;
            return false;
        }
    }

    /** Окно тура: дни, в которые можно играть (по порядку). */
    public record Window(LocalDate from, LocalDate to, boolean midweek) {
    }

    private Calendar() {
    }

    /**
     * Окна {@code n} туров дивизиона: выходные (пт–пн, без дней паузы и окон сборных) от первого тура до конца лиги;
     * лишние выходные пропускаются равномерно, недостающие туры — среди недели (вт–чт) не в неделю кубка.
     */
    public static List<Window> leagueWindows(Dates d, int n, LocalDate first) {
        List<Window> weekends = new ArrayList<>();
        for (LocalDate fri = first; !fri.isAfter(d.leagueEnd); fri = fri.plusWeeks(1)) {
            LocalDate a = null, b = null;
            for (int k = 0; k < 4; k++) {
                LocalDate day = fri.plusDays(k);
                if (day.isAfter(d.leagueEnd) || d.blocked(day)) {
                    if (a != null) break;
                    continue;
                }
                if (a == null) a = day;
                b = day;
            }
            if (a == null) continue;
            boolean weekend = false;
            for (LocalDate x = a; !x.isAfter(b); x = x.plusDays(1)) {
                if (x.getDayOfWeek() == DayOfWeek.SATURDAY || x.getDayOfWeek() == DayOfWeek.SUNDAY) weekend = true;
            }
            if (weekend && ChronoUnit.DAYS.between(a, b) >= 1) weekends.add(new Window(a, b, false));
        }
        List<Window> out = new ArrayList<>();
        if (weekends.size() >= n) {
            int drop = weekends.size() - n;
            for (int i = 0; i < weekends.size(); i++) {
                boolean skip = drop > 0 && i > 0 && i < weekends.size() - 1
                        && (long) i * drop / weekends.size() != (long) (i + 1) * drop / weekends.size();
                if (!skip) out.add(weekends.get(i));
            }
            while (out.size() > n) out.remove(out.size() - 2);
            return out;
        }
        out.addAll(weekends);
        List<Window> mid = new ArrayList<>();
        for (Window w : weekends) {
            LocalDate tue = w.to().getDayOfWeek() == DayOfWeek.MONDAY ? w.to().plusDays(1) : w.from().plusDays(4);
            tue = tue.with(TemporalAdjusters.nextOrSame(DayOfWeek.TUESDAY));
            LocalDate thu = tue.plusDays(2);
            if (thu.isAfter(d.leagueEnd.minusDays(7)) || d.cupWeek(tue)) continue;
            boolean ok = true;
            for (LocalDate x = tue; !x.isAfter(thu); x = x.plusDays(1)) if (d.blocked(x)) ok = false;
            if (d.blocked(tue.minusDays(2)) || d.blocked(thu.plusDays(2))) ok = false;
            if (ok) mid.add(new Window(tue, thu, true));
        }
        int need = n - weekends.size();
        if (mid.size() < need) throw new IllegalStateException("не хватает дат для " + n + " туров в " + d.y);
        for (int k = 0; k < need; k++) out.add(mid.get((int) ((k + 0.5) * mid.size() / need)));
        out.sort((p, q) -> p.from().compareTo(q.from()));
        return out;
    }

    /**
     * Круговое расписание (метод Бергера) на {@code n} участников (чётное): {@code 2(n−1)} туров, второй круг —
     * зеркало первого с обменом поля. Пара [хозяева, гости] — индексы участников.
     */
    public static List<List<int[]>> berger(int n) {
        int[] arr = new int[n];
        for (int i = 0; i < n; i++) arr[i] = i;
        List<List<int[]>> first = new ArrayList<>();
        for (int r = 0; r < n - 1; r++) {
            List<int[]> round = new ArrayList<>();
            for (int i = 0; i < n / 2; i++) {
                int a = arr[i], b = arr[n - 1 - i];
                boolean aHome = i == 0 ? r % 2 == 0 : (i % 2 == 0) == (r % 2 == 0);
                round.add(aHome ? new int[]{a, b} : new int[]{b, a});
            }
            first.add(round);
            int last = arr[n - 1];
            System.arraycopy(arr, 1, arr, 2, n - 2);
            arr[1] = last;
        }
        List<List<int[]>> all = new ArrayList<>(first);
        for (List<int[]> round : first) {
            List<int[]> m = new ArrayList<>();
            for (int[] p : round) m.add(new int[]{p[1], p[0]});
            all.add(m);
        }
        return all;
    }

    // ---------------------------------------------------------------- занятость клубов и стадионов

    /** Кто когда играет: даты матчей клуба и стадиона (по местной дате стадиона). */
    public static final class Busy {
        final Map<Club, TreeMap<LocalDate, Match>> club = new HashMap<>();
        final Map<League.Stadium, TreeMap<LocalDate, Match>> stadium = new HashMap<>();

        public void put(Match m) {
            club.computeIfAbsent(m.home, k -> new TreeMap<>()).put(m.date, m);
            club.computeIfAbsent(m.away, k -> new TreeMap<>()).put(m.date, m);
            stadium.computeIfAbsent(m.stadium, k -> new TreeMap<>()).put(m.date, m);
        }

        public void remove(Match m) {
            TreeMap<LocalDate, Match> a = club.get(m.home), b = club.get(m.away), s = stadium.get(m.stadium);
            if (a != null && a.get(m.date) == m) a.remove(m.date);
            if (b != null && b.get(m.date) == m) b.remove(m.date);
            if (s != null && s.get(m.date) == m) s.remove(m.date);
        }

        /** Можно ли клубу {@code c} играть в день {@code d}: ближайшие матчи — не ближе {@code gap} дней. */
        public boolean free(Club c, LocalDate d, Match self, int gap) {
            TreeMap<LocalDate, Match> t = club.get(c);
            if (t == null) return true;
            for (Map.Entry<LocalDate, Match> e : t.subMap(d.minusDays(gap - 1), true, d.plusDays(gap - 1), true).entrySet()) {
                if (e.getValue() != self) return false;
            }
            return true;
        }

        public boolean stadiumFree(League.Stadium s, LocalDate d, Match self) {
            TreeMap<LocalDate, Match> t = stadium.get(s);
            if (t == null) return true;
            Match m = t.get(d);
            return m == null || m == self;
        }

        public boolean ok(Match m, LocalDate d) {
            return free(m.home, d, m, 2) && free(m.away, d, m, 2) && stadiumFree(m.stadium, d, m);
        }

        /** Соседние матчи клуба (для переноса лигового матча из-за кубка). */
        public List<Match> near(Club c, LocalDate d, int gap) {
            List<Match> out = new ArrayList<>();
            TreeMap<LocalDate, Match> t = club.get(c);
            if (t != null) out.addAll(t.subMap(d.minusDays(gap - 1), true, d.plusDays(gap - 1), true).values());
            return out;
        }
    }

    /** Вес дня недели для выбора дня матча. */
    static double dayWeight(LocalDate d, boolean midweek) {
        if (midweek) return d.getDayOfWeek() == DayOfWeek.WEDNESDAY ? 0.45 : 0.275;
        return switch (d.getDayOfWeek()) {
            case FRIDAY -> 0.16;
            case SATURDAY -> 0.37;
            case SUNDAY -> 0.37;
            case MONDAY -> 0.10;
            default -> 0.2;
        };
    }

    /** Выбрать день в окне: по весам среди допустимых; нет допустимого — {@code null}. */
    public static LocalDate pickDay(Window w, Match m, Busy busy, Rng r) {
        List<LocalDate> days = new ArrayList<>();
        List<Double> ws = new ArrayList<>();
        for (LocalDate d = w.from(); !d.isAfter(w.to()); d = d.plusDays(1)) {
            if (busy.ok(m, d)) {
                days.add(d);
                ws.add(dayWeight(d, w.midweek()));
            }
        }
        if (days.isEmpty()) return null;
        double[] a = new double[ws.size()];
        for (int i = 0; i < a.length; i++) a[i] = ws.get(i);
        return days.get(r.weighted(a));
    }

    /** Слоты начала по Москве. */
    static final LocalTime[] SLOTS = {LocalTime.of(13, 0), LocalTime.of(14, 0), LocalTime.of(14, 30), LocalTime.of(15, 0),
            LocalTime.of(16, 0), LocalTime.of(16, 30), LocalTime.of(17, 0), LocalTime.of(18, 0), LocalTime.of(19, 0),
            LocalTime.of(19, 30), LocalTime.of(20, 0), LocalTime.of(20, 30)};

    /**
     * Время начала (момент) в местную дату {@code d} стадиона: слот по Москве 13:00–20:30, местное — 12:00–21:30, в будни
     * — местное не раньше 17:00. Выбор — по весам (вечер в выходные популярнее).
     */
    public static long pickTime(LocalDate d, ZoneId zone, Rng r) {
        boolean weekday = d.getDayOfWeek().getValue() <= 5;
        List<Long> cand = new ArrayList<>();
        List<Double> ws = new ArrayList<>();
        for (LocalTime t : SLOTS) {
            // слот по Москве в местную дату: ищем момент, у которого местная дата = d
            for (int shift = -1; shift <= 1; shift++) {
                long at = LocalDateTime.of(d.plusDays(shift), t).atZone(MOSCOW).toEpochSecond();
                LocalDateTime local = Period.localDateTime(at, zone);
                if (!local.toLocalDate().equals(d)) continue;
                int lm = local.getHour() * 60 + local.getMinute();
                if (lm < 12 * 60 || lm > 21 * 60 + 30) continue;
                if (weekday && lm < 17 * 60) continue;
                cand.add(at);
                ws.add(t.getHour() >= 17 ? 1.4 : 1.0);
            }
        }
        if (cand.isEmpty()) {
            // крайний случай: местные 19:00
            return LocalDateTime.of(d, LocalTime.of(19, 0)).atZone(zone).toEpochSecond();
        }
        double[] a = new double[ws.size()];
        for (int i = 0; i < a.length; i++) a[i] = ws.get(i);
        return cand.get(r.weighted(a));
    }

    /** Местная дата момента у стадиона. */
    public static LocalDate localDate(long at, ZoneId zone) {
        return Period.localDate(at, zone);
    }
}
