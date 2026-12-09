package io.hammerhall.data.sup.center;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Справочники центра «Фенсалир» — одни во всех профилях: бренды, площадки, очереди, дерево тем, политики SLA. Всё —
 * константы генератора (выдуманный центр обслуживания мира по поручению брендов).
 */
public final class Catalog {
    /** Бренд: код, название, домен, набор, с какого дня обслуживается, 2-я линия. */
    public record Brand(int idx, String code, String name, boolean partner, String domain, String dataset,
                        LocalDate since, String secondLine, double share) {
        public String supportEmail() {
            return "help@" + domain;
        }
    }

    public record Site(int id, String code, String name, String cityName, String zone, String lines) {
    }

    /** Очередь; {@code live} — звонки и чаты (интервалы по 15 минут). */
    public record Queue(int id, String code, int brand, int line, String channel, String language, String skill,
                        String calendar, int site) {
        public boolean live() {
            return channel.equals("phone") || channel.equals("chat");
        }
    }

    /**
     * Тема: бренд, родитель (−1 у верхнего уровня), код (родитель.тема), названия, приоритет по умолчанию, очередь
     * по умолчанию (−1 у верхнего уровня), вид SLA ({@code all}, {@code fraud}, {@code dispute}, {@code pd_request}),
     * куда идёт (L1 по каналу, L2 бренда, PD, юристы, L3).
     */
    public record Category(int id, int brand, int parent, String code, String nameRu, String nameEn, int priority,
                           int queue, String sla, String route) {
        public String leaf() {
            int d = code.indexOf('.');
            return d < 0 ? code : code.substring(d + 1);
        }

        public String top() {
            int d = code.indexOf('.');
            return d < 0 ? code : code.substring(0, d);
        }
    }

    public record SlaPolicy(int id, int brand, String appliesTo, int priority, int metric, int targetMin, String calendar,
                            String pauses, LocalDate from, LocalDate to) {
    }

    public static final int URGENT = 0, HIGH = 1, NORMAL = 2, LOW = 3;
    public static final String[] PRIO = {"urgent", "high", "normal", "low"};
    public static final int FIRST_REPLY = 0, NEXT_REPLY = 1, REQUESTER_WAIT = 2, AGENT_WORK = 3, RESOLUTION = 4;
    public static final String[] L1_CHANNELS = {"phone", "chat", "email", "app", "messenger", "form"};
    /** Календари: 2-я линия (08–22 по Москве), юристы и запросы ПД (09–18), 2-я линия Новосибирска (08–22 МСК+4). */
    public static final String CAL_L2 = "msk_8_22", CAL_LEGAL = "msk_9_18", CAL_NSK = "nsk_8_22";

    public final List<Brand> brands = new ArrayList<>();
    public final List<Site> sites = new ArrayList<>();
    public final List<Queue> queues = new ArrayList<>();
    public final List<Category> categories = new ArrayList<>();
    public final List<SlaPolicy> sla = new ArrayList<>();
    public final Map<String, Integer> brandIdx = new HashMap<>();
    public final Map<String, Queue> queueByCode = new HashMap<>();
    /** Тема по «бренд/код». */
    public final Map<String, Category> categoryByCode = new HashMap<>();

    public static final LocalDate START = LocalDate.of(2025, 10, 1);
    /** Новые цели чата и почты после запуска нового бота (01.03.2027). */
    public static final LocalDate NEW_BOT = LocalDate.of(2027, 3, 1);

    private static final String[][] BRANDS = {
            // code, name, kind, domain, dataset, since, second line, share of tickets
            {"kremen", "Кременъ", "brand", "kremen.example", "sto-data-v1", "2025-10-01", "возвраты и претензии", "0.31"},
            {"draupnir", "Драупнир", "brand", "draupnir.example", "bnk-data-v1", "2025-10-01", "споры и антифрод", "0.18"},
            {"grotti", "Гротти", "brand", "grotti.example", "crp-data-v1", "2025-10-01", "P2P и проверка личности", "0.15"},
            {"vigrid", "Вигрид", "brand", "vigrid.example", "gam-data-v1", "2025-10-01", "апелляции", "0.09"},
            {"odin", "Дом Одина", "brand", "odin.example", "auc-data-v1", "2025-10-01", "расчёты", "0.09"},
            {"nine", "Девять миров", "brand", "nineworlds.example", "spt-data-v1", "2025-10-01", null, "0.07"},
            {"svartalfheim", "Свартальвхейм", "brand", "svartalfheim.example", "mov-data-v1", "2025-10-01", null, "0.05"},
            {"hvergelmir", "Хвергельмир", "partner", "hvergelmir.example", "net-data-v1", "2025-10-01", null, "0"},
    };

    /**
     * Дерево тем: строка — тема верхнего уровня «код|Название|Name» и подтемы через «;» —
     * «код|Название|Name|приоритет|куда[|вид SLA]». Куда: l1 — по каналу, l2:очередь, pd, legal, l3.
     */
    private static final Map<String, String[]> TOPICS = new LinkedHashMap<>();

    static {
        String account = "account|Учётная запись|Account: login|Не могу войти|Cannot sign in|normal|l1; contacts|Смена контактов|Change of contacts|low|l1; "
                + "pd|Запрос по персональным данным|Personal data request|normal|pd|pd_request; delete|Удаление данных|Data deletion|normal|pd|pd_request; "
                + "merge|Объединить учётные записи|Merge accounts|low|l1; security|Подозрительная активность|Suspicious activity|high|l1";
        String other = "other|Прочее|Other: feedback|Отзыв о сервисе|Feedback|low|l1; complaint|Жалоба на оператора|Complaint about an agent|normal|l1; "
                + "spam|Спам|Spam|low|l1; autoreply|Автоответ|Auto-reply|low|l1; thanks|Благодарность|Thanks|low|l1; partnership|Сотрудничество|Partnership|low|l1";
        TOPICS.put("kremen", new String[]{
                "delivery|Доставка|Delivery: late|Опоздание доставки|Late delivery|normal|l1; where|Где заказ|Where is my order|normal|l1; "
                        + "lost|Посылка потеряна|Lost parcel|high|l2:kremen_l2_returns; returned|Посылка вернулась отправителю|Parcel returned to sender|normal|l1; "
                        + "address|Смена адреса доставки|Change delivery address|normal|l1; damaged|Товар повреждён при доставке|Damaged in transit|normal|l2:kremen_l2_returns; "
                        + "pickup|Пункт выдачи|Pickup point|low|l1; courier|Курьер не приехал|Courier did not come|normal|l1",
                "payment|Оплата|Payment: failed|Оплата не прошла|Payment failed|normal|l1; double|Двойное списание|Double charge|high|l1; "
                        + "refund_wait|Возврат денег не пришёл|Refund not received|normal|l2:kremen_l2_returns; installments|Рассрочка|Instalments|low|l1; "
                        + "receipt|Чек|Receipt|low|l1; promo|Промокод не сработал|Promo code|low|l1",
                "orders|Заказ|Order: cancel|Отменить заказ|Cancel order|normal|l1; cancelled|Заказ отменён магазином|Order cancelled by the store|normal|l1; "
                        + "change|Изменить заказ|Change order|low|l1; status|Статус заказа|Order status|low|l1; seller|Вопрос продавцу маркетплейса|Marketplace seller|low|l1",
                "returns|Возвраты|Returns: how|Как вернуть товар|How to return|low|l1; not_refunded|Деньги за возврат не пришли|Return not refunded|normal|l2:kremen_l2_returns; "
                        + "rejected|Возврат отклонён|Return rejected|normal|l2:kremen_l2_returns; claim|Претензия|Formal claim|high|legal",
                "warranty|Гарантия|Warranty: repair|Ремонт|Repair|normal|l1; defect|Брак|Defect|normal|l2:kremen_l2_returns; service|Сервисный центр|Service centre|low|l1",
                "codes|Коды подписки|Subscription codes: not_accepted|Код не принят|Code not accepted|normal|l1; lost_code|Код потерян|Lost code|low|l1; "
                        + "how|Как активировать код|How to activate|low|l1",
                "product|Товары|Products: question|Вопрос о товаре|Product question|low|l1; stock|Наличие|Availability|low|l1; price|Цена изменилась|Price changed|low|l1",
                "site|Сайт и приложение|Website and app: down|Сайт или приложение не работает|Site or app down|high|l1; slow|Сайт тормозит|Site is slow|normal|l1",
                account, other});
        TOPICS.put("draupnir", new String[]{
                "cards|Карты|Cards: declined_fraud|Операция отклонена антифродом|Declined by fraud control|urgent|l2:draupnir_l2_fraud|fraud; "
                        + "blocked|Карта заблокирована|Card blocked|high|l1; limit|Превышен лимит|Limit exceeded|normal|l1; expired|Срок карты истёк|Card expired|normal|l1; "
                        + "funds|Недостаточно средств|Insufficient funds|low|l1; lost|Утеря или кража карты|Lost or stolen card|urgent|l1; reissue|Перевыпуск карты|Card reissue|low|l1",
                "fraud|Антифрод|Fraud control: suspend|Перевод приостановлен|Transfer suspended|urgent|l2:draupnir_l2_fraud|fraud; "
                        + "refuse|Перевод отклонён антифродом|Transfer refused|high|l2:draupnir_l2_fraud|fraud; unauthorized|Операция без согласия|Unauthorised operation|urgent|l2:draupnir_l2_fraud|fraud; "
                        + "social|Звонили мошенники|Scam call|high|l1",
                "disputes|Споры|Disputes: flight|Рейс отменён или задержан — спор по оплате|Cancelled or delayed flight dispute|normal|l2:draupnir_l2_disputes|dispute; "
                        + "not_delivered|Товар не доставлен — спор|Goods not delivered|normal|l2:draupnir_l2_disputes|dispute; "
                        + "double|Двойное списание — спор|Double charge dispute|normal|l2:draupnir_l2_disputes|dispute; "
                        + "late_refund|Поздний возврат — спор|Late refund dispute|normal|l2:draupnir_l2_disputes|dispute",
                "access|Вход|Sign-in: blocked|Вход заблокирован|Sign-in blocked|high|l1; password|Пароль|Password|normal|l1; device|Новое устройство|New device|normal|l1",
                "accounts|Счета и вклады|Accounts: statement|Выписка|Statement|low|l1; deposit|Вклад|Deposit|low|l1; loan|Кредит|Loan|normal|l1; "
                        + "cashback|Кешбэк|Cashback|low|l1; currency|Валюта|Currency|low|l1",
                "transfers|Переводы|Transfers: sbp|Перевод СБП|Fast payments|normal|l1; abroad|Перевод за рубеж|Transfer abroad|normal|l1; "
                        + "wrong|Ошибочный перевод|Wrong transfer|high|l1",
                "site|Приложение банка|Bank app: down|Приложение не работает|App down|high|l1",
                account, other});
        TOPICS.put("grotti", new String[]{
                "kyc|Проверка личности|Verification: rejected|Проверка не пройдена|Verification failed|normal|l2:grotti_l2_kyc; "
                        + "pending|Проверка затянулась|Verification pending|normal|l2:grotti_l2_kyc; levels|Уровни проверки|Levels|low|l1",
                "p2p|P2P|P2P: dispute|Спор по сделке P2P|P2P dispute|high|l2:grotti_l2_p2p; not_paid|Рубли не пришли|Fiat not received|high|l2:grotti_l2_p2p; "
                        + "not_released|Монеты не отпущены|Coins not released|high|l2:grotti_l2_p2p; merchant|Жалоба на мерчанта|Merchant complaint|normal|l2:grotti_l2_p2p; "
                        + "fx|Доллары и евро в P2P|USD and EUR in P2P|low|l1",
                "withdrawals|Выводы|Withdrawals: rejected|Вывод отклонён|Withdrawal rejected|normal|l1; pending|Вывод ждёт|Withdrawal pending|normal|l1; "
                        + "fee|Комиссия вывода|Withdrawal fee|low|l1; address|Не тот адрес|Wrong address|high|l1",
                "deposits|Депозиты|Deposits: waiting|Депозит не зачислен|Deposit not credited|normal|l1; wrong_network|Не та сеть|Wrong network|high|l1",
                "rubles|Рубли|Rubles: rejected|Рублёвый перевод отклонён|Ruble transfer rejected|normal|l1; limits|Лимиты|Limits|low|l1; "
                        + "test|Тест на квалификацию|Qualification test|low|l1",
                "aml|Блокировки|Blocks: blocked|Счёт заблокирован|Account blocked|high|l2:grotti_l2_kyc; source|Источник средств|Source of funds|normal|l2:grotti_l2_kyc",
                "trading|Торги|Trading: order|Заявка не исполнилась|Order not filled|normal|l1; fee|Комиссия торгов|Trading fee|low|l1",
                account, other});
        TOPICS.put("vigrid", new String[]{
                "purchases|Покупки|Purchases: failed|Покупка не прошла|Purchase failed|normal|l1; refund|Возврат покупки|Refund|normal|l1; "
                        + "chargeback|Оспаривание платежа|Chargeback|high|l1; missing|Руны не начислены|Runes not credited|normal|l1",
                "sanctions|Санкции|Sanctions: appeal|Апелляция блокировки|Ban appeal|normal|l2:vigrid_l2_appeals; ban_question|Почему блокировка|Why banned|normal|l1; "
                        + "chat_mute|Блокировка чата|Chat mute|low|l1",
                "cheaters|Честная игра|Fair play: report|Жалоба на читера|Cheater report|low|l1; toxic|Оскорбления|Abuse|low|l1",
                "tech|Техника|Technical: outage|Сбой региона|Region outage|high|l1; lag|Задержки|Lag|normal|l1; crash|Вылеты|Crashes|normal|l1",
                "game|Игра|Game: how|Как играть|How to play|low|l1; nick|Смена ника|Nickname change|low|l1; link|Привязка «Свартальвхейма»|Cinema link|low|l1",
                account, other});
        TOPICS.put("odin", new String[]{
                "registration|Регистрация на торги|Sale registration: rejected|Отказ в регистрации|Registration rejected|normal|l1; "
                        + "limit|Лимит ставок|Bid limit|low|l1; deposit|Депозит участника|Deposit|low|l1",
                "invoices|Счета|Invoices: overdue|Просрочен счёт|Overdue invoice|normal|l2:odin_l2_settlements; question|Вопрос по счёту|Invoice question|low|l1; "
                        + "premium|Премия покупателя|Buyer premium|low|l1",
                "payments|Платежи|Payments: failed|Платёж не прошёл|Payment failed|normal|l1; refund|Возврат платежа|Refund|normal|l1",
                "settlements|Расчёты с комитентами|Consignor settlements: late|Выплата задерживается|Late payout|normal|l2:odin_l2_settlements; "
                        + "report|Отчёт комитенту|Consignor report|low|l2:odin_l2_settlements",
                "consign|Оценка и приём вещей|Consignment: valuation|Оценка вещи|Valuation|low|l1; consign|Сдать вещь на торги|Consign an item|low|l1; "
                        + "provenance|Происхождение вещи|Provenance|low|l1",
                "notifications|Уведомления|Notifications: not_delivered|Письмо не пришло|Message not delivered|low|l1",
                account, other});
        TOPICS.put("nine", new String[]{
                "tickets|Билеты|Tickets: declined|Оплата билета отклонена|Ticket payment declined|normal|l1; refund|Возврат билета|Ticket refund|normal|l1; "
                        + "how|Как купить билет|How to buy|low|l1; season|Абонемент|Season ticket|low|l1",
                "schedule|Календарь|Fixtures: postponed|Матч перенесён|Match postponed|normal|l1; weather|Погода и перенос|Weather|normal|l1",
                "entry|Вход на стадион|Stadium entry: invalid|Билет не прошёл|Ticket invalid|high|l1; wrong_match|Не тот матч|Wrong match|high|l1; "
                        + "duplicate|Повторный проход|Duplicate entry|high|l1",
                "broadcast|Трансляции|Broadcasts: not_playing|Эфир не идёт|Stream not playing|high|l1; quality|Качество эфира|Stream quality|normal|l1",
                "fancard|Карта болельщика|Fan card: card|Карта болельщика|Fan card|low|l1",
                account, other});
        TOPICS.put("svartalfheim", new String[]{
                "payments|Оплата|Payments: failed|Оплата не прошла|Payment failed|normal|l1; refund|Возврат|Refund|normal|l1; double|Двойное списание|Double charge|high|l1",
                "subscription|Подписка|Subscription: cancelled|Подписка отменилась|Subscription cancelled|normal|l1; cancel_how|Как отменить подписку|How to cancel|low|l1; "
                        + "plan|Тариф|Plan|low|l1",
                "codes|Коды|Codes: not_accepted|Код не принят|Code not accepted|normal|l1; expired|Код просрочен|Code expired|normal|l1",
                "playback|Воспроизведение|Playback: not_playing|Не воспроизводится|Not playing|high|l1; quality|Качество видео|Video quality|normal|l1; "
                        + "devices|Устройства|Devices|low|l1",
                account, other});
        TOPICS.put("hvergelmir", new String[]{
                "incident|Инцидент партнёра|Partner incident: problem|Проблема: массовый сбой|Problem: mass outage|urgent|l3; edge|Ошибки на краю сети|Edge errors|high|l3"});
    }

    public Catalog() {
        for (String[] b : BRANDS) {
            Brand br = new Brand(brands.size(), b[0], b[1], b[2].equals("partner"), b[3], b[4], LocalDate.parse(b[5]), b[6],
                    Double.parseDouble(b[7]));
            brandIdx.put(br.code(), br.idx());
            brands.add(br);
        }
        sites.add(new Site(1, "msk", "Москва", "Москва", "Europe/Moscow", "1,2"));
        sites.add(new Site(2, "kzn", "Казань", "Казань", "Europe/Moscow", "1"));
        sites.add(new Site(3, "nsk", "Новосибирск", "Новосибирск", "Asia/Novosibirsk", "1,2"));
        sites.add(new Site(4, "remote", "Удалённые", null, "Europe/Moscow", "1"));
        queues();
        categories();
        sla();
    }

    private void queue(String code, String brand, int line, String channel, String lang, String calendar, int site) {
        Queue q = new Queue(queues.size() + 1, code, brandIdx.get(brand), line, channel, lang, code.replace('_', '.'), calendar, site);
        queues.add(q);
        queueByCode.put(code, q);
    }

    private void queues() {
        for (Brand b : brands) {
            if (b.partner()) continue;
            for (String ch : L1_CHANNELS) queue(b.code() + "_" + ch, b.code(), 1, ch, "ru", "24x7", ch.equals("phone") ? 1 : 2);
            if (b.code().equals("vigrid")) {
                for (String ch : new String[]{"chat", "email", "app"}) queue("vigrid_" + ch + "_en", "vigrid", 1, ch, "en", "24x7", 3);
            }
        }
        queue("kremen_l2_returns", "kremen", 2, "email", "ru", CAL_L2, 1);
        queue("draupnir_l2_disputes", "draupnir", 2, "email", "ru", CAL_L2, 1);
        queue("draupnir_l2_fraud", "draupnir", 2, "phone", "ru", "24x7", 1);
        queue("grotti_l2_p2p", "grotti", 2, "chat", "ru", "24x7", 1);
        queue("grotti_l2_kyc", "grotti", 2, "email", "ru", CAL_NSK, 3);
        queue("vigrid_l2_appeals", "vigrid", 2, "email", "ru", CAL_L2, 3);
        queue("odin_l2_settlements", "odin", 2, "email", "ru", CAL_L2, 1);
        queue("hvergelmir_l3_problems", "hvergelmir", 3, "email", "ru", "24x7", 1);
        for (Brand b : brands) if (!b.partner()) queue(b.code() + "_pd", b.code(), 2, "email", "ru", CAL_LEGAL, 1);
        queue("kremen_legal", "kremen", 2, "email", "ru", CAL_LEGAL, 1);
        queue("draupnir_legal", "draupnir", 2, "email", "ru", CAL_LEGAL, 1);
    }

    private static int prio(String p) {
        for (int i = 0; i < PRIO.length; i++) if (PRIO[i].equals(p)) return i;
        throw new IllegalArgumentException("приоритет " + p);
    }

    private void categories() {
        for (Map.Entry<String, String[]> e : TOPICS.entrySet()) {
            int b = brandIdx.get(e.getKey());
            for (String topic : e.getValue()) {
                int colon = topic.indexOf(": ");
                String[] head = topic.substring(0, colon).split("\\|");
                Category top = new Category(categories.size() + 1, b, -1, head[0], head[1], head[2], NORMAL, -1, "all", "l1");
                categories.add(top);
                categoryByCode.put(e.getKey() + "/" + top.code(), top);
                List<Category> subs = new ArrayList<>();
                for (String sub : topic.substring(colon + 2).split("; ")) {
                    String[] f = sub.split("\\|");
                    String route = f[4];
                    String slaKind = f.length > 5 ? f[5] : "all";
                    Queue q = defaultQueue(e.getKey(), route);
                    Category c = new Category(categories.size() + 1 + subs.size(), b, top.id(), head[0] + "." + f[0], f[1], f[2],
                            prio(f[3]), q.id(), slaKind, route);
                    subs.add(c);
                }
                for (Category c : subs) {
                    categories.add(c);
                    categoryByCode.put(e.getKey() + "/" + c.code(), c);
                }
            }
        }
    }

    private Queue defaultQueue(String brand, String route) {
        if (route.startsWith("l2:")) return queueByCode.get(route.substring(3));
        return switch (route) {
            case "pd" -> queueByCode.get(brand + "_pd");
            case "legal" -> queueByCode.get(brand + "_legal");
            case "l3" -> queueByCode.get("hvergelmir_l3_problems");
            default -> queueByCode.get(brand + "_email");
        };
    }

    /** Цели SLA, минут: [приоритет][метрика]; срочные и высокие — круглосуточно, прочие — в часах 2-й линии. */
    static final int[][] TARGET = {
            {15, 30, 4320, 240, 240},
            {60, 120, 4320, 1440, 1440},
            {480, 960, 4320, 2520, 2520},
            {2520, 3360, 10080, 4200, 4200}};

    private void sla() {
        for (Brand b : brands) {
            for (int p = 0; p < 4; p++) {
                for (int m = 0; m < 5; m++) {
                    String cal = p <= HIGH || m == REQUESTER_WAIT ? null : CAL_L2;
                    String pauses = m == REQUESTER_WAIT ? null : m == AGENT_WORK ? "pending+on_hold" : m == RESOLUTION ? "pending" : null;
                    int target = TARGET[p][m];
                    boolean live = m == FIRST_REPLY && (p == NORMAL || p == LOW) && !b.partner();
                    if (live) {
                        // после нового бота (01.03.2027) — первый ответ по обычным быстрее
                        sla.add(new SlaPolicy(sla.size() + 1, b.idx(), "all", p, m, target, cal, pauses, START, NEW_BOT));
                        sla.add(new SlaPolicy(sla.size() + 1, b.idx(), "all", p, m, target * 3 / 4, cal, pauses, NEW_BOT, null));
                    } else {
                        sla.add(new SlaPolicy(sla.size() + 1, b.idx(), "all", p, m, target, cal, pauses, START, null));
                    }
                }
            }
        }
        int dr = brandIdx.get("draupnir");
        sla.add(new SlaPolicy(sla.size() + 1, dr, "fraud", URGENT, FIRST_REPLY, 5, null, null, START, null));
        sla.add(new SlaPolicy(sla.size() + 1, dr, "fraud", HIGH, FIRST_REPLY, 15, null, null, START, null));
        for (int p = HIGH; p <= LOW; p++) {
            sla.add(new SlaPolicy(sla.size() + 1, dr, "dispute", p, RESOLUTION, 30 * 1440, null, "pending", START, null));
        }
        for (Brand b : brands) {
            if (b.partner()) continue;
            // 152-ФЗ, ст. 20: 10 рабочих дней (по 9 часов 09–18)
            sla.add(new SlaPolicy(sla.size() + 1, b.idx(), "pd_request", NORMAL, RESOLUTION, 10 * 540, CAL_LEGAL, null, START, null));
        }
    }

    public Brand brand(String code) {
        return brands.get(brandIdx.get(code));
    }

    public Category category(String brand, String code) {
        Category c = categoryByCode.get(brand + "/" + code);
        if (c == null) throw new IllegalArgumentException("нет темы " + brand + "/" + code);
        return c;
    }

    public Queue queue(String code) {
        Queue q = queueByCode.get(code);
        if (q == null) throw new IllegalArgumentException("нет очереди " + code);
        return q;
    }

    /** Очередь 1-й линии бренда для канала (у игры — английская по языку). */
    public Queue l1(int brand, String channel, String lang) {
        String b = brands.get(brand).code();
        if (b.equals("hvergelmir")) return queue("hvergelmir_l3_problems");
        if (lang.equals("en") && b.equals("vigrid")) {
            String ch = channel.equals("chat") ? "chat" : channel.equals("app") ? "app" : "email";
            return queue("vigrid_" + ch + "_en");
        }
        return queue(b + "_" + channel);
    }

    /** Политика SLA для заявки: вид, приоритет, метрика на день. */
    public SlaPolicy policy(int brand, String appliesTo, int priority, int metric, LocalDate day) {
        SlaPolicy any = null;
        for (SlaPolicy p : sla) {
            if (p.brand() != brand || p.metric() != metric || p.priority() != priority) continue;
            if (day.isBefore(p.from()) || (p.to() != null && !day.isBefore(p.to()))) continue;
            if (p.appliesTo().equals(appliesTo)) return p;
            if (p.appliesTo().equals("all")) any = p;
        }
        return any;
    }
}
