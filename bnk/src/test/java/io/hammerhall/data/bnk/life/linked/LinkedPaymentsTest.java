package io.hammerhall.data.bnk.life.linked;

import io.hammerhall.data.bnk.BankSchema;
import io.hammerhall.data.bnk.io.TsvIn;
import io.hammerhall.data.bnk.life.LifeModule;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.model.Linked;
import io.hammerhall.data.bnk.people.People;
import io.hammerhall.data.bnk.world.World;
import io.hammerhall.data.bnk.world.WorldModule;
import io.hammerhall.data.core.check.CheckReport;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Связанные платежи на синтетических клиентах: полный прогон набора (мир, три клиента, жизнь) и сверка строк выпуска
 * с платежами источника — сумма, момент, ключ, отказы, возвраты, курс у иностранного банка, пополнение перед платежом.
 */
class LinkedPaymentsTest {
    static final Period PERIOD = Period.common(Period.MOSCOW);
    static long t(String iso) {
        return LocalDateTime.parse(iso).toEpochSecond(ZoneOffset.UTC);
    }

    static final long STORE_CARD = t("2026-03-10T12:00:00");
    static final long STORE_FAIL = t("2026-03-11T09:30:00");
    static final long STORE_SBP = t("2026-03-12T18:45:10");
    static final long STORE_REFUND_CARD = t("2026-03-25T10:00:00");
    static final long STORE_REFUND_SBP = t("2026-03-26T10:00:00");
    static final long MOVIE_CARD = t("2026-04-01T20:00:00");
    static final long MOVIE_REFUND = t("2026-04-02T08:00:00");
    static final long AIR_HOME = t("2026-05-05T07:15:00");
    static final long AIR_FOREIGN = t("2026-05-06T07:15:00");
    static final long BEFORE = t("2025-06-01T10:00:00");
    static final long ORPHAN = t("2026-06-01T10:00:00");

    @TempDir
    static Path out;
    static Release.Result result;

    /** Люди теста: «Драупнир» почти без денег (нужны пополнения), Gungnir Bank (авиа в долларах), третий — граничные. */
    static final class TestPeople implements Module {
        @Override
        public String name() {
            return "people";
        }

        @Override
        public List<String> requires() {
            return List.of("world");
        }

        @Override
        public List<String> tables() {
            return List.of("clients");
        }

        @Override
        public void generate(GenContext ctx) throws IOException {
            World w = ctx.get(World.KEY);
            List<Client> cs = new ArrayList<>();
            Client a = client(1, 1, w);
            a.linked.add(new Linked("store", "pay", "card", true, STORE_CARD, 5_000_00, "1000001"));
            a.linked.add(new Linked("store", "pay", "card", false, STORE_FAIL, 7_990_00, "1000002"));
            a.linked.add(new Linked("store", "pay", "sbp", true, STORE_SBP, 12_345_67, "1000003"));
            a.linked.add(new Linked("store", "refund", "card", true, STORE_REFUND_CARD, 2_000_00, "1000001"));
            a.linked.add(new Linked("store", "refund", "sbp", true, STORE_REFUND_SBP, 12_345_67, "1000003"));
            a.linked.add(new Linked("movie", "pay", "card", true, MOVIE_CARD, 449_00, "77"));
            a.linked.add(new Linked("movie", "refund", "card", true, MOVIE_REFUND, 449_00, "77"));
            a.linked.add(new Linked("air", "pay", "card", true, AIR_HOME, 950_000_00, "A1B2C3"));
            cs.add(a);
            Client b = client(2, 2, w);
            b.linked.add(new Linked("air", "pay", "card", true, AIR_FOREIGN, 81_000_00, "Z9Y8X7"));
            cs.add(b);
            Client c = client(3, 1, w);
            c.linked.add(new Linked("store", "pay", "card", true, BEFORE, 1_000_00, "1000004"));
            c.linked.add(new Linked("store", "refund", "card", true, ORPHAN, 1_000_00, "1000005"));
            cs.add(c);
            TableSink sink = ctx.streamSink("clients");
            for (Client x : cs) {
                sink.add(x.id, x.bankId, x.lastName, x.firstName, x.middleName, x.sex, x.birthDate, 0L, x.channel,
                        x.role, null, x.joined, x.left);
            }
            ctx.close("clients");
            ctx.put(People.KEY, new People(cs));
        }

        static Client client(long id, int bank, World w) {
            Client c = new Client();
            c.id = id;
            c.bankId = bank;
            c.firstName = "Анна";
            c.lastName = "Тестова";
            c.middleName = bank == 1 ? "Ивановна" : null;
            c.sex = "f";
            c.birthDate = LocalDate.of(1990, 1, 1);
            c.zone = w.bank(bank).zone();
            c.channel = "app";
            c.joined = LocalDate.of(2024, 1, 10);
            c.role = "secondary";
            c.activity = 0.01;
            c.origin = "own";
            return c;
        }
    }

    @BeforeAll
    static void build() throws IOException {
        Dataset d = new Dataset() {
            public String code() {
                return "bnk";
            }

            public String title() {
                return "тест";
            }

            public String version() {
                return BankSchema.VERSION;
            }

            public String generatorVersion() {
                return "test";
            }

            public long defaultSeed() {
                return 7;
            }

            public Period period() {
                return PERIOD;
            }

            public Schema schema() {
                return BankSchema.build();
            }

            public List<Module> modules() {
                return List.of(new WorldModule(), new TestPeople(), new LifeModule(LifeModule.defaultBehaviors()));
            }

            public Release.Docs docs() {
                return new Release.Docs() {
                    public String sourceMd(Schema schema, Map<String, Object> manifest) {
                        return "# тест\n";
                    }

                    public String license() {
                        return "MIT\n";
                    }
                };
            }

            public List<Input> inputs() {
                return List.of();
            }

            public List<Map<String, Object>> readInputs(Config cfg, boolean strict) {
                return List.of();
            }
        };
        // мир (точки, города) читает входы «Мира» — те же, что у набора; без них тест пропускается (в CI — провал)
        Map<String, java.nio.file.Path> world = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, java.nio.file.Path> in : io.hammerhall.data.core.gen.Cli.inputPaths(
                new io.hammerhall.data.bnk.BankDataset()).entrySet()) {
            if (in.getKey().equals("cities") || in.getKey().equals("countries")) world.put(in.getKey(), in.getValue());
        }
        for (java.nio.file.Path p : world.values()) {
            org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.isRegularFile(p), "нет входа " + p);
        }
        Config cfg = new Config(7, Profile.SMALL, PERIOD, out, world, 1, List.of(), BankSchema.VERSION, "test");
        result = Release.run(d, cfg, List.of());
    }

    static List<Map<String, String>> find(String table, String col, String value) throws IOException {
        List<Map<String, String>> l = new ArrayList<>();
        TsvIn.read(out.resolve(table + ".tsv.gz"), r -> {
            if (r.get(col).equals(value)) {
                Map<String, String> m = new java.util.LinkedHashMap<>();
                for (String c : COLS.get(table)) m.put(c, r.get(c));
                l.add(m);
            }
        });
        return l;
    }

    static final Map<String, List<String>> COLS = Map.of(
            "card_operations", List.of("id", "account_id", "merchant_id", "kind", "status", "decline_reason", "amount",
                    "currency", "original_amount", "original_currency", "operated_at", "reference", "parent_id"),
            "transfers", List.of("id", "kind", "rail", "sender_account_id", "recipient_account_id", "merchant_id",
                    "external_name", "amount", "currency", "status", "created_at", "reference"));

    @Test
    void releaseChecksOut() {
        CheckReport r = result.report();
        assertTrue(result.ok(), r.render());
        assertTrue(r.render().contains("linked: оплаты и возвраты"), r.render());
    }

    @Test
    void storeCardPaymentAndPartialRefund() throws IOException {
        var ops = find("card_operations", "reference", "1000001");
        assertEquals(2, ops.size(), ops.toString());
        var pay = ops.get(0);
        assertEquals("purchase", pay.get("kind"));
        assertEquals("approved", pay.get("status"));
        assertEquals("1", pay.get("merchant_id"));
        assertEquals("5000.00", pay.get("amount"));
        assertEquals(Long.toString(STORE_CARD), pay.get("operated_at"));
        var ref = ops.get(1);
        assertEquals("refund", ref.get("kind"));
        assertEquals("2000.00", ref.get("amount"));
        assertEquals(pay.get("id"), ref.get("parent_id"));
        assertEquals(Long.toString(STORE_REFUND_CARD), ref.get("operated_at"));
    }

    @Test
    void failedStorePaymentIsDeclined() throws IOException {
        var ops = find("card_operations", "reference", "1000002");
        assertEquals(1, ops.size());
        assertEquals("declined", ops.get(0).get("status"));
        assertNotNull(ops.get(0).get("decline_reason"));
        assertEquals(Long.toString(STORE_FAIL), ops.get(0).get("operated_at"));
    }

    @Test
    void sbpPaymentIsC2bAndRefundComesFromMerchant() throws IOException {
        var tr = find("transfers", "reference", "1000003");
        assertEquals(2, tr.size(), tr.toString());
        assertEquals("c2b", tr.get(0).get("kind"));
        assertEquals("completed", tr.get(0).get("status"));
        assertEquals("12345.67", tr.get(0).get("amount"));
        assertEquals("1", tr.get(0).get("merchant_id"));
        assertEquals(Long.toString(STORE_SBP), tr.get(0).get("created_at"));
        assertEquals("refund", tr.get(1).get("kind"));
        assertEquals("1", tr.get(1).get("merchant_id"));
        assertEquals(tr.get(0).get("sender_account_id"), tr.get(1).get("recipient_account_id"));
    }

    @Test
    void moviePaymentAndRefund() throws IOException {
        var ops = find("card_operations", "reference", "77");
        assertEquals(2, ops.size(), ops.toString());
        assertEquals("2", ops.get(0).get("merchant_id"));
        assertEquals("449.00", ops.get(0).get("amount"));
        assertEquals("refund", ops.get(1).get("kind"));
    }

    @Test
    void airAtHomeNeedsTopUpAndIsExact() throws IOException {
        var ops = find("card_operations", "reference", "A1B2C3");
        assertEquals(1, ops.size());
        assertEquals("approved", ops.get(0).get("status"));
        assertEquals("950000.00", ops.get(0).get("amount"));
        assertEquals("", ops.get(0).get("original_currency"));
        // пополнение «себе из другого банка» в тот же момент, до платежа
        var top = find("transfers", "created_at", Long.toString(AIR_HOME));
        assertTrue(top.stream().anyMatch(x -> x.get("kind").equals("income") && x.get("external_name").equals("Анна Т.")),
                top.toString());
    }

    @Test
    void airAbroadInAccountCurrency() throws IOException {
        var ops = find("card_operations", "reference", "Z9Y8X7");
        assertEquals(1, ops.size());
        var op = ops.get(0);
        assertEquals("USD", op.get("currency"));
        assertEquals("81000.00", op.get("original_amount"));
        assertEquals("RUB", op.get("original_currency"));
        double usd = Double.parseDouble(op.get("amount"));
        assertTrue(usd > 800 && usd < 1200, op.toString());
    }

    @Test
    void outsideWindowAndOrphanRefundAreSkipped() throws IOException {
        assertTrue(find("card_operations", "reference", "1000004").isEmpty());
        assertTrue(find("card_operations", "reference", "1000005").isEmpty());
        long[] tt = LinkedStats.of(result.context()).totals();
        assertEquals(1, tt[LinkedStats.OUTSIDE]);
        assertEquals(1, tt[LinkedStats.ORPHAN_REFUND]);
        assertEquals(tt[LinkedStats.EXPECTED_OK], tt[LinkedStats.PLACED_OK]);
        assertEquals(1, tt[LinkedStats.EXPECTED_DECLINED]);
        assertEquals(1, tt[LinkedStats.PLACED_DECLINED]);
    }
}
