package io.hammerhall.data.mov.site.text;

import io.hammerhall.data.core.random.Rng;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Простые тексты-заглушки для прогонов и тестов, пока нет словаря фраз: логины из слов и цифр, имена — из короткого
 * списка, рецензии — из шаблонов с настоящими названием, годом, жанром, режиссёром и актёрами фильма, тон — по
 * оценке. Требования {@link SiteTexts} соблюдены (длины, знаки, число предложений).
 */
public final class StubTexts implements SiteTexts {
    private static final String[] LOGIN_WORDS = {"kino", "film", "movie", "zritel", "vecher", "popcorn", "kadr", "ekran",
            "seans", "titry", "dubl", "plenka", "zal", "sofa", "pled", "noch", "leto", "zima", "osen", "vesna", "kot",
            "lis", "volk", "sova", "ezh", "drakon", "pilot", "kapitan", "doktor", "master", "student", "papa", "mama"};
    private static final String[] MALE = {"Алексей", "Андрей", "Артём", "Борис", "Вадим", "Виктор", "Владимир", "Глеб",
            "Григорий", "Денис", "Дмитрий", "Евгений", "Егор", "Иван", "Игорь", "Илья", "Кирилл", "Константин", "Максим",
            "Михаил", "Никита", "Николай", "Олег", "Павел", "Пётр", "Роман", "Сергей", "Степан", "Тимур", "Фёдор", "Юрий"};
    private static final String[] FEMALE = {"Алина", "Анастасия", "Анна", "Валерия", "Вера", "Виктория", "Галина", "Дарья",
            "Ева", "Екатерина", "Елена", "Жанна", "Зоя", "Инна", "Ирина", "Карина", "Ксения", "Лариса", "Любовь", "Марина",
            "Мария", "Надежда", "Наталья", "Нина", "Ольга", "Полина", "Светлана", "София", "Татьяна", "Юлия", "Яна"};
    private static final String LETTERS = "АБВГДЕЖЗИКЛМНОПРСТУФХЦЧШЭЮЯ";
    private static final String[] GENRE_RU = {"", "боевик", "фильм для взрослых", "приключения", "анимация", "биография",
            "комедия", "криминал", "документальное кино", "драма", "семейное кино", "фэнтези", "нуар", "история", "ужасы",
            "музыкальное кино", "мюзикл", "детектив", "мелодрама", "фантастика", "короткий метр", "спортивное кино",
            "триллер", "военное кино", "вестерн"};

    private static final String[][] TITLE_BY_TONE = {
            {"Жаль потраченного вечера", "Ожидал гораздо большего", "Не моё совсем", "Скучно и предсказуемо",
                    "Красивая обёртка без содержания"},
            {"Неплохо, но без искры", "Можно посмотреть один раз", "Середина на половину", "Есть удачные сцены",
                    "Ровно и без сюрпризов"},
            {"Хороший фильм на вечер", "Смотрится на одном дыхании", "Достойная работа всей команды",
                    "Фильм приятно меня удивил", "Крепкое кино без провалов"},
            {"Одно из лучших за год", "Пересмотрю ещё не раз", "Настоящее большое кино", "Шедевр без оговорок",
                    "Сильнейшее впечатление надолго"}};
    private static final String[][] OPEN_BY_TONE = {
            {"Шёл на фильм с надеждой, но вышел разочарованным.", "Честно досмотрел до конца, хотя хотелось выключить.",
                    "Редкий случай, когда хвалебные отзывы меня обманули."},
            {"Ощущения после просмотра двойственные.", "Фильм оставил ровное, спокойное впечатление.",
                    "Смотреть можно, но чего-то не хватило."},
            {"Посмотрел с удовольствием и не пожалел.", "Хороший пример того, как делать крепкое кино.",
                    "Вечер прошёл отлично благодаря этому фильму."},
            {"Это тот фильм, ради которого стоит смотреть кино.", "После титров долго сидел молча.",
                    "Такое кино случается нечасто."}};
    private static final String[][] END_BY_TONE = {
            {"Советовать не стану.", "Второй раз смотреть не буду.", "Лучше выбрать что-то другое."},
            {"На один раз подойдёт.", "Под настроение можно включить.", "Оценка — честная середина."},
            {"Рекомендую тем, кто любит жанр.", "Хочется посоветовать друзьям.", "Время потрачено не зря."},
            {"Обязательно к просмотру.", "Пересмотрю с семьёй.", "Однозначно в любимые."}};
    private static final String[] MIDDLE = {"Сюжет развивается без лишней суеты.", "Музыка точно попадает в настроение.",
            "Операторская работа заметна в каждой сцене.", "Диалоги звучат живо и естественно.",
            "Темп местами проседает, но финал собирает всё вместе.", "Атмосфера держит с первых минут.",
            "Второстепенные герои прописаны не хуже главных.", "Визуально всё сделано аккуратно."};
    private static final String[] COLLECTION = {"Лучшее: %s", "Мой %s на вечер", "%s, который стоит пересмотреть",
            "Любимый %s", "%s для выходных", "Коллекция: %s", "Неочевидный %s", "%s без скуки"};
    private static final String[] TAG_BASE = {"атмосферно", "по книге", "неожиданный финал", "на реальных событиях",
            "красивая картинка", "сильный актёрский состав", "смешно", "страшно", "трогательно", "для всей семьи",
            "для детей", "для подростков", "медленно", "динамично", "много диалогов", "мало диалогов", "хорошая музыка",
            "культовое", "классика", "недооценённое", "переоценённое", "можно пересмотреть", "один раз", "под настроение",
            "на вечер", "на выходные", "философское", "мрачное", "светлое", "уютное", "тревожное", "напряжённое",
            "романтичное", "про дружбу", "про семью", "про любовь", "про войну", "про спорт", "про космос", "про будущее",
            "про прошлое", "про детство", "про школу", "про работу", "про деньги", "про путешествия", "про животных",
            "про музыку", "про искусство", "про природу", "про город", "про деревню", "про море", "про горы",
            "про дорогу", "про суд", "про больницу", "про полицию", "про шпионов", "про ограбление", "про месть",
            "про выживание", "про магию", "про роботов", "про пришельцев", "про время", "про сны", "про память",
            "сюжетные повороты", "открытый финал", "счастливый финал", "грустный финал", "чёрный юмор", "абсурд",
            "сатира", "пародия", "ремейк", "продолжение", "экранизация", "авторское кино", "фестивальное кино",
            "чёрно-белое", "немое кино", "рисованное", "кукольное", "компьютерная графика", "спецэффекты",
            "костюмы", "декорации", "операторская работа", "длинный план", "монтаж", "закадровый голос",
            "неспешное", "лёгкое", "тяжёлое", "умное", "наивное", "душевное", "жестокое", "без насилия"};
    private static final String[] TAG_MOOD = {"очень", "слегка", "местами", "по-настоящему"};
    private static final String[] TAG_MORE = {"смешно", "страшно", "трогательно", "атмосферно", "медленно", "динамично",
            "мрачно", "светло", "уютно", "тревожно", "напряжённо", "романтично", "наивно", "жестоко", "умно", "легко",
            "тяжело", "красиво", "неспешно", "душевно", "странно", "грустно", "весело", "честно", "точно", "смело"};

    private final List<String> tags;

    public StubTexts() {
        Set<String> t = new LinkedHashSet<>(List.of(TAG_BASE));
        outer:
        for (String m : TAG_MOOD) {
            for (String w : TAG_MORE) {
                if (t.size() >= 200) break outer;
                t.add(m + " " + w);
            }
        }
        tags = Collections.unmodifiableList(new ArrayList<>(t));
    }

    @Override
    public String login(Rng r) {
        String a = r.pick(LOGIN_WORDS);
        StringBuilder sb = new StringBuilder(a);
        if (r.chance(0.5)) sb.append('_').append(r.pick(LOGIN_WORDS));
        if (r.chance(0.8)) sb.append(r.between(1, 9999));
        while (sb.length() < 4) sb.append(r.nextInt(10));
        String s = sb.toString();
        return s.length() > 20 ? s.substring(0, 20) : s;
    }

    @Override
    public String fullName(Rng r, char gender) {
        return displayName(r, gender).replace(".", "") + "ов" + (gender == 'F' ? "а" : "");
    }

    @Override
    public String displayName(Rng r, char gender) {
        String n = gender == 'F' ? r.pick(FEMALE) : r.pick(MALE);
        return n + " " + LETTERS.charAt(r.nextInt(LETTERS.length())) + ".";
    }

    static int tone(int rating) {
        return rating <= 4 ? 0 : rating <= 6 ? 1 : rating <= 8 ? 2 : 3;
    }

    @Override
    public String reviewTitle(Rng r, ReviewContext c) {
        String[] t = TITLE_BY_TONE[tone(c.rating())];
        return t[r.nextInt(t.length)];
    }

    private static String name(ReviewContext c) {
        return c.titleRu() != null ? c.titleRu() : c.title();
    }

    @Override
    public String reviewBody(Rng r, ReviewContext c) {
        int tone = tone(c.rating());
        List<String> s = new ArrayList<>();
        s.add(OPEN_BY_TONE[tone][r.nextInt(OPEN_BY_TONE[tone].length)]);
        String genre = c.genreIds().isEmpty() ? "кино" : GENRE_RU[c.genreIds().get(r.nextInt(c.genreIds().size()))];
        s.add("«" + name(c) + "» (" + c.year() + ") — " + genre + ", и это чувствуется в каждой сцене.");
        if (c.director() != null && r.chance(0.8)) s.add("Режиссёр " + c.director() + " держит интонацию до конца.");
        if (!c.actors().isEmpty() && r.chance(0.8)) {
            s.add(c.actors().size() > 1 && r.chance(0.6)
                    ? c.actors().get(0) + " и " + c.actors().get(1) + " играют убедительно."
                    : c.actors().get(0) + " в главной роли — на своём месте.");
        }
        if (c.otherTitle() != null && r.chance(0.4)) s.add("По сравнению с «" + c.otherTitle() + "» это шаг "
                + (tone >= 2 ? "вперёд." : "назад."));
        if (s.size() < 5 && r.chance(0.6)) s.add(MIDDLE[r.nextInt(MIDDLE.length)]);
        s.add(END_BY_TONE[tone][r.nextInt(END_BY_TONE[tone].length)] + " Моя оценка — " + c.rating() + " из 10.");
        // последний элемент — два предложения: всего не больше шести
        while (s.size() > 5) s.remove(s.size() - 2);
        return String.join(" ", s);
    }

    @Override
    public String collectionTitle(Rng r, int genreId) {
        String g = genreId >= 1 && genreId < GENRE_RU.length ? GENRE_RU[genreId] : "кино";
        String f = COLLECTION[r.nextInt(COLLECTION.length)];
        String s = String.format(Locale.ROOT, f, g);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @Override
    public List<String> tags() {
        return tags;
    }
}
