package io.hammerhall.data.mov.site;

import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;

import java.time.LocalDate;
import java.time.MonthDay;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Активация кодов магазина «Кременъ» ({@link StoreCodes}): кто и когда вводит код, чем кончается попытка. Как в жизни:
 * приставку активируют почти все и сразу (≈ 90 % за 14 дней), подарочную карту — чаще получатель подарка и после
 * праздника (≈ 80 % за 60 дней), код акции «Телевизор + 3 месяца» — немногие (≈ 30 % за 30 дней); прочие коды не
 * активируют. Активирует новый пользователь (канал {@code partner}) — регистрируется на приставке или на сайте за
 * минуты до ввода кода. Если это сам покупатель — у пользователя его пол, год рождения и город (покупатель активирует
 * не больше одного кода — следующий он дарит); иначе — получатель подарка, чаще в городе покупателя.
 *
 * <p>Попытки ({@code activation_attempts}): удачная — та же, что активация; опечатка перед удачной; повтор своего кода и
 * чужой повтор (код с фотографии карты) — «уже использован»; код, погашенный возвратом товара, — «погашен»; ввод после
 * срока — «просрочен»; изредка — перебор выдуманных кодов. Швы малой долей: погашенный код всё же принят (≈ 0,5 %
 * активаций), покупатель-активатор — в другом городе (≈ 1 %, переехал).
 *
 * <p>Случайность — от кода (не от {@code id} магазина), доля кодов профиля — та же, что доля аудитории. Решения не
 * зависят от среза: продление окна добавляет события, не меняя прежних.
 */
final class Activations {
    static final byte OK = 0, UNKNOWN = 1, USED = 2, CANCELLED = 3, EXPIRED = 4;
    static final String[] RESULTS = SiteSchema.ATTEMPT_RESULTS;
    static final String BOX_MODEL = "Svartalfheim Box", BOX_PRO_MODEL = "Svartalfheim Box Pro";

    // ---------------------------------------------------------------- модель (по виду кода: приставка, карта, акция)
    /** Доля активированных в срок и срок, дней. */
    static final double[] P_ACT = {0.90, 0.80, 0.30};
    static final int[] WITHIN = {14, 60, 30};
    /** Средняя задержка активации, дней: покупатель и получатель подарка. */
    static final double[] DELAY_BUYER = {1.2, 4.0, 5.0}, DELAY_GIFT = {3.0, 10.0, 6.0};
    /** Активирует сам покупатель. */
    static final double[] P_BUYER = {0.85, 0.25, 0.95};
    /** Не активировал в срок — пробует после {@code valid_to}. */
    static final double[] P_LATE = {0.01, 0.06, 0.03};
    /** Код погашен возвратом до активации: всё же пробует; кинотеатр принимает погашенный код (шов). */
    static final double P_TRY_REFUNDED = 0.6, P_SEAM_REFUNDED = 0.5;
    /** Покупатель-активатор переехал (шов); получатель подарка — в городе покупателя. */
    static final double P_MOVED = 0.01, P_GIFT_CITY = 0.7;
    /** Опечатка перед удачной попыткой, повтор своего кода, чужой повтор. */
    static final double P_TYPO = 0.04, P_AGAIN = 0.01, P_SHARED = 0.004;
    /** Перебор выдуманных кодов: случаев в сутки в {@code full}, попыток в случае. */
    static final double BRUTE_PER_DAY = 0.009;
    static final int BRUTE_MIN = 20, BRUTE_MAX = 60;
    /** Праздники подарков: получатель ждёт праздника, если он в пределах трёх недель. */
    static final MonthDay[] GIFT_DAYS = {MonthDay.of(1, 1), MonthDay.of(2, 23), MonthDay.of(3, 8)};
    static final String ABC = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

    /** Код в руках будущего пользователя: регистрация, попытка, чем кончится; прочее — попытки вокруг. */
    static final class Plan {
        StoreCodes.Code code;
        /** Регистрация пользователя и момент попытки (у удачной — активация). */
        long regAt, at;
        /** {@link #OK}, {@link #CANCELLED} или {@link #EXPIRED}. */
        byte result;
        boolean buyer, moved, seam;
        /**
         * Пол ({@code -1} — по модели аудитории), год рождения, город (индекс справочника; {@code -1} — по модели,
         * {@code -2} — по модели, но не город покупателя), город покупателя (индекс справочника).
         */
        byte gender = -1;
        short birthYear;
        int city = -1, buyerCity;
        /** Опечатка: момент и набранный код; повтор своего кода; чужой повтор (момент, {@code -1} — нет). */
        long typoAt = -1, againAt = -1, sharedAt = -1;
        String typoCode;
        long sharedKey;
        /** Пользователь (индекс) — после {@link Audience#build}. */
        int user = -1;
    }

    private Activations() {
    }

    /**
     * Планы по кодам профиля, по моменту регистрации (затем коду).
     *
     * @param share   доля аудитории профиля — та же доля кодов
     * @param sampled сюда — коды профиля (и те, что никто не вводил)
     */
    static List<Plan> plan(StoreCodes codes, Cities cities, RandomStreams st, double share, Set<String> sampled) {
        RandomStreams.Stream pick = st.stream("site.codes.sample"), s = st.stream("site.activations");
        Map<Integer, Integer> cityIdx = new HashMap<>();
        for (int i = 0; i < cities.size(); i++) cityIdx.put(cities.id[i], i);
        List<Plan> out = new ArrayList<>();
        for (StoreCodes.Code c : codes.codes()) {
            long key = RandomStreams.fnv64(c.code());
            if (!pick.at(key).chance(share)) continue;
            sampled.add(c.code());
            Rng r = s.at(key);
            int k = c.kind();
            double buyerDraw = r.nextDouble(), actDraw = r.nextDouble(), lateDraw = r.nextDouble(), tryDraw = r.nextDouble(),
                    seamDraw = r.nextDouble(), movedDraw = r.nextDouble(), giftCityDraw = r.nextDouble();
            boolean buyer = buyerDraw < P_BUYER[k];
            Plan p = new Plan();
            p.code = c;
            if (actDraw < P_ACT[k]) {
                double mean = buyer ? DELAY_BUYER[k] : DELAY_GIFT[k];
                double wait = buyer || k == StoreCodes.PROMO_GIFT ? 0 : holidayWait(c.issued());
                double d = wait + truncExp(r, mean, Math.max(0.5, WITHIN[k] - wait));
                p.at = moment(r, c.issued(), d);
                p.result = OK;
                if (c.cancelled() >= 0 && p.at >= c.cancelled()) {
                    if (tryDraw >= P_TRY_REFUNDED) continue;
                    p.seam = seamDraw < P_SEAM_REFUNDED;
                    if (!p.seam) p.result = CANCELLED;
                }
            } else if (lateDraw < P_LATE[k]) {
                long from = c.validTo() - c.issued();
                p.at = moment(r, c.issued(), from / (double) SiteRules.DAY + truncExp(r, 20, 120));
                // в сутки срока, но раньше его часа — после срока
                if (p.at < c.validTo()) p.at = c.validTo() + 600 + (p.at - SiteRules.mskMidnight(SiteRules.mskDate(p.at))) % 3600;
                p.result = c.cancelled() >= 0 && c.cancelled() <= p.at ? CANCELLED : EXPIRED;
            } else {
                continue;
            }
            p.regAt = p.at - 120 - r.nextInt(1080);
            if (p.regAt <= c.issued()) {
                p.regAt = c.issued() + 60;
                p.at = Math.max(p.at, p.regAt + 120);
            }
            p.buyer = buyer;
            p.moved = movedDraw < P_MOVED;
            Integer bc = cityIdx.get(c.city());
            if (bc == null) throw new IllegalStateException("код " + c.id() + ": города покупателя " + c.city() + " нет в справочнике");
            p.city = p.buyerCity = bc;
            p.gender = c.gender();
            p.birthYear = c.birthYear();
            if (!buyer && giftCityDraw >= P_GIFT_CITY) p.city = -1;
            // попытки вокруг удачной
            double typo = r.nextDouble(), again = r.nextDouble(), shared = r.nextDouble();
            long typoGap = 15 + r.nextInt(180), againGap = 30 + r.nextInt((int) (3 * SiteRules.DAY));
            double sharedDays = 1 + truncExp(r, 40, 300);
            int pos = r.nextInt(16), ch = r.nextInt(ABC.length() - 1);
            p.sharedKey = r.nextLong();
            if (p.result == OK) {
                if (typo < P_TYPO) {
                    p.typoAt = Math.max(p.regAt + 1, p.at - typoGap);
                    p.typoCode = mistype(c.code(), pos, ch);
                    if (codes.exists(p.typoCode)) p.typoAt = -1;
                }
                if (again < P_AGAIN) p.againAt = p.at + againGap;
                if (shared < P_SHARED) p.sharedAt = p.at + (long) (sharedDays * SiteRules.DAY);
            }
            out.add(p);
        }
        out.sort((a, b) -> a.regAt != b.regAt ? Long.compare(a.regAt, b.regAt) : a.code.code().compareTo(b.code.code()));
        // покупатель — не организация, 16–75 лет; активирует сам не больше одного кода: следующие — подарки
        Set<Integer> used = new HashSet<>();
        for (Plan p : out) {
            int age = SiteRules.mskDate(p.regAt).getYear() - p.birthYear;
            if (p.buyer && (p.code.b2b() || age < 16 || age > 75 || !used.add(p.code.customer()))) p.buyer = false;
            if (!p.buyer) {
                p.gender = -1;
                p.moved = false;
            } else if (p.moved) {
                p.city = -2; // другой город — выбирает модель аудитории
            }
        }
        return out;
    }

    /** Дней до праздника подарков, если он в пределах трёх недель от выдачи; иначе 0. */
    static double holidayWait(long issued) {
        LocalDate d = SiteRules.mskDate(issued);
        double best = 0;
        for (MonthDay md : GIFT_DAYS) {
            LocalDate h = md.atYear(d.getYear());
            if (h.isBefore(d)) h = md.atYear(d.getYear() + 1);
            long days = h.toEpochDay() - d.toEpochDay();
            if (days > 0 && days <= 21 && (best == 0 || days < best)) best = days;
        }
        return best;
    }

    /** Экспонента со средним {@code mean}, урезанная до {@code max} (обратная функция распределения). */
    static double truncExp(Rng r, double mean, double max) {
        double u = r.nextDouble();
        return -mean * StrictMath.log(1 - u * (1 - StrictMath.exp(-max / mean)));
    }

    /** Момент через {@code days} суток после {@code from}: сутки по Москве, время — по суточному ходу, не раньше получаса. */
    static long moment(Rng r, long from, double days) {
        LocalDate d = SiteRules.mskDate(from + (long) (days * SiteRules.DAY));
        long t = SiteRules.mskMidnight(d) + SiteRules.secondOfDay(r, SiteRules.weekendOrHoliday(d));
        return t <= from + 1800 ? from + 1800 + r.nextInt(5400) : t;
    }

    /** Код с одной ошибкой: знак {@code pos} (0–15, без дефисов) — другой знак набора. */
    static String mistype(String code, int pos, int ch) {
        int at = pos + pos / 4;
        char was = code.charAt(at);
        int wi = ABC.indexOf(was);
        char now = ABC.charAt(ch >= wi ? ch + 1 : ch);
        return code.substring(0, at) + now + code.substring(at + 1);
    }

    /** Выдуманный код того же вида (перебор). */
    static String random(Rng r) {
        StringBuilder sb = new StringBuilder(19);
        for (int i = 0; i < 16; i++) {
            if (i > 0 && i % 4 == 0) sb.append('-');
            sb.append(ABC.charAt(r.nextInt(ABC.length())));
        }
        return sb.toString();
    }
}
