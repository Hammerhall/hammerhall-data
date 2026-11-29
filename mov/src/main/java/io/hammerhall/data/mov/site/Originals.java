package io.hammerhall.data.mov.site;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.world.Productions;
import io.hammerhall.data.mov.site.text.SiteTexts;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Свои сериалы и фильмы «Свартальвхейма» по общему плану съёмок ({@link Productions#plan()}): проекты, серии, группа
 * (синтетические люди), блоки съёмок и перелёты группы на выезды настоящими рейсами авиа ({@link Flights}). Название,
 * жанры и возраст — из постоянного списка ({@link #TITLES}); группа, серии и рейсы — от seed. Для просмотров каждая
 * вышедшая серия (у фильма — сам фильм) — запись входа {@link SiteInput} после фильмов профиля ({@link #entries}).
 *
 * <p>Перелёты: на выезд летят {@code travellers} человек группы; передовая группа (художник-постановщик, продюсер и
 * часть цеха) — за 4–8 дней до начала блока, остальные — за 1–3 дня; обратно — через 1–3 дня после конца. Рейс — первый
 * подходящий (группа в один день летит одним рейсом) из аэропортов Москвы в аэропорт города блока, с вылетом в нужные
 * сутки; нет такого — ближайшие сутки раньше (туда) или позже (обратно), до 7 дней; нет и их — поездки нет. До городов
 * ближе {@link Productions#TRAIN_KM} км — поездом, рейсов нет.
 */
final class Originals {
    /** Название, англ., жанры словаря, возраст — по номеру проекта плана. */
    record Title(String ru, String en, int[] genres, String age) {
    }

    static final List<Title> TITLES = List.of(
            new Title("Кедровый лог", "Cedar Hollow", new int[]{9, 17}, "16+"),
            new Title("Ночной диспетчер", "The Night Dispatcher", new int[]{7, 22}, "18+"),
            new Title("Сад на крыше", "The Rooftop Garden", new int[]{6, 18}, "12+"),
            new Title("Глухая протока", "Silent Backwater", new int[]{9, 17}, "18+"),
            new Title("Вторая смена", "Second Shift", new int[]{6, 9}, "16+"),
            new Title("Тёплый фронт", "Warm Front", new int[]{9}, "16+"),
            new Title("Дом у переправы", "The House by the Crossing", new int[]{9, 18}, "16+"),
            new Title("Шёпот мерзлоты", "Permafrost Whispers", new int[]{19, 22}, "18+"),
            new Title("Синица в небе", "A Bird in the Sky", new int[]{6, 10}, "6+"),
            new Title("Бригада с Заречной", "The Zarechnaya Crew", new int[]{6, 7}, "16+"),
            new Title("Дело стекольщика", "The Glazier Case", new int[]{7, 17}, "16+"),
            new Title("Дальний перегон", "The Far Stretch", new int[]{9, 13}, "16+"),
            new Title("Ледяная переправа", "Ice Crossing", new int[]{3, 9}, "12+"),
            new Title("Лето без связи", "Summer Without Signal", new int[]{6, 18}, "12+"));

    static final String[] ROLES = {"director", "screenwriter", "producer", "cinematographer", "production_designer",
            "composer", "editor", "sound", "makeup", "costume", "lead_actor", "actor", "crew"};
    static final byte DIRECTOR = 0, SCREENWRITER = 1, PRODUCER = 2, DOP = 3, DESIGNER = 4, COMPOSER = 5, EDITOR = 6,
            SOUND = 7, MAKEUP = 8, COSTUME = 9, LEAD = 10, ACTOR = 11, CREW = 12;
    static final String[] STATUS = {"development", "shooting", "post_production", "released"};
    /** id внутренних записей входа: после всех фильмов (id фильмов — номера Wikidata). */
    static final int ID_BASE = 2_000_000_000;

    record Original(Productions.Project plan, Title title, double rank, int popularity, int runtime) {
        int id() {
            return plan.id();
        }

        boolean series() {
            return plan.kind() == Productions.Kind.SERIES;
        }
    }

    record Episode(int original, int no, String title, int runtime, long releasedAt) {
    }

    record Person(int id, int original, byte role, String name, char gender, int birthYear, int city) {
    }

    record Block(int id, Productions.Block plan) {
    }

    record Trip(int id, int block, int person, long flight, boolean back, long departure) {
    }

    final List<Original> originals = new ArrayList<>();
    final List<Episode> episodes = new ArrayList<>();
    final List<Person> crew = new ArrayList<>();
    final List<Block> blocks = new ArrayList<>();
    final List<Trip> trips = new ArrayList<>();

    private Originals() {
    }

    /** Момент выхода серии {@code no} (1…): первые две — в день премьеры, дальше — по четвергам раз в неделю. */
    static long releaseAt(LocalDate premiere, int no) {
        return SiteRules.mskMidnight(premiere.plusWeeks(Math.max(0, no - 2)));
    }

    /**
     * Построить всё по плану. Срез не нужен: таблицы пишет {@link SiteModule} с отбором по срезу.
     *
     * @param taken     названия фильмов снимка (по-русски и по-английски, строчными) — свои с ними не совпадают
     * @param realNames имена настоящих людей снимка ({@link SiteInput#nameKey}) — у людей группы таких нет
     */
    static Originals build(RandomStreams st, SiteTexts texts, Flights flights, Set<String> taken, Set<String> realNames) {
        Originals o = new Originals();
        RandomStreams.Stream sp = st.stream("site.originals"), sc = st.stream("site.originals.crew"),
                sf = st.stream("site.originals.trips");
        List<Productions.Project> plan = Productions.plan();
        if (plan.size() != TITLES.size()) throw new IllegalStateException("проектов " + plan.size() + ", названий " + TITLES.size());
        Set<String> names = new HashSet<>();
        int personId = 0, blockId = 0;
        for (Productions.Project p : plan) {
            Title t = TITLES.get(p.id() - 1);
            if (taken.contains(t.ru().toLowerCase(Locale.ROOT)) || taken.contains(t.en().toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("своё название совпадает с фильмом снимка: " + t.ru() + " / " + t.en());
            }
            Rng r = sp.at(p.id());
            boolean series = p.kind() == Productions.Kind.SERIES;
            int runtime = series ? r.between(44, 56) : r.between(95, 130);
            Original x = new Original(p, t, StrictMath.round(r.uniform(6.6, 8.4) * 10) / 10.0, r.between(5, 60), runtime);
            o.originals.add(x);
            for (int e = 1; e <= p.episodes(); e++) {
                int rt = series ? Math.max(40, runtime + r.between(-4, 4)) : runtime;
                o.episodes.add(new Episode(p.id(), series ? e : 0, series ? "Серия " + e : null, rt, releaseAt(p.premiere(), e)));
            }
            // группа: роли по порядку, остальное — цех
            Rng rc = sc.at(p.id());
            List<Byte> roles = new ArrayList<>();
            roles.add(DIRECTOR);
            for (int k = rc.between(1, 2); k > 0; k--) roles.add(SCREENWRITER);
            roles.add(PRODUCER);
            roles.add(PRODUCER);
            roles.add(DOP);
            roles.add(DESIGNER);
            roles.add(COMPOSER);
            roles.add(EDITOR);
            for (int k = rc.between(1, 2); k > 0; k--) roles.add(SOUND);
            for (int k = rc.between(1, 2); k > 0; k--) roles.add(MAKEUP);
            roles.add(COSTUME);
            for (int k = rc.between(2, 4); k > 0; k--) roles.add(LEAD);
            for (int k = series ? rc.between(6, 14) : rc.between(4, 9); k > 0; k--) roles.add(ACTOR);
            while (roles.size() < p.crew()) roles.add(CREW);
            int first = o.crew.size();
            for (byte role : roles) {
                boolean actor = role == LEAD || role == ACTOR;
                char g = rc.chance(actor ? 0.5 : 0.35) ? 'F' : 'M';
                int age = actor ? rc.between(19, 68) : rc.between(26, 64);
                String name;
                int tries = 0;
                do name = texts.fullName(rc, g);
                while ((realNames.contains(SiteInput.nameKey(name)) || !names.add(name)) && ++tries < 200);
                if (tries >= 200) throw new IllegalStateException("имя человека группы: 200 попыток — все заняты");
                int city = rc.chance(0.9) ? Productions.MOSCOW : 498817; // Москва, иначе Санкт-Петербург
                o.crew.add(new Person(++personId, p.id(), role, name, g, p.shootFrom().getYear() - age, city));
            }
            List<Person> team = o.crew.subList(first, o.crew.size());
            for (Productions.Block b : p.blocks()) {
                Block blk = new Block(++blockId, b);
                o.blocks.add(blk);
                if (b.pavilion() || b.city().byTrain()) continue;
                Rng rf = sf.at(p.id(), b.no());
                // кто едет: режиссёр, оператор, продюсер, главные роли, звук, грим, костюм, художник — потом остальные
                List<Person> go = new ArrayList<>();
                List<Person> rest = new ArrayList<>();
                boolean prod = false;
                for (Person m : team) {
                    boolean key = m.role() == DIRECTOR || m.role() == DOP || m.role() == LEAD || m.role() == DESIGNER
                            || (m.role() == PRODUCER && !prod);
                    if (m.role() == PRODUCER) prod = true;
                    if (key) go.add(m);
                    else if (m.role() != SCREENWRITER && m.role() != COMPOSER && m.role() != EDITOR) rest.add(m);
                }
                while (go.size() < b.travellers() && !rest.isEmpty()) go.add(rest.remove(rf.nextInt(rest.size())));
                Map<Long, Flights.Flight> outByDay = new HashMap<>(), backByDay = new HashMap<>();
                for (Person m : go) {
                    boolean advance = m.role() == DESIGNER || m.role() == PRODUCER || (m.role() == CREW && rf.chance(0.3));
                    int before = advance ? rf.between(4, 8) : rf.between(1, 3), after = rf.between(1, 3);
                    Flights.Flight f = pick(flights, outByDay, Productions.MOSCOW_AIRPORTS, b.city().airport(),
                            b.from().minusDays(before), -1);
                    if (f != null) o.trips.add(new Trip(0, blk.id(), m.id(), f.id(), false, f.departure()));
                    Flights.Flight g = pick(flights, backByDay, List.of(b.city().airport()), null,
                            b.to().plusDays(after), +1);
                    if (g != null) o.trips.add(new Trip(0, blk.id(), m.id(), g.id(), true, g.departure()));
                }
            }
        }
        return o;
    }

    /**
     * Рейс в сутки {@code day} (по Москве) или ближайшие сутки в сторону {@code step} (до 7): туда — в аэропорт {@code to}
     * из {@code from}; обратно ({@code to == null}) — из {@code from} в любой аэропорт Москвы. Одни сутки — один рейс группы.
     */
    private static Flights.Flight pick(Flights flights, Map<Long, Flights.Flight> byDay, List<String> from, String to,
                                       LocalDate day, int step) {
        for (int k = 0; k <= 7; k++) {
            LocalDate d = day.plusDays((long) k * step);
            long key = d.toEpochDay();
            if (byDay.containsKey(key)) return byDay.get(key);
            long a = SiteRules.mskMidnight(d), b = SiteRules.mskMidnight(d.plusDays(1));
            List<Flights.Flight> c = new ArrayList<>();
            if (to != null) c.addAll(flights.between(from, to, a, b));
            else for (String m : Productions.MOSCOW_AIRPORTS) c.addAll(flights.between(from, m, a, b));
            if (c.isEmpty()) continue;
            c.sort((x, y) -> x.departure() != y.departure() ? Long.compare(x.departure(), y.departure()) : Long.compare(x.id(), y.id()));
            Flights.Flight f = c.get(c.size() / 2);
            byDay.put(key, f);
            return f;
        }
        return null;
    }

    /** Статус проекта на срез. */
    static String status(Productions.Project p, long cutoff) {
        if (SiteRules.mskMidnight(p.premiere()) < cutoff) return STATUS[3];
        if (SiteRules.mskMidnight(p.shootTo().plusDays(1)) <= cutoff) return STATUS[2];
        if (SiteRules.mskMidnight(p.shootFrom()) < cutoff) return STATUS[1];
        return STATUS[0];
    }

    /**
     * Записи входа для просмотров: серии (у фильма — фильм) по проекту и номеру; id — {@link #ID_BASE} + проект × 100 +
     * номер; серия знает следующую (смотрят по порядку). Режиссёр и двое главных — для текстов рецензий.
     */
    List<SiteInput.Movie> entries() {
        List<SiteInput.Movie> out = new ArrayList<>();
        for (Original x : originals) {
            String director = null;
            List<String> leads = new ArrayList<>();
            for (Person m : crew) {
                if (m.original() != x.id()) continue;
                if (m.role() == DIRECTOR && director == null) director = m.name();
                if (m.role() == LEAD && leads.size() < 2) leads.add(m.name());
            }
            for (Episode e : episodes) {
                if (e.original() != x.id()) continue;
                int no = Math.max(1, e.no());
                int id = ID_BASE + x.id() * 100 + no;
                int[] next = x.series() && no < x.plan().episodes() ? new int[]{id + 1} : new int[0];
                LocalDate rel = SiteRules.mskDate(e.releasedAt());
                out.add(new SiteInput.Movie(id, x.title().en(), x.title().ru(), x.plan().premiere().getYear(), rel, e.runtime(),
                        x.rank(), x.popularity(), x.title().genres().clone(), List.of("ru"), List.of("RUS"), new int[0],
                        director == null ? List.of() : List.of(director), List.copyOf(leads),
                        x.series() ? -x.id() : null, x.series() ? no : null, next));
            }
        }
        return out;
    }
}
