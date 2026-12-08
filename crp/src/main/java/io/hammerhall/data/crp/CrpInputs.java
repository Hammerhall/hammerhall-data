package io.hammerhall.data.crp;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.world.ExchangeUsers;
import io.hammerhall.data.crp.io.TsvIn;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Входы набора — полные выпуски банка ({@code bnk-data-v1}) и «Мира» ({@code wld-data-v1}). Всё, что биржа знает о
 * банке, приходит только отсюда: клиенты «Драупнира» (часть из них — пользователи биржи, тот же человек), маски их
 * счетов, переводы людям вне набора (рублёвые ноги P2P — ровно по сумме и моменту), отметки антифрода (дропперы, «база
 * ЦБ»), курсы USD и EUR по дням, название банка и банки мира (реквизиты в долларах и евро для P2P). После перевыпуска
 * банка меняются суммы в паспорте — и только.
 */
public final class CrpInputs {
    /** Вход: имя в паспорте, файл, выпуск, эталон sha256_tsv. */
    public record In(String name, String file, String release, String sha256Tsv) {
        public Dataset.Input input() {
            return new Dataset.Input(name, file, sha256Tsv, null);
        }
    }

    public static final List<In> INPUTS = List.of(
            new In("cities", "cities.tsv.gz", "wld-data-v1", "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f"),
            new In("bank_banks", "banks.tsv.gz", "bnk-data-v1", "6b36700ce99f45ef8f0435303e5ce8dab71ea2d4bc719229ad999cdd53055f4c"),
            new In("bank_clients", "clients.tsv.gz", "bnk-data-v1", "184c977339998f7c15dc08ca5189ab8d40575bf41c7852e2b0697d715bcc900e"),
            new In("bank_accounts", "accounts.tsv.gz", "bnk-data-v1", "9aeeac649d6192f0595913862d06d4e9e0043d062f551a260134f948db77bb8e"),
            new In("bank_transfers", "transfers.tsv.gz", "bnk-data-v1", "4849fd93e0deaa18a9bc72b3241a8184882dce6074b59712de89934c3c8acdc8"),
            new In("bank_fraud_checks", "fraud_checks.tsv.gz", "bnk-data-v1", "7e7e4b3c8d2de32145cccafbab012f8d99edc99acf6af445565af2d10b9adc92"),
            new In("bank_fx_rates", "fx_rates.tsv.gz", "bnk-data-v1", "ff04412cab2a4faed2d616726aa8e6713a51c8d985c69c553f43c2459db6fd85"));

    /** Клиентов «Драупнира» на бирже в {@code full} — цель (≈ 12 % клиентов банка; правило — {@link ExchangeUsers}). */
    public static final int HOME_USERS_FULL = ExchangeUsers.HOME_USERS_FULL;
    /** Банк набора, чьи клиенты бывают на бирже: id в {@code banks} банка. */
    public static final long HOME_BANK = ExchangeUsers.HOME_BANK;

    public record City(long id, String nameRu, String name, long population, String zone) {
    }

    /** Банк мира из входа {@code bank_banks} (не «Драупнир»): страна (ISO 3), валюта, своя система переводов. */
    public record WorldBank(long id, String name, String country, String currency, String rail) {
    }

    /** Клиент «Драупнира». */
    public record Client(long id, String last, String first, String middle, String sex, LocalDate birth, long cityId,
                         LocalDate joined, LocalDate left) {
    }

    public record Account(long id, long clientId, String kind, String mask, LocalDate opened, LocalDate closed) {
    }

    /**
     * Перевод банка человеку вне набора или от него: {@code outgoing} — со счёта нашего клиента, иначе — на него;
     * сумма — копейки; {@code completedAt} — у отклонённых пусто.
     */
    public record Transfer(long id, long accountId, boolean outgoing, String rail, String externalBank, String externalName,
                           long amountKop, boolean completed, long createdAt, long completedAt) {
    }

    /** Дроппер банка: клиент с отметкой {@code dropper_pattern}; входящие ему от незнакомых — в эпизоде до отметки. */
    public record Dropper(Client client, long checkedAt, List<Transfer> incoming, Map<Long, Account> accounts) {
    }

    public static final class Loaded {
        public String homeBankName;
        public final Map<LocalDate, Long> usdRate = new HashMap<>();
        /** Курс EUR банка по дням (рублей × 10⁶): рублёвый эквивалент сделок P2P в евро и евро-индекс. */
        public final Map<LocalDate, Long> eurRate = new HashMap<>();
        /** Банки мира (кроме «Драупнира») по id: реквизиты в долларах и евро для P2P — только у них. */
        public final List<WorldBank> worldBanks = new ArrayList<>();
        public final List<City> ruCities = new ArrayList<>();
        public final Map<String, City> cityByName = new HashMap<>();
        /** Клиенты «Драупнира», выбранные в пользователи (по id). */
        public final List<Client> picked = new ArrayList<>();
        public final Map<Long, List<Account>> accounts = new HashMap<>();
        public final Map<Long, List<Transfer>> transfers = new HashMap<>();
        /** Отклонённые банком («база ЦБ») переводы выбранных клиентов: id перевода. */
        public final BitSet cbBase = new BitSet();
        public final List<Dropper> droppers = new ArrayList<>();
        /** Пулы имён клиентов «Драупнира» по полу (m/f): имя → частота. */
        public final Map<String, TreeMap<String, Integer>> firstNames = new HashMap<>();
        public final Map<String, TreeMap<String, Integer>> lastNames = new HashMap<>();
        /** Имя → пол (по клиентам банка). */
        public final Map<String, String> sexOfFirst = new HashMap<>();
        /** Маски «Имя Ф.» и банки сторон вне набора в переводах «Драупнира» людям (весь банк) — частоты. */
        public final TreeMap<String, Integer> externalNames = new TreeMap<>();
        public final TreeMap<String, Integer> externalBanks = new TreeMap<>();
        public List<Map<String, Object>> manifest;
    }

    private static Config lastConfig;
    private static Loaded last;

    private CrpInputs() {
    }

    public static synchronized List<Map<String, Object>> verify(Config cfg, boolean strict) throws IOException {
        Loaded l = parse(cfg, strict);
        lastConfig = cfg;
        last = l;
        return l.manifest;
    }

    public static synchronized Loaded load(Config cfg) throws IOException {
        if (last != null && cfg.equals(lastConfig)) return last;
        verify(cfg, false);
        return last;
    }

    /** Вес выбора клиента — по общему правилу {@link ExchangeUsers#weight}. */
    static double weight(Client c, Map<Long, City> cities) {
        City city = cities.get(c.cityId());
        return ExchangeUsers.weight(c.sex(), c.birth().getYear(), city == null ? 0 : city.population());
    }

    private static Loaded parse(Config cfg, boolean strict) throws IOException {
        Loaded l = new Loaded();
        double scale = cfg.profile().scale();
        Map<String, TsvIn.Result> got = new HashMap<>();

        Map<Long, City> cities = new HashMap<>();
        got.put("cities", TsvIn.read(cfg.input("cities"), r -> {
            if (!"RUS".equals(r.get("country_code"))) return;
            long pop = r.isNull("population") ? 0 : r.getLong("population");
            City c = new City(r.getLong("id"), r.isNull("name_ru") ? r.get("name") : r.get("name_ru"), r.get("name"), pop,
                    r.get("timezone"));
            cities.put(c.id(), c);
            if (pop >= 50_000) l.ruCities.add(c);
            l.cityByName.merge(c.name(), c, (a, b) -> a.population() >= b.population() ? a : b);
        }));
        l.ruCities.sort(Comparator.comparingLong(City::population).reversed().thenComparingLong(City::id));

        got.put("bank_banks", TsvIn.read(cfg.input("bank_banks"), r -> {
            if (r.getLong("id") == HOME_BANK) l.homeBankName = r.get("name");
            else l.worldBanks.add(new WorldBank(r.getLong("id"), r.get("name"), r.get("country_code"), r.get("currency"),
                    r.get("domestic_rail")));
        }));
        if (l.homeBankName == null) throw new IllegalStateException("во входе bank_banks нет банка " + HOME_BANK);

        Map<Long, Long> dropperChecked = new TreeMap<>();
        Map<Long, Long> cbClients = new HashMap<>();
        got.put("bank_fraud_checks", TsvIn.read(cfg.input("bank_fraud_checks"), r -> {
            String rule = r.get("rule");
            if (rule.equals("dropper_pattern")) dropperChecked.merge(r.getLong("client_id"), r.getLong("decided_at"), Math::max);
            if (rule.equals("cb_base")) {
                l.cbBase.set((int) r.getLong("transfer_id"));
                cbClients.put(r.getLong("client_id"), r.getLong("transfer_id"));
            }
        }));

        // клиенты «Драупнира»: пулы имён, вес выбора; выбор — по общему правилу core.world.ExchangeUsers (small ⊂ full)
        List<Client> home = new ArrayList<>();
        got.put("bank_clients", TsvIn.read(cfg.input("bank_clients"), r -> {
            if (r.getLong("bank_id") != HOME_BANK) return;
            String sex = r.get("sex");
            String first = r.get("first_name"), lastName = r.get("last_name");
            l.firstNames.computeIfAbsent(sex, k -> new TreeMap<>()).merge(first, 1, Integer::sum);
            l.lastNames.computeIfAbsent(sex, k -> new TreeMap<>()).merge(lastName, 1, Integer::sum);
            l.sexOfFirst.merge(first, sex, (a, b) -> a.equals(b) ? a : "?");
            home.add(new Client(r.getLong("id"), lastName, first, r.isNull("middle_name") ? null : r.get("middle_name"), sex,
                    LocalDate.parse(r.get("birth_date")), r.getLong("city_id"), LocalDate.parse(r.get("joined_on")),
                    r.isNull("left_on") ? null : LocalDate.parse(r.get("left_on"))));
        }));
        double total = 0;
        for (Client c : home) if (ExchangeUsers.eligible(c.joined(), c.left())) total += weight(c, cities);
        Map<Long, Client> dropperClients = new HashMap<>();
        for (Client c : home) {
            if (dropperChecked.containsKey(c.id())) dropperClients.put(c.id(), c);
            if (!ExchangeUsers.eligible(c.joined(), c.left())) continue;
            if (ExchangeUsers.picked(c.id(), weight(c, cities), total, cbClients.containsKey(c.id()), scale)) l.picked.add(c);
        }
        Map<Long, Long> accountClient = new HashMap<>();
        BitSet homeAccounts = new BitSet();
        Map<Long, Boolean> pickedIds = new HashMap<>();
        for (Client c : l.picked) pickedIds.put(c.id(), Boolean.TRUE);
        Map<Long, Map<Long, Account>> dropperAccounts = new TreeMap<>();
        got.put("bank_accounts", TsvIn.read(cfg.input("bank_accounts"), r -> {
            if (r.getLong("bank_id") != HOME_BANK) return;
            long id = r.getLong("id"), client = r.getLong("client_id");
            homeAccounts.set((int) id);
            boolean dropper = dropperClients.containsKey(client);
            if (!pickedIds.containsKey(client) && !dropper) return;
            Account a = new Account(id, client, r.get("kind"), r.get("number_mask"), LocalDate.parse(r.get("opened_on")),
                    r.isNull("closed_on") ? null : LocalDate.parse(r.get("closed_on")));
            accountClient.put(id, client);
            if (pickedIds.containsKey(client)) l.accounts.computeIfAbsent(client, k -> new ArrayList<>()).add(a);
            if (dropper) dropperAccounts.computeIfAbsent(client, k -> new HashMap<>()).put(id, a);
        }));

        Map<Long, List<Transfer>> dropperIncoming = new HashMap<>();
        got.put("bank_transfers", TsvIn.read(cfg.input("bank_transfers"), r -> {
            if (!r.get("kind").equals("p2p") || r.isNull("external_name")) return;
            boolean out = !r.isNull("sender_account_id") && r.isNull("recipient_account_id");
            boolean in = r.isNull("sender_account_id") && !r.isNull("recipient_account_id");
            if (!out && !in) return;
            long acc = r.getLong(out ? "sender_account_id" : "recipient_account_id");
            if (!homeAccounts.get((int) acc)) return;
            String bank = r.get("external_bank"), name = r.get("external_name");
            if (out) {
                l.externalNames.merge(name, 1, Integer::sum);
                l.externalBanks.merge(bank, 1, Integer::sum);
            }
            Long client = accountClient.get(acc);
            if (client == null) return;
            boolean completed = r.get("status").equals("completed");
            long id = r.getLong("id");
            if (!completed && !(out && l.cbBase.get((int) id))) return;
            Transfer t = new Transfer(id, acc, out, r.get("rail"), bank, name, r.getMinor("amount"), completed,
                    r.getLong("created_at"), completed ? r.getLong("completed_at") : 0);
            if (pickedIds.containsKey(client)) l.transfers.computeIfAbsent(client, k -> new ArrayList<>()).add(t);
            if (in && dropperClients.containsKey(client)) dropperIncoming.computeIfAbsent(client, k -> new ArrayList<>()).add(t);
        }));
        for (Map.Entry<Long, Long> e : dropperChecked.entrySet()) {
            Client c = dropperClients.get(e.getKey());
            if (c == null) continue;
            List<Transfer> in = new ArrayList<>();
            for (Transfer t : dropperIncoming.getOrDefault(c.id(), List.of())) {
                if (t.createdAt() <= e.getValue() && t.createdAt() > e.getValue() - 60L * 86_400) in.add(t);
            }
            in.sort(Comparator.comparingLong(Transfer::createdAt).thenComparingLong(Transfer::id));
            l.droppers.add(new Dropper(c, e.getValue(), in, dropperAccounts.getOrDefault(c.id(), Map.of())));
        }
        for (List<Transfer> ts : l.transfers.values()) {
            ts.sort(Comparator.comparingLong(Transfer::createdAt).thenComparingLong(Transfer::id));
        }

        got.put("bank_fx_rates", TsvIn.read(cfg.input("bank_fx_rates"), r -> {
            String cur = r.get("currency");
            if (cur.equals("USD")) l.usdRate.put(LocalDate.parse(r.get("day")), micro(r.get("rub_per_unit")));
            else if (cur.equals("EUR")) l.eurRate.put(LocalDate.parse(r.get("day")), micro(r.get("rub_per_unit")));
        }));

        List<Map<String, Object>> out = new ArrayList<>();
        for (In in : INPUTS) {
            TsvIn.Result r = got.get(in.name());
            if (r == null) throw new IllegalStateException("вход " + in.name() + " не прочитан");
            if (!r.sha256Tsv().equals(in.sha256Tsv())) {
                String msg = in.name() + " (" + cfg.input(in.name()) + "): sha256_tsv " + r.sha256Tsv() + ", в паспорте "
                        + in.sha256Tsv();
                if (strict) throw new IllegalStateException(msg);
                System.out.println("ВНИМАНИЕ: " + msg);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", in.file());
            m.put("input", in.name());
            m.put("release", in.release());
            m.put("rows", r.rows());
            m.put("sha256_tsv", r.sha256Tsv());
            out.add(m);
        }
        l.manifest = out;
        return l;
    }

    /** «79.393908» → 79 393 908 (×10⁶). */
    static long micro(String s) {
        int dot = s.indexOf('.');
        if (dot < 0) return Long.parseLong(s) * 1_000_000L;
        String frac = (s.substring(dot + 1) + "000000").substring(0, 6);
        if (s.length() - dot - 1 > 6) throw new IllegalArgumentException("курс с точностью больше 10⁻⁶: " + s);
        return Long.parseLong(s.substring(0, dot)) * 1_000_000L + Long.parseLong(frac);
    }
}
