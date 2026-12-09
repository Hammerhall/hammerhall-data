package io.hammerhall.data.sup.center;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.sup.text.Grammar;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * База знаний и макросы — тексты по грамматике (без модели), факты — правила брендов мира (сроки возврата, окно
 * оплаты P2P, сроки споров, виды санкций…): ответ по статье проверяется данными соседей. Правило сменилось — новая
 * версия статьи (биржа — 01.12.2026 и 01.07.2027); у одной статьи биржи версия после 01.12.2026 не вышла (заложено:
 * устаревшая статья и её макрос).
 */
public final class Kb {
    public record Article(int id, int version, int brand, int category, String language, String title, String body,
                          LocalDate from, LocalDate to, boolean stale) {
    }

    public record Macro(int id, int brand, int category, String title, String body, String language, int version,
                        LocalDate from, LocalDate to, int article) {
    }

    public final List<Article> articles = new ArrayList<>();
    public final List<Macro> macros = new ArrayList<>();
    /** Статьи темы (последние версии на день — {@link #version}). */
    public final Map<Integer, List<Integer>> articlesByCategory = new HashMap<>();
    /** Макросы темы. */
    public final Map<Integer, List<Macro>> macrosByCategory = new HashMap<>();
    /** Статья биржи, не обновлённая после 01.12.2026 (заложено). */
    public int staleArticle = -1;

    public static final LocalDate RULES_1 = LocalDate.of(2026, 12, 1), RULES_2 = LocalDate.of(2027, 7, 1);

    /** Факты правил брендов: что «знает» база знаний (до и после смены правил биржи). */
    static Map<String, String> facts(String brand, int era) {
        Map<String, String> f = new HashMap<>();
        switch (brand) {
            case "kremen" -> {
                f.put("rule", "Отказаться от товара, купленного дистанционно, можно в течение 7 дней после получения; деньги "
                        + "возвращаются не позднее 10 дней со дня требования.");
                f.put("term", "10 дней");
            }
            case "draupnir" -> {
                f.put("rule", "Об операции без вашего согласия сообщите не позднее дня, следующего за днём уведомления; банк "
                        + "рассматривает заявление 30 дней, по трансграничной операции — 60 дней.");
                f.put("term", "30 дней");
            }
            case "grotti" -> {
                f.put("rule", era == 0
                        ? "Покупатель в сделке P2P оплачивает рубли за 15 минут; рубли напрямую на биржу не принимаются."
                        : era == 1
                        ? "Покупатель в сделке P2P оплачивает рубли за 15 минут; с 01.12.2026 рубли можно внести напрямую "
                        + "после теста на квалификацию, лимит без квалификации — 600 000 ₽ в год."
                        : "Покупатель в сделке P2P оплачивает рубли за 15 минут; с 01.07.2027 в P2P доступны также доллары и "
                        + "евро через банки продавца; рубли напрямую — после теста, лимит без квалификации — 600 000 ₽ в год.");
                f.put("term", "15 минут");
            }
            case "vigrid" -> {
                f.put("rule", "Виды санкций: предупреждение, блокировка чата, запрет рейтинговых матчей, временная и постоянная "
                        + "блокировка, блокировка платежей; временную блокировку можно обжаловать один раз.");
                f.put("term", "14 дней");
            }
            case "odin" -> {
                f.put("rule", "Счёт покупателя оплачивается в течение 7 дней после торгов; комитент получает выплату не "
                        + "позднее 35 дней после продажи.");
                f.put("term", "35 дней");
            }
            case "nine" -> {
                f.put("rule", "Билет возвращается до начала матча; при переносе матча билет действует на новую дату, "
                        + "сервисный сбор не возвращается.");
                f.put("term", "до начала матча");
            }
            case "svartalfheim" -> {
                f.put("rule", "Подписку можно отменить в любой момент — доступ сохранится до конца оплаченного периода; код "
                        + "активируется один раз до срока на карте.");
                f.put("term", "до конца периода");
            }
            default -> {
                f.put("rule", "Массовый сбой разбирается третьей линией; ответ — всем, кто обратился.");
                f.put("term", "до устранения");
            }
        }
        return f;
    }

    private static final String[] INTRO = {
            "[В этой статье|Здесь|Ниже] [рассказываем|объясняем], [что делать|как поступить], если {topic}.",
            "[Коротко|Если коротко]: {topic} — [частый вопрос|частая ситуация], и решается она [обычно быстро|в несколько шагов]."};
    private static final String[] STEPS = {
            "1. [Откройте|Зайдите в] раздел «{section}» [в приложении|на сайте]. 2. [Найдите|Выберите] [нужный заказ|нужную "
                    + "операцию|нужную запись] по номеру. 3. [Нажмите|Выберите] «{action}». 4. [Дождитесь|Проверьте] [уведомления|статуса].",
            "[Сначала|Для начала] [проверьте|посмотрите] статус в разделе «{section}». [Если статус не изменился|Если ничего не "
                    + "изменилось] за {term}, [напишите нам|обратитесь в поддержку] и укажите номер."};
    private static final String[] NOTE = {
            "[Важно|Обратите внимание]: {rule}",
            "{rule} [Это правило|Этот срок] [действует для всех|одинаков для всех] [клиентов|покупателей|пользователей]."};
    private static final String[] TAIL = {
            "Если [статья не помогла|вопрос остался], [напишите нам|обратитесь в поддержку] — [ответим|поможем] [в рабочее время|как можно скорее].",
            "[Остались вопросы|Не получилось]? [Напишите|Позвоните] нам, указав номер [заказа|операции|обращения] — так мы [быстрее найдём|быстрее разберёмся]."};
    private static final String[] FILL = {
            "[Мы|Команда поддержки] [регулярно обновляем|дополняем] эту статью [по вопросам клиентов|по обращениям]. ",
            "[Чтобы ответ был быстрым|Чтобы мы ответили быстрее], [приложите|укажите] номер и дату. ",
            "[Номер|Ключ] [заказа|операции|сделки] — в [письме|уведомлении|истории] [после оформления|после оплаты]. ",
            "[Проверьте|Сверьте] [данные|реквизиты] перед [отправкой|подтверждением]. ",
            "[Ответ|Решение] приходит [на почту|в приложение], указанную при регистрации. "};

    private static final String[] INTRO_EN = {"[This article explains|Here we explain] what to do if {topic}."};
    private static final String[] STEPS_EN = {"1. Open «{section}» in the app. 2. Find the [item|purchase] by its number. 3. Choose «{action}»."};
    private static final String[] TAIL_EN = {"[Still need help|Did not work]? Contact support and include the number."};

    public Kb(Catalog cat, long seed) {
        RandomStreams.Stream st = new RandomStreams(seed).stream("center.kb");
        int id = 0;
        int macroId = 0;
        for (Catalog.Category c : cat.categories) {
            if (c.parent() < 0) continue;
            Catalog.Brand b = cat.brands.get(c.brand());
            if (b.partner()) continue;
            Rng r = st.at(c.id());
            int n = 6 + r.nextInt(4);
            boolean grotti = b.code().equals("grotti");
            for (int a = 0; a < n; a++) {
                id++;
                String title = title(c, a, r);
                LocalDate from = Catalog.START.minusDays(30 + r.nextInt(400));
                // версии: у биржи — по правилам; у прочих — иногда правка текста
                List<LocalDate> cuts = new ArrayList<>();
                if (grotti && (c.top().equals("rubles") || c.top().equals("p2p") || (a == 0))) {
                    cuts.add(RULES_1);
                    cuts.add(RULES_2);
                } else if (r.chance(0.18)) {
                    cuts.add(LocalDate.of(2026, 1, 15).plusDays(r.nextInt(560)));
                }
                boolean stale = grotti && staleArticle < 0 && c.code().equals("rubles.limits") && a == 0;
                if (stale) {
                    staleArticle = id;
                    cuts.clear();
                }
                LocalDate vFrom = from;
                for (int v = 0; v <= cuts.size(); v++) {
                    LocalDate vTo = v < cuts.size() ? cuts.get(v) : null;
                    int era = !grotti ? 0 : vFrom.isBefore(RULES_1) ? 0 : vFrom.isBefore(RULES_2) ? 1 : 2;
                    String body = body(c, b.code(), era, st.at(id, v + 1), false);
                    articles.add(new Article(id, v + 1, b.idx(), c.id(), "ru", title, body, vFrom, vTo, stale));
                    vFrom = vTo;
                }
                articlesByCategory.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(id);
                if (b.code().equals("vigrid") && a < 3) {
                    id++;
                    articles.add(new Article(id, 1, b.idx(), c.id(), "en", c.nameEn() + (a == 0 ? "" : ": " + (a == 1 ? "FAQ" : "rules")),
                            body(c, b.code(), 0, st.at(id, 1), true), from, null, false));
                    articlesByCategory.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(id);
                }
            }
            // макросы: подтверждение, решение, закрытие (+ английские у игры)
            String[][] kinds = {{"Подтверждение", "[Здравствуйте|Добрый день], {имя}! [Получили|Приняли] ваше обращение № {номер}. [Ответим|Вернёмся с ответом] в течение {срок}."},
                    {"Решение", "{имя}, [проверили|разобрались]: {решение} [Подробнее|Подробности] — в статье «{статья}». [Если вопрос останется|Если что-то не так] — ответьте на это письмо."},
                    {"Закрытие", "{имя}, [рады, что вопрос решён|спасибо за обращение]. [Оцените, пожалуйста, ответ|Будем благодарны за оценку] — это займёт минуту."}};
            int firstArticle = articlesByCategory.get(c.id()).getFirst();
            for (int k = 0; k < kinds.length; k++) {
                macroId++;
                Rng mr = st.at(c.id(), 1000 + k);
                String body = Grammar.expand(kinds[k][1], null, mr);
                boolean v2 = k == 1 && mr.chance(0.12);
                LocalDate cut = LocalDate.of(2026, 3, 1).plusDays(mr.nextInt(400));
                if (grotti && k == 1 && c.top().equals("rubles")) {
                    v2 = !c.code().equals("rubles.limits");
                    cut = RULES_1;
                }
                Macro m1 = new Macro(macroId, b.idx(), c.id(), c.nameRu() + ": " + kinds[k][0].toLowerCase(), body, "ru", 1,
                        Catalog.START.minusDays(60), v2 ? cut : null, firstArticle);
                macros.add(m1);
                macrosByCategory.computeIfAbsent(c.id(), x -> new ArrayList<>()).add(m1);
                if (v2) {
                    macroId++;
                    Macro m2 = new Macro(macroId, b.idx(), c.id(), m1.title() + " (новая редакция)",
                            Grammar.expand(kinds[k][1], null, st.at(c.id(), 2000 + k)), "ru", 2, cut, null, firstArticle);
                    macros.add(m2);
                    macrosByCategory.get(c.id()).add(m2);
                }
            }
            if (b.code().equals("vigrid")) {
                macroId++;
                Macro en = new Macro(macroId, b.idx(), c.id(), c.nameEn() + ": reply", "Hi {имя}, thanks for contacting us about "
                        + c.nameEn().toLowerCase() + ". {решение} See «{статья}».", "en", 1, Catalog.START.minusDays(60), null, firstArticle);
                macros.add(en);
                macrosByCategory.get(c.id()).add(en);
            }
        }
    }

    private static String title(Catalog.Category c, int a, Rng r) {
        String[] t = {c.nameRu(), c.nameRu() + ": что делать", "Как [решить вопрос|поступить]: " + c.nameRu().toLowerCase(),
                c.nameRu() + " — [частые вопросы|вопросы и ответы]", c.nameRu() + ": сроки и правила",
                c.nameRu() + ": пошагово", c.nameRu() + " — [если не получилось|если что-то пошло не так]",
                c.nameRu() + ": [нюансы|особые случаи]", c.nameRu() + ": [для новых клиентов|для начинающих]"};
        return Grammar.expand(t[a % t.length], null, r);
    }

    /** Текст статьи ≈ 2,5 тыс. знаков: введение, шаги, правило бренда, примечания, концовка. */
    static String body(Catalog.Category c, String brand, int era, Rng r, boolean en) {
        Map<String, String> s = facts(brand, era);
        s.put("topic", (en ? c.nameEn() : c.nameRu()).toLowerCase());
        s.put("section", en ? "Help" : c.top().equals("account") ? "Профиль" : "Мои " + (brand.equals("draupnir") ? "операции" : "заказы"));
        s.put("action", en ? "Contact support" : "Сообщить о проблеме");
        StringBuilder sb = new StringBuilder();
        if (en) {
            sb.append(Grammar.expand(INTRO_EN[0], s, r)).append(' ').append(Grammar.expand(STEPS_EN[0], s, r)).append(' ');
            for (int i = 0; i < 6; i++) sb.append(Grammar.expand("[Please|Kindly] [check|verify] the [details|number] [before|after] [paying|contacting us]. ", s, r));
            sb.append(Grammar.expand(TAIL_EN[0], s, r));
            return sb.toString();
        }
        sb.append(Grammar.expand(INTRO[r.nextInt(INTRO.length)], s, r)).append(' ');
        sb.append(Grammar.expand(STEPS[r.nextInt(STEPS.length)], s, r)).append(' ');
        sb.append(Grammar.expand(NOTE[r.nextInt(NOTE.length)], s, r)).append(' ');
        int target = 2000 + r.nextInt(1000);
        while (sb.length() < target) sb.append(Grammar.expand(FILL[r.nextInt(FILL.length)], s, r));
        sb.append(Grammar.expand(TAIL[r.nextInt(TAIL.length)], s, r));
        return sb.toString();
    }

    /** Версия статьи на день (последняя, начавшая действовать). */
    public int version(int article, LocalDate day) {
        int best = 1;
        for (Article a : articles) {
            if (a.id() != article) continue;
            if (!a.from().isAfter(day)) best = Math.max(best, a.version());
        }
        return best;
    }
}
