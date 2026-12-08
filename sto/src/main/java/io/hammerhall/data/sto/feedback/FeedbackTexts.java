package io.hammerhall.data.sto.feedback;

import io.hammerhall.data.core.check.PublicNames;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sto.catalog.Catalog;
import io.hammerhall.data.sto.catalog.Kinds;
import io.hammerhall.data.sto.ext.Typos;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Тексты отзывов, ответов и вопросов — без LLM: шаблоны со слотами, вид товара — словами каталога, аспекты — из
 * {@code feedback/aspects.tsv} (у телевизора — картинка, звук, пульт; у стиральной — отжим, шум, загрузка …), тон — по
 * оценке, длина — логнормально (медиана ≈ 14 слов, у спама — 3–6), опечатки — как у людей. Брендов, людей, сайтов и
 * телефонов нет: ссылки и телефоны в отклонённом скрыты масками модерации {@code [ссылка]}, {@code [телефон]}, брань —
 * {@code ***}. Каждый текст проверен {@link PublicNames#isInternal}; не прошёл — запасная фраза.
 */
final class FeedbackTexts {
    record Aspect(String about, String good, String bad) {
    }

    private final Map<String, Kinds.Kind> kinds;
    private final List<String[]> lines = new ArrayList<>();
    private final Map<String, List<Aspect>> byKind = new HashMap<>();
    private final List<Aspect> generic = new ArrayList<>();

    FeedbackTexts(Catalog cat) {
        this.kinds = cat.kinds().kinds();
        try (InputStream in = FeedbackTexts.class.getResourceAsStream("aspects.tsv")) {
            if (in == null) throw new IOException("нет ресурса feedback/aspects.tsv");
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String l;
            while ((l = r.readLine()) != null) {
                if (l.isBlank() || l.startsWith("#")) continue;
                String[] f = l.split("\t", -1);
                if (f.length != 4) throw new IOException("aspects.tsv: не 4 колонки: " + l);
                lines.add(f);
                if (f[0].equals("*")) generic.add(new Aspect(f[1], f[2], f[3]));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Аспекты вида: свои строки (код, список кодов, «код_…» той же группы), иначе — группы; общие — всегда в конце. */
    List<Aspect> aspects(Kinds.Kind kind) {
        List<Aspect> a = byKind.get(kind.code);
        if (a != null) return a;
        List<Aspect> own = new ArrayList<>(), group = new ArrayList<>();
        for (String[] f : lines) {
            if (f[0].equals(kind.group)) group.add(new Aspect(f[1], f[2], f[3]));
            for (String k : f[0].split(",")) {
                if (k.equals(kind.code) || !f[0].contains(",") && kind.code.startsWith(k + "_") && sameFamily(k, kind)) {
                    own.add(new Aspect(f[1], f[2], f[3]));
                    break;
                }
            }
        }
        a = new ArrayList<>(own.isEmpty() ? group : own);
        a.addAll(generic);
        byKind.put(kind.code, a);
        return a;
    }

    private boolean sameFamily(String key, Kinds.Kind kind) {
        Kinds.Kind base = kinds.get(key);
        return base != null ? base.group.equals(kind.group) : !kind.group.equals("accessories");
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }

    static String safe(String text, String fallback) {
        return text == null || text.isBlank() || PublicNames.isInternal(text) ? fallback : text;
    }

    private static int words(StringBuilder sb) {
        int n = 0;
        boolean in = false;
        for (int i = 0; i < sb.length(); i++) {
            boolean sp = sb.charAt(i) == ' ';
            if (!sp && !in) n++;
            in = !sp;
        }
        return n;
    }

    private static void sentence(StringBuilder sb, String s) {
        if (!sb.isEmpty()) sb.append(' ');
        sb.append(s);
        char last = s.charAt(s.length() - 1);
        if (last != '.' && last != '!' && last != '?') sb.append('.');
    }

    // ================================================================ отзывы, не попавшие в публикацию

    private static final String[][] OPEN = {
            {},
            {"Ужасно.", "Не берите.", "Разочарован.", "Деньги на ветер.", "Хуже некуда."},
            {"Не понравилось.", "Ожидал большего.", "Так себе покупка."},
            {"Средне.", "Есть плюсы и минусы.", "На троечку."},
            {"Неплохо.", "В целом доволен.", "Хороший вариант."},
            {"Отлично!", "Очень доволен!", "Рекомендую!", "Супер!"}};

    private static final String[] GOOD_TAIL = {"Пользуюсь каждый день, всё устраивает", "Брал на замену старому — разница заметна",
            "Взял бы ещё раз", "Советую присмотреться"};
    private static final String[] BAD_TAIL = {"Брал на замену старому — старый был лучше", "Думаю вернуть",
            "Больше не возьму", "Не советую"};

    /** Обычный отзыв по аспектам товара: тон — по оценке, длина — логнормально (медиана ≈ 14 слов). */
    String review(Rng r, Catalog.Product p, int score, boolean typos) {
        List<Aspect> as = aspects(p.kind);
        int target = (int) Math.max(4, Math.min(80, StrictMath.round(r.logNormal(14, 0.55))));
        StringBuilder sb = new StringBuilder();
        if (r.chance(0.7)) sentence(sb, r.pick(OPEN[score]));
        java.util.Set<String> about = new java.util.HashSet<>();
        for (int i = 0; i < 6 && words(sb) < target; i++) {
            Aspect a = as.get(r.nextInt(as.size()));
            boolean good = score >= 4 ? r.chance(0.9) : score == 3 ? r.chance(0.5) : r.chance(0.12);
            if (!about.add(a.about())) continue;
            sentence(sb, good ? a.good() : a.bad());
        }
        if (words(sb) < target && r.chance(0.5)) {
            sentence(sb, score >= 4 ? r.pick(GOOD_TAIL) : r.pick(BAD_TAIL));
        }
        String t = sb.toString();
        if (typos && r.chance(0.25)) t = Typos.inWord(r, t);
        return safe(t, r.pick(OPEN[score]));
    }

    private static final String[] PRICE_BOMB = {"Цену подняли почти вдвое — это грабёж.", "Ставлю единицу за цену.",
            "В других магазинах дешевле, не покупайте здесь.", "Бойкот, пока не вернут прежнюю цену.",
            "За такие деньги — нет.", "Цена неадекватная, жду распродажи.", "Подорожало за неделю, позор.",
            "Цену накрутили, товар тут ни при чём."};

    /** Волна оценок о цене, не о товаре. */
    String priceBomb(Rng r) {
        String first = r.pick(PRICE_BOMB);
        StringBuilder sb = new StringBuilder(first);
        String second = r.pick(PRICE_BOMB);
        if (r.chance(0.4) && !second.equals(first)) sentence(sb, second);
        return sb.toString();
    }

    private static final String[] SPAM = {"Скидки на всё тут [ссылка]", "Отличный товар! Подробности: [ссылка]",
            "Дешевле здесь [ссылка]", "Пишите в личку [ссылка]", "Купил дешевле по ссылке [ссылка]",
            "Бонусы за отзыв [ссылка]"};

    String spam(Rng r) {
        return r.pick(SPAM);
    }

    private static final String[] PHONE = {"Звоните, расскажу подробнее: [телефон].", "Продам такой же, мой номер [телефон].",
            "Курьер нахамил, вот его номер: [телефон].", "Пишите в мессенджер [телефон], отвечу.",
            "Если нужна помощь с настройкой — [телефон]."};

    String personalData(Rng r, Catalog.Product p, int score) {
        StringBuilder sb = new StringBuilder();
        if (r.chance(0.6)) sentence(sb, r.pick(OPEN[score]));
        sentence(sb, r.pick(PHONE));
        return safe(sb.toString(), r.pick(PHONE));
    }

    private static final String[] RUDE = {"*** а не товар.", "Полный ***.", "Кто это придумал, ***?",
            "Продавцы ***, верните деньги.", "*** просто."};

    String profanity(Rng r, Catalog.Product p, int score) {
        List<Aspect> as = aspects(p.kind);
        StringBuilder sb = new StringBuilder();
        sentence(sb, as.get(r.nextInt(as.size())).bad());
        sentence(sb, r.pick(RUDE));
        String t = sb.toString();
        if (r.chance(0.3)) t = Typos.inWord(r, t);
        return safe(t, r.pick(RUDE));
    }

    private static final String[] DELIVERY = {"Курьер опоздал на три часа и не предупредил.",
            "Пункт выдачи не работал в указанное время.", "Привезли не в тот день.", "Коробку помяли при доставке.",
            "Ждал доставку неделю вместо двух дней.", "Курьер отказался поднять на этаж.",
            "В пункте выдачи огромная очередь.", "Заказ переносили два раза."};

    /** Не о товаре: доставка, пункт выдачи. */
    String offTopic(Rng r) {
        String first = r.pick(DELIVERY);
        StringBuilder sb = new StringBuilder(first);
        String second = r.pick(DELIVERY);
        if (r.chance(0.5) && !second.equals(first)) sentence(sb, second);
        if (r.chance(0.4)) sentence(sb, "Сам товар пока не открывал");
        return sb.toString();
    }

    private static final String[] FARM = {"Лучший товар, всем советую!", "Отличный продавец, рекомендую!",
            "Супер, пять звёзд!", "Всё отлично, беру ещё!", "Качество на высоте!", "Быстро и качественно!"};

    /** Накрутка: коротко и восторженно (3–6 слов). */
    String farm(Rng r) {
        return r.pick(FARM);
    }

    // ================================================================ ответы на отзывы

    private static final String[] THANKS = {"Спасибо за отзыв!", "Благодарим за отзыв!", "Спасибо, что поделились!",
            "Спасибо за оценку!"};
    private static final String[] GLAD = {"Рады, что покупка понравилась.", "Приятно, что всё подошло.",
            "Рады, что выбрали нас."};
    private static final String[] BYE = {"Будем рады видеть вас снова.", "Хороших покупок!", "Пользуйтесь с удовольствием!"};
    private static final String[] SORRY = {"Нам жаль, что так вышло.", "Простите за неудобства.",
            "Очень жаль, что покупка разочаровала."};

    /** Ответ на отзыв: магазин или продавец; у плохих — «по заказу № …». */
    String answer(Rng r, Catalog.Product p, int score, int orderId, boolean seller) {
        StringBuilder sb = new StringBuilder();
        List<Aspect> as = aspects(p.kind);
        if (score >= 4) {
            sentence(sb, r.pick(THANKS));
            if (r.chance(0.7)) sentence(sb, r.pick(GLAD));
            if (r.chance(0.5)) sentence(sb, r.pick(BYE));
        } else if (score == 3) {
            sentence(sb, "Спасибо за честный отзыв.");
            if (r.chance(0.6)) {
                sentence(sb, (seller ? "Передадим замечание про " : "Передадим производителю замечание про ")
                        + as.get(r.nextInt(as.size())).about());
            } else {
                sentence(sb, "Учтём ваши замечания");
            }
        } else {
            sentence(sb, r.pick(SORRY));
            if (r.chance(0.5)) {
                sentence(sb, "Напишите, пожалуйста, в поддержку по заказу № " + orderId + " — разберёмся");
            } else {
                sentence(sb, "Мы связались с вами по заказу № " + orderId + ", чтобы помочь с обменом или возвратом");
            }
            if (r.chance(0.3)) sentence(sb, "Передадим замечание про " + as.get(r.nextInt(as.size())).about() + " производителю");
        }
        if (seller && r.chance(0.4)) sentence(sb, "Ваш продавец");
        return safe(sb.toString(), r.pick(THANKS));
    }

    // ================================================================ вопросы и ответы

    /** Значение характеристики словами карточки: «55"», «256 ГБ», «белый». */
    static String value(Kinds.SpecKey key, Catalog.SpecValue v) {
        if (v.num() != null) {
            String n = number(v.num());
            String u = key == null ? null : key.unitRu();
            if (u == null || u.isBlank()) return n;
            return u.equals("\"") ? n + "\"" : n + " " + u;
        }
        return v.textRu() == null ? "" : v.textRu();
    }

    static String number(double v) {
        if (v == StrictMath.rint(v) && StrictMath.abs(v) < 1e12) return Long.toString((long) v);
        String s = String.format(Locale.ROOT, "%.2f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s.replace('.', ',');
    }

    private static final String[] Q_SPEC = {"Подскажите, %s у этой модели?", "Уточните, пожалуйста, %s.",
            "Не нашёл в описании: %s?", "%s точно как в карточке?", "Какое значение — %s?"};

    String questionSpec(Rng r, Kinds.SpecKey key) {
        String name = lower(key.nameRu());
        String t = r.pick(Q_SPEC);
        String q = t.startsWith("%s") ? String.format(Locale.ROOT, t, key.nameRu()) : String.format(Locale.ROOT, t, name);
        if (r.chance(0.12)) q = Typos.inWord(r, q);
        return safe(q, "Подскажите характеристики, пожалуйста.");
    }

    private static final String[] Q_WARRANTY = {"Какая гарантия?", "Гарантия официальная?", "Сколько месяцев гарантии?"};
    private static final String[] Q_USAGE = {"Подойдёт для дачи?", "Можно пользоваться без приложения?",
            "Подойдёт в подарок пожилому человеку?", "Сложно настроить самому?", "Есть русский язык в меню?",
            "Можно пользоваться каждый день?"};
    private static final String[] Q_DELIVERY = {"Когда будет в наличии?", "Можно забрать сегодня в пункте выдачи?",
            "Привезёте в выходные?", "Сколько ехать до моего города?"};
    private static final String[] Q_COMPAT = {"Подойдёт к моей модели?", "Совместим со старой версией?",
            "Подойдёт ли к %s?"};

    String question(Rng r, String topic, Catalog.Product p) {
        String q = switch (topic) {
            case "warranty" -> r.pick(Q_WARRANTY);
            case "delivery" -> r.pick(Q_DELIVERY);
            case "compatibility" -> {
                Catalog.SpecValue cm = p.spec("compatible_model");
                String t = r.pick(Q_COMPAT);
                yield t.contains("%s") ? (cm != null && cm.textRu() != null ? String.format(Locale.ROOT, t, cm.textRu())
                        : "Подойдёт к моей модели?") : t;
            }
            default -> r.pick(Q_USAGE);
        };
        if (r.chance(0.12)) q = Typos.inWord(r, q);
        return safe(q, "Подскажите, пожалуйста.");
    }

    private static final String[] Q_SPAM = {"Где купить дешевле? [ссылка]", "Продам такой же [телефон]",
            "Смотрите обзор [ссылка]"};

    String questionSpam(Rng r) {
        return r.pick(Q_SPAM);
    }

    /** Ответ на вопрос о характеристике: значение из карточки (у покупателя — своими словами). */
    String answerSpec(Rng r, Kinds.SpecKey key, String value, String author) {
        String t = switch (author) {
            case "buyer" -> r.pick(new String[]{"У меня " + value + ".", key.nameRu() + " — " + value + ", проверял.",
                    value + ", как в описании.", "По факту " + value + "."});
            case "seller" -> "Здравствуйте! " + key.nameRu() + " — " + value + ".";
            default -> "Здравствуйте! " + key.nameRu() + ": " + value + ". Спасибо за вопрос!";
        };
        if (author.equals("buyer") && r.chance(0.12)) t = Typos.inWord(r, t);
        return safe(t, "Значение указано в характеристиках.");
    }

    String answerOther(Rng r, String topic, Catalog.Product p, String author) {
        String t;
        if (author.equals("buyer")) {
            t = switch (topic) {
                case "compatibility" -> r.pick(new String[]{"У меня подошло без проблем.", "Подошло, но пришлось повозиться.",
                        "К моей не подошло, вернул."});
                case "warranty" -> "Гарантийный талон был в коробке.";
                default -> r.pick(new String[]{"Пользуюсь полгода, всё хорошо.", "Да, без проблем.",
                        "Разобрался за вечер, ничего сложного.", "Мне подошло."});
            };
            if (r.chance(0.12)) t = Typos.inWord(r, t);
        } else {
            t = switch (topic) {
                case "warranty" -> p.warrantyMonths > 0
                        ? "Здравствуйте! Гарантия — " + p.warrantyMonths + " мес., обслуживание в сервисных центрах производителя."
                        : "Здравствуйте! Гарантии на этот товар нет, вернуть можно в течение 14 дней.";
                case "delivery" -> r.pick(new String[]{"Здравствуйте! Срок доставки виден при оформлении заказа.",
                        "Здравствуйте! Наличие в пунктах выдачи показано в карточке товара.",
                        "Здравствуйте! Сроки зависят от города и способа получения."});
                case "compatibility" -> "Здравствуйте! Совместимые модели указаны в характеристиках.";
                default -> r.pick(new String[]{"Здравствуйте! Да, подойдёт.", "Здравствуйте! Подробности — в инструкции к товару.",
                        "Здравствуйте! Да, такое использование допускается."});
            };
        }
        return safe(t, "Спасибо за вопрос!");
    }
}
