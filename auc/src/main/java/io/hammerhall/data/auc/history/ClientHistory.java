package io.hammerhall.data.auc.history;

import io.hammerhall.data.core.random.Rng;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.GZIPInputStream;

/**
 * История клиента — ревизии аудита (как их писал бы Envers): из полей выпуска {@code clients} и немногих своих правок.
 *
 * <ul>
 *   <li><b>Ревизии ровно в моменты выпуска:</b> регистрация ({@code registered_at}, REVTYPE 0), проверка
 *       ({@code verified_at}), расширенная проверка ({@code enhanced_verified_at}), блокировка ({@code blocked_at}).</li>
 *   <li><b>Свои правки — только до начала окна (01.10.2025)</b>, чтобы в окне состояние клиента было выпущенным (по нему
 *       живут уведомления и торги): согласие на рассылки включали и выключали, дилерский договор подписан позже
 *       регистрации, переезд в другой город, смена языка общения. Итог — значения выпуска.</li>
 *   <li>Изменения в одну секунду — одна ревизия. Источник: сайт клиента ({@code web}), сотрудник ({@code crm} —
 *       работающий в этот день, по роли), пакетная задача ({@code batch}: автоматическая проверка документа, блокировка за
 *       неуплату).</li>
 * </ul>
 */
final class ClientHistory {
    static final long DAY = 86_400, HOUR = 3_600;
    static final byte WEB = 0, CRM = 1, BATCH = 2;
    // виды изменений (порядок — приоритет при склейке в одну ревизию)
    static final int K_REGISTER = 0, K_VERIFY = 1, K_ENHANCE = 2, K_BLOCK = 3, K_DEALER = 4, K_CITY = 5, K_LANGUAGE = 6,
            K_CONSENT = 7;

    /** Состояние клиента — поля аудита, которые меняются (тексты TSV). */
    record State(String city, String language, String dealer, String verified, String enhanced, String consent,
                 String blocked, String reason) {
        State with(int kind, String v1, String v2) {
            return switch (kind) {
                case K_VERIFY -> new State(city, language, dealer, v1, enhanced, consent, blocked, reason);
                case K_ENHANCE -> new State(city, language, dealer, verified, v1, consent, blocked, reason);
                case K_BLOCK -> new State(city, language, dealer, verified, enhanced, consent, v1, v2);
                case K_DEALER -> new State(city, language, v1, verified, enhanced, consent, blocked, reason);
                case K_CITY -> new State(v1, language, dealer, verified, enhanced, consent, blocked, reason);
                case K_LANGUAGE -> new State(city, v1, dealer, verified, enhanced, consent, blocked, reason);
                case K_CONSENT -> new State(city, language, dealer, verified, enhanced, v1, blocked, reason);
                default -> this;
            };
        }

        String verification() {
            return !enhanced.isEmpty() ? "enhanced" : !verified.isEmpty() ? "basic" : "none";
        }

        /** Поля хранилища: город, язык, дилер, уровень проверки, согласие, блокировка. */
        String dwh() {
            return city + "|" + language + "|" + dealer + "|" + verification() + "|" + consent + "|" + reason;
        }
    }

    /** Ревизия клиента: момент (секунды и миллисекунды), REVTYPE, источник, сотрудник (0 — нет), состояние после. */
    record Rev(long t, int ms, byte revtype, byte source, int staff, State state) {
        long tms() {
            return t * 1000 + ms;
        }
    }

    /** Изменение до склейки: момент, вид, значения. */
    private record Change(long t, int kind, String v1, String v2) {
    }

    /** Столбцы выпущенной {@code clients}. */
    record Cols(int id, int kind, int city, int language, int dealer, int registered, int verified, int enhanced,
                int consent, int blocked, int reason, int width) {
        static Cols of(List<String> h) {
            return new Cols(h.indexOf("id"), h.indexOf("kind"), h.indexOf("city_id"), h.indexOf("language"),
                    h.indexOf("is_dealer"), h.indexOf("registered_at"), h.indexOf("verified_at"),
                    h.indexOf("enhanced_verified_at"), h.indexOf("marketing_consent"), h.indexOf("blocked_at"),
                    h.indexOf("block_reason"), h.size());
        }

        State finalState(String[] f) {
            return new State(f[city], f[language], f[dealer], f[verified], f[enhanced], f[consent], f[blocked], f[reason]);
        }
    }

    /** Сотрудники выпуска: роль, приняты, ушли — для правок из CRM. */
    static final class Roster {
        final List<int[]> clientService = new ArrayList<>(), administrators = new ArrayList<>();

        /** {@code {id, принят (день), ушёл (день или MAX)}}. */
        static Roster read(Path dir) throws IOException {
            Roster r = new Roster();
            lines(dir.resolve("staff.tsv.gz"), (h, f) -> {
                int id = Integer.parseInt(f[h.indexOf("id")]);
                int from = (int) LocalDate.parse(f[h.indexOf("hired_on")]).toEpochDay();
                String left = f[h.indexOf("left_on")];
                int to = left.isEmpty() ? Integer.MAX_VALUE : (int) LocalDate.parse(left).toEpochDay();
                String role = f[h.indexOf("role")];
                if (role.equals("client_service")) r.clientService.add(new int[]{id, from, to});
                if (role.equals("administrator")) r.administrators.add(new int[]{id, from, to});
            });
            return r;
        }

        /** Работающий в день {@code t} сотрудник роли; 0 — никого. */
        int pick(List<int[]> role, long t, Rng r) {
            long day = Math.floorDiv(t + 3 * HOUR, DAY);
            List<int[]> ok = new ArrayList<>();
            for (int[] s : role) if (s[1] <= day && day < s[2]) ok.add(s);
            return ok.isEmpty() ? 0 : ok.get(r.nextInt(ok.size()))[0];
        }
    }

    interface Line {
        void row(List<String> header, String[] fields) throws IOException;
    }

    static BufferedReader open(Path f) throws IOException {
        return new BufferedReader(new InputStreamReader(new GZIPInputStream(Files.newInputStream(f), 1 << 16),
                StandardCharsets.UTF_8), 1 << 16);
    }

    static long lines(Path f, Line h) throws IOException {
        long n = 0;
        try (BufferedReader r = open(f)) {
            List<String> header = List.of(r.readLine().split("\t", -1));
            for (String line; (line = r.readLine()) != null; ) {
                h.row(header, line.split("\t", -1));
                n++;
            }
        }
        return n;
    }

    static int[] cityIds(Path dir) throws IOException {
        List<Integer> ids = new ArrayList<>();
        lines(dir.resolve("cities.tsv.gz"), (h, f) -> ids.add(Integer.parseInt(f[h.indexOf("id")])));
        return ids.stream().mapToInt(Integer::intValue).toArray();
    }

    private static long between(Rng r, long lo, long hi) {
        return lo + (long) (r.nextDouble() * (hi - lo));
    }

    /**
     * Ревизии клиента по строке выпуска; {@code plan} — поток своих правок (по id клиента), {@code src} — поток
     * источников и миллисекунд. Одни и те же входы — одни и те же ревизии (модули аудита и хранилища зовут независимо).
     */
    static List<Rev> plan(String[] f, Cols c, Roster staff, int[] cities, Rng plan, Rng src, long w0, Consumer<String> planted) {
        long reg = Long.parseLong(f[c.registered()]);
        State fin = c.finalState(f);
        String city0 = fin.city(), lang0 = fin.language(), dealer0 = fin.dealer(), consent0 = fin.consent();
        List<Change> ch = new ArrayList<>();
        if (reg < w0 - 2 * DAY) {
            long lo = reg + HOUR, hi = w0 - HOUR;
            if (plan.chance(0.2)) {
                int k = plan.chance(0.25) ? 2 : 1;
                long[] ts = {between(plan, lo, hi), between(plan, lo, hi)};
                if (ts[0] > ts[1]) ts = new long[]{ts[1], ts[0]};
                boolean v = fin.consent().equals("t") ^ (k % 2 == 1);
                consent0 = v ? "t" : "f";
                for (int i = 0; i < k; i++) {
                    v = !v;
                    ch.add(new Change(k == 1 ? ts[0] : ts[i], K_CONSENT, v ? "t" : "f", null));
                }
                planted.accept("audit_consent_toggled");
            }
            if (fin.dealer().equals("t") && reg + 30 * DAY < hi && plan.chance(0.5)) {
                dealer0 = "f";
                ch.add(new Change(between(plan, reg + 30 * DAY, hi), K_DEALER, "t", null));
                planted.accept("audit_dealer_later");
            }
            if (f[c.kind()].equals("person") && plan.chance(0.06)) {
                int other = cities[plan.nextInt(cities.length)];
                if (!Integer.toString(other).equals(fin.city())) {
                    city0 = Integer.toString(other);
                    ch.add(new Change(between(plan, lo, hi), K_CITY, fin.city(), null));
                    planted.accept("audit_moved");
                }
            }
            if (plan.chance(0.01)) {
                lang0 = fin.language().equals("ru") ? "en" : "ru";
                ch.add(new Change(between(plan, lo, hi), K_LANGUAGE, fin.language(), null));
                planted.accept("audit_language");
            }
        }
        if (!fin.verified().isEmpty()) ch.add(new Change(Long.parseLong(fin.verified()), K_VERIFY, fin.verified(), null));
        if (!fin.enhanced().isEmpty()) ch.add(new Change(Long.parseLong(fin.enhanced()), K_ENHANCE, fin.enhanced(), null));
        if (!fin.blocked().isEmpty()) ch.add(new Change(Long.parseLong(fin.blocked()), K_BLOCK, fin.blocked(), fin.reason()));
        ch.sort(Comparator.comparingLong(Change::t).thenComparingInt(Change::kind));

        State s = new State(city0, lang0, dealer0, "", "", consent0, "", "");
        List<Rev> out = new ArrayList<>();
        int i = 0;
        // регистрация (и всё, что в ту же секунду)
        int first = K_REGISTER;
        while (i < ch.size() && ch.get(i).t() <= reg) {
            s = s.with(ch.get(i).kind(), ch.get(i).v1(), ch.get(i).v2());
            i++;
        }
        out.add(rev(reg, (byte) 0, first, s, fin.reason(), staff, src));
        while (i < ch.size()) {
            long t = ch.get(i).t();
            int kind = ch.get(i).kind();
            while (i < ch.size() && ch.get(i).t() == t) {
                s = s.with(ch.get(i).kind(), ch.get(i).v1(), ch.get(i).v2());
                i++;
            }
            out.add(rev(t, (byte) 1, kind, s, fin.reason(), staff, src));
        }
        if (!s.equals(fin)) throw new IllegalStateException("клиент " + f[c.id()] + ": история кончается не строкой выпуска");
        return out;
    }

    private static Rev rev(long t, byte revtype, int kind, State s, String reason, Roster staff, Rng r) {
        byte source;
        int who = 0;
        switch (kind) {
            case K_REGISTER -> source = r.chance(0.15) ? CRM : WEB;
            case K_VERIFY -> source = r.chance(0.55) ? BATCH : CRM;
            case K_ENHANCE, K_DEALER -> source = CRM;
            case K_BLOCK -> source = reason.equals("non_payment") ? BATCH : reason.equals("shill_suspected") ? CRM
                    : r.chance(0.6) ? CRM : WEB;
            case K_CITY -> source = r.chance(0.3) ? CRM : WEB;
            default -> source = WEB;
        }
        if (source == CRM) {
            who = staff.pick(kind == K_BLOCK && reason.equals("shill_suspected") ? staff.administrators : staff.clientService, t, r);
            if (who == 0) source = kind == K_REGISTER || kind == K_CITY ? WEB : BATCH;
        }
        return new Rev(t, r.nextInt(1000), revtype, source, who, s);
    }
}
