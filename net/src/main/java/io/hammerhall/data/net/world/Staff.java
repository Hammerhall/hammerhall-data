package io.hammerhall.data.net.world;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.net.Clock;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;

/**
 * Люди провайдера и клиентов: ≈ 140 инженеров в 14 командах («Имя Ф.», без телефонов и почты), приход и уход по окну;
 * дежурства — неделя, передача в понедельник 10:00 по Москве, основной и запасной по кругу из тех, кто работает всю
 * неделю. Смены — и после «сейчас» (план до конца окна).
 */
public final class Staff {
    private Staff() {
    }

    public record Engineer(int id, int team, String name, String role, LocalDate joined, LocalDate left) {
        public boolean activeOn(LocalDate d) {
            return !d.isBefore(joined) && (left == null || d.isBefore(left));
        }
    }

    public record Shift(int id, int team, int engineer, String role, long starts, long ends) {
    }

    static final String[] MALE = {"Алексей", "Андрей", "Антон", "Артём", "Борис", "Вадим", "Валентин", "Василий", "Виктор",
            "Виталий", "Владимир", "Владислав", "Глеб", "Григорий", "Даниил", "Денис", "Дмитрий", "Евгений", "Егор", "Иван",
            "Игорь", "Илья", "Кирилл", "Константин", "Лев", "Максим", "Матвей", "Михаил", "Никита", "Николай", "Олег",
            "Павел", "Пётр", "Роман", "Руслан", "Семён", "Сергей", "Станислав", "Степан", "Тимофей", "Фёдор", "Юрий",
            "Ярослав"};
    static final String[] FEMALE = {"Алина", "Алиса", "Анастасия", "Анна", "Валерия", "Варвара", "Вера", "Виктория",
            "Дарья", "Евгения", "Екатерина", "Елена", "Елизавета", "Ирина", "Карина", "Ксения", "Любовь", "Маргарита",
            "Марина", "Мария", "Надежда", "Наталья", "Ольга", "Полина", "Светлана", "София", "Татьяна", "Ульяна", "Юлия"};
    static final String INITIALS = "АБВГДЕЖЗИКЛМНОПРСТУФХЦЧШЩЭЮЯ";

    public static List<Engineer> engineers(Clock clock, RandomStreams rs) {
        RandomStreams.Stream st = rs.stream("world.engineers");
        record Draft(int team, String name, String role, LocalDate joined, LocalDate left) {
        }
        List<Draft> drafts = new ArrayList<>();
        LocalDate from = clock.period.from();
        LocalDate now = Clock.mskDate(clock.now);
        for (var t : Catalog.TEAMS) {
            Rng r = st.at(t.id());
            int n = 8 + r.nextInt(5);
            for (int i = 0; i < n; i++) {
                Rng g = st.at(t.id(), i);
                LocalDate joined = LocalDate.of(2018, 6, 1).plusDays(g.nextInt(2600));
                if (joined.isAfter(from.minusDays(30))) joined = from.minusDays(30 + g.nextInt(400));
                LocalDate left = null;
                String role = i == 0 ? "lead" : g.nextDouble() < 0.3 ? "senior" : "engineer";
                if (i > 0 && g.nextDouble() < 0.14) {
                    left = from.plusDays(30 + g.nextInt(Math.max(1, (int) (now.toEpochDay() - from.toEpochDay()) - 60)));
                    // замена приходит за пару недель до ухода или чуть позже
                    LocalDate repl = left.plusDays(g.nextInt(40) - 14);
                    drafts.add(new Draft(t.id(), name(st, t.id(), 100 + i), "engineer", repl, null));
                }
                drafts.add(new Draft(t.id(), name(st, t.id(), i), role, joined, left));
            }
        }
        drafts.sort((a, b) -> a.joined().compareTo(b.joined()) != 0 ? a.joined().compareTo(b.joined())
                : a.team() != b.team() ? Integer.compare(a.team(), b.team()) : a.name().compareTo(b.name()));
        List<Engineer> out = new ArrayList<>();
        for (Draft d : drafts) out.add(new Engineer(out.size() + 1, d.team(), d.name(), d.role(), d.joined(), d.left()));
        return out;
    }

    static String name(RandomStreams.Stream st, int team, int i) {
        Rng g = st.at(team, i, 7);
        String first = g.nextDouble() < 0.72 ? MALE[g.nextInt(MALE.length)] : FEMALE[g.nextInt(FEMALE.length)];
        return first + " " + INITIALS.charAt(g.nextInt(INITIALS.length())) + ".";
    }

    /** Первая передача смены — понедельник 10:00 по Москве не позже начала окна. */
    public static long firstHandover(Clock clock) {
        LocalDate d = clock.period.from().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        long t = Clock.epoch(LocalDateTime.of(d, LocalTime.of(10, 0)));
        if (t > clock.from) t -= 7 * 86_400L;
        return t;
    }

    public static List<Shift> shifts(List<Engineer> engineers, Clock clock) {
        List<Shift> out = new ArrayList<>();
        long first = firstHandover(clock);
        for (var t : Catalog.TEAMS) {
            int w = 0;
            for (long s = first; s < clock.end; s += 7 * 86_400L, w++) {
                long e = s + 7 * 86_400L;
                LocalDate sd = Clock.mskDate(s), ed = Clock.mskDate(e);
                List<Engineer> ok = new ArrayList<>();
                for (Engineer x : engineers) {
                    if (x.team() == t.id() && x.activeOn(sd) && x.activeOn(ed.minusDays(1))) ok.add(x);
                }
                if (ok.size() < 2) throw new IllegalStateException("в команде " + t.code() + " на неделю " + sd + " меньше двух дежурных");
                int k = (w + t.id() * 3) % ok.size();
                out.add(new Shift(0, t.id(), ok.get(k).id(), "primary", s, e));
                out.add(new Shift(0, t.id(), ok.get((k + 1) % ok.size()).id(), "secondary", s, e));
            }
        }
        out.sort((a, b) -> a.starts() != b.starts() ? Long.compare(a.starts(), b.starts())
                : a.team() != b.team() ? Integer.compare(a.team(), b.team()) : a.role().compareTo(b.role()));
        List<Shift> ids = new ArrayList<>();
        for (Shift x : out) ids.add(new Shift(ids.size() + 1, x.team(), x.engineer(), x.role(), x.starts(), x.ends()));
        return ids;
    }
}
