package io.hammerhall.data.bnk.life;

import io.hammerhall.data.bnk.model.Bank;
import io.hammerhall.data.bnk.life.linked.LinkedStats;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.people.People;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Key;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.schema.ColType;
import io.hammerhall.data.core.schema.Column;
import io.hammerhall.data.core.schema.Table;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Модуль {@code life}: жизнь клиентов — счета, карты, операции, переводы, проводки. Три прохода по клиентам в порядке
 * id: 0 — счета и карты (id и основной счёт каждого клиента), 1 — исполнение без записи (копятся входящие от наших
 * клиентов), 2 — то же исполнение с записью и входящими (README набора, «Как устроена жизнь клиента»).
 */
public final class LifeModule implements Module {
    public static final String NAME = "life";
    /** Итоги прохода для проверок и манифеста. */
    public static final Key<Stats> STATS = Key.of("bnk.life.stats");

    public record Stats(long clients, long accounts, long cards, long operations, long transfers, long entries,
                        long incoming, long declinedOps, long declinedTransfers) {
    }

    private final List<Behavior> behaviors;
    /** Самопроверка id в строках таблиц поведений (проход 2). */
    private IdCheck idCheck = new IdCheck();

    public LifeModule(List<Behavior> behaviors) {
        this.behaviors = List.copyOf(behaviors);
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<String> requires() {
        return List.of("world", "people");
    }

    @Override
    public List<String> tables() {
        List<String> t = new ArrayList<>(List.of("accounts", "cards", "card_operations", "transfers", "account_entries"));
        for (Behavior b : behaviors) t.addAll(b.tables());
        return t;
    }

    @Override
    public void generate(GenContext ctx) throws IOException {
        World world = ctx.get(World.KEY);
        List<Client> clients = ctx.get(People.KEY).clients();
        Directory dir = new Directory(clients);
        int n = clients.size();
        long[] firstAccount = new long[n];
        long[] firstCard = new long[n];

        // проход 0 — счета и карты
        TableSink accounts = ctx.streamSink("accounts");
        TableSink cards = ctx.streamSink("cards");
        long nextAccount = 1;
        long nextCard = 1;
        for (int i = 0; i < n; i++) {
            Client c = clients.get(i);
            firstAccount[i] = nextAccount;
            firstCard[i] = nextCard;
            ClientLife life = life(ctx, world, dir, c);
            Plan p = new Plan(nextAccount, nextCard);
            for (Behavior b : behaviors) b.open(life, p);
            nextAccount += p.accounts.size();
            nextCard += p.cards.size();
            Bank bank = world.bank(c.bankId);
            for (Plan.Acc a : p.accounts) {
                accounts.add(a.id(), c.id, c.bankId, a.kind(), a.currency(), mask(bank, a), a.opened(), a.closed());
            }
            for (Plan.Card k : p.cards) {
                cards.add(k.id(), k.acc().id(), c.id, k.scheme(), k.panMask(), k.virtual(), k.issued(), k.expires(),
                        k.replaces() == null ? null : k.replaces().id(), k.blockedAt(), k.blockReason());
            }
            Plan.Acc main = p.main();
            if (main != null) {
                dir.mainAccount[i] = main.id();
                dir.mainOpened[i] = main.opened();
                dir.mainClosed[i] = main.closed();
                dir.mainCurrency[i] = main.currency();
            }
        }
        ctx.close("accounts");
        ctx.close("cards");
        ctx.log("life: проход 0 — счетов " + (nextAccount - 1) + ", карт " + (nextCard - 1));

        // проход 1 — исполнение без записи, копятся входящие
        Incoming incoming = new Incoming();
        Exec.Ids ids1 = new Exec.Ids();
        for (int i = 0; i < n; i++) {
            run(ctx, world, dir, clients.get(i), firstAccount[i], firstCard[i], Exec.NONE, ids1, incoming, false);
        }
        incoming.seal(nextAccount);
        ctx.log("life: проход 1 — переводов между нашими клиентами " + incoming.size());

        // проход 2 — запись
        idCheck = new IdCheck();
        TableSink ops = ctx.streamSink("card_operations");
        TableSink transfers = ctx.streamSink("transfers");
        TableSink entries = ctx.streamSink("account_entries");
        java.util.Map<String, TableSink> extra = new java.util.LinkedHashMap<>();
        for (Behavior b : behaviors) for (String t : b.tables()) extra.put(t, ctx.streamSink(t));
        // строки в точках «Вигрида» и клубов лиги — в сверку связанных платежей игры и лиги (LinkedStats.check)
        LinkedStats audit = LinkedStats.of(ctx);
        Exec.Rows rows = new Exec.Rows() {
            @Override
            public void op(long id, long cardId, long accountId, long merchantId, String kind, String status,
                           String reason, long amount, String currency, long origAmount, String origCurrency, long at,
                           String reference, Long parentId) throws IOException {
                ops.add(id, cardId, accountId, merchantId, kind, status, reason, amount, currency,
                        origCurrency == null ? null : origAmount, origCurrency, at, reference, parentId);
                if (world.gameOrClub(merchantId)) {
                    audit.written(LinkedStats.opRow(accountId, merchantId, kind, status, amount, currency, origCurrency,
                            at, reference));
                }
            }

            @Override
            public void transfer(long id, String kind, String rail, Long sender, Long recipient, Long orgId,
                                 Long merchantId, String extBank, String extName, long amount, String currency,
                                 Long recipientAmount, String recipientCurrency, long fee, String status,
                                 long createdAt, Long completedAt, String reference) throws IOException {
                transfers.add(id, kind, rail, sender, recipient, orgId, merchantId, extBank, extName, amount, currency,
                        recipientAmount, recipientCurrency, fee, status, createdAt, completedAt, reference);
                if (merchantId != null && world.gameOrClub(merchantId)) {
                    audit.written(LinkedStats.transferRow(sender != null ? sender : recipient, merchantId, kind, status,
                            amount, currency, createdAt, completedAt, reference));
                }
            }

            @Override
            public void entry(long id, long accountId, long at, long amount, long balanceAfter, String kind, Long opId,
                              Long transferId) throws IOException {
                entries.add(id, accountId, at, amount, balanceAfter, kind, opId, transferId);
            }

            @Override
            public void extra(String table, Object[] values) throws IOException {
                TableSink s = extra.get(table);
                if (s == null) throw new IllegalStateException("таблица " + table + " не объявлена поведением");
                idCheck.row(s.table(), values);
                s.add(values);
            }
        };
        Exec.Ids ids2 = new Exec.Ids();
        long declinedOps = 0;
        long declinedTransfers = 0;
        for (int i = 0; i < n; i++) {
            Exec e = run(ctx, world, dir, clients.get(i), firstAccount[i], firstCard[i], rows, ids2, incoming, true);
            declinedOps += e.declinedOps;
            declinedTransfers += e.declinedTransfers;
        }
        // id переводов обязаны совпасть: на них ссылаются входящие, записанные в проходе 1
        if (ids1.transfer != ids2.transfer) {
            throw new IllegalStateException("проходы 1 и 2 разошлись: переводов " + ids1.transfer + " / " + ids2.transfer);
        }
        ctx.close("card_operations");
        ctx.close("transfers");
        ctx.close("account_entries");
        for (String t : extra.keySet()) ctx.close(t);
        Stats s = new Stats(n, nextAccount - 1, nextCard - 1, ids2.op - 1, ids2.transfer - 1, ids2.entry - 1,
                incoming.size(), declinedOps, declinedTransfers);
        ctx.put(STATS, s);
        ctx.log("life: " + s);
    }

    private Exec run(GenContext ctx, World world, Directory dir, Client c, long firstAccount, long firstCard,
                     Exec.Rows rows, Exec.Ids ids, Incoming incoming, boolean pass2) throws IOException {
        ClientLife life = life(ctx, world, dir, c);
        Plan p = new Plan(firstAccount, firstCard);
        for (Behavior b : behaviors) b.open(life, p);
        for (Behavior b : behaviors) b.plan(life, p);
        Exec e = new Exec(life, p, rows, ids, incoming, pass2, dir);
        e.run();
        return e;
    }

    private static ClientLife life(GenContext ctx, World world, Directory dir, Client c) {
        return new ClientLife(c, world.bank(c.bankId), world, ctx, dir);
    }

    /**
     * Id в строках таблиц поведений: поля {@code id} и {@code *_id} (BIGINT) — не 0 и не меньше. Такие id выдают
     * динамические события ({@link Exec.View#nextId}) и держат до следующих событий клиента (кредит: id — с выдачи,
     * строки — в конце окна); событие, которого движок не исполнил (до начала окна), оставило бы 0.
     */
    static final class IdCheck {
        private final Map<Table, int[]> columns = new IdentityHashMap<>();
        long rows;
        long values;
        long unset;
        final List<String> examples = new ArrayList<>();

        void row(Table t, Object[] row) {
            rows++;
            for (int i : columns.computeIfAbsent(t, IdCheck::idColumns)) {
                if (!(row[i] instanceof Number n)) continue; // NULL — допустимость проверяет приёмник
                values++;
                if (n.longValue() > 0) continue;
                unset++;
                if (examples.size() < 5) {
                    examples.add(t.name() + "." + t.columns().get(i).name() + " = " + n + ": " + Arrays.toString(row));
                }
            }
        }

        static int[] idColumns(Table t) {
            List<Column> cols = t.columns();
            List<Integer> out = new ArrayList<>();
            for (int i = 0; i < cols.size(); i++) {
                Column c = cols.get(i);
                if (c.type() == ColType.BIGINT && (c.name().equals("id") || c.name().endsWith("_id"))) out.add(i);
            }
            return out.stream().mapToInt(Integer::intValue).toArray();
        }
    }

    /** Маска номера счёта: у «Драупнира» — 20 цифр счёта физлица, у иностранных — по-своему; видны 4 последние. */
    static String mask(Bank bank, Plan.Acc a) {
        String tail = String.format("%04d", a.id() % 10_000);
        return switch (bank.country()) {
            case "RUS" -> (a.kind().equals("savings") ? "42301" : "40817") + "810************" + tail;
            case "GBR" -> "GB** ANDV **** **** " + tail;
            case "DEU", "FRA", "ITA", "ESP" -> bank.country().substring(0, 2) + "** **** **** **** " + tail;
            default -> "****" + tail;
        };
    }

    @Override
    public void check(GenContext ctx, CheckReport report) {
        Stats s = ctx.has(STATS) ? ctx.get(STATS) : null;
        report.expect("life: проходы прошли", s != null, s == null ? "нет итогов" : s.toString());
        report.expectNone("life: id и ссылки на id в таблицах поведений заданы (не 0)", idCheck.unset, idCheck.examples,
                "строк " + idCheck.rows + ", полей id " + idCheck.values);
        LinkedStats.check(ctx, report);
        for (Behavior b : behaviors) b.check(ctx, report);
    }

    /** Все поведения по умолчанию — в порядке: сначала счета и карты, потом события. */
    public static List<Behavior> defaultBehaviors() {
        List<Behavior> l = new ArrayList<>();
        l.add(new io.hammerhall.data.bnk.life.behave.Cards());
        l.add(new io.hammerhall.data.bnk.life.behave.Income());
        l.add(new io.hammerhall.data.bnk.life.behave.Spending());
        l.add(new io.hammerhall.data.bnk.life.behave.Transfers());
        l.add(new io.hammerhall.data.bnk.life.behave.Anomalies());
        l.add(new io.hammerhall.data.bnk.life.linked.LinkedPayments());
        l.add(new io.hammerhall.data.bnk.product.CreditCards());
        l.add(new io.hammerhall.data.bnk.product.ConsumerLoans());
        l.add(new io.hammerhall.data.bnk.product.SavingsAccounts());
        l.add(new io.hammerhall.data.bnk.product.Deposits());
        l.add(new io.hammerhall.data.bnk.product.Yuan());
        l.add(new io.hammerhall.data.bnk.product.Cashback());
        l.add(new io.hammerhall.data.bnk.product.Access());
        l.add(new io.hammerhall.data.bnk.product.Antifraud());
        l.add(new io.hammerhall.data.bnk.life.behave.Leaving());
        return l;
    }
}
