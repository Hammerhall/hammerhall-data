package io.hammerhall.data.bnk.product;

import io.hammerhall.data.bnk.BankDataset;
import io.hammerhall.data.bnk.BankSchema;
import io.hammerhall.data.bnk.io.TsvIn;
import io.hammerhall.data.bnk.life.LifeModule;
import io.hammerhall.data.bnk.model.Client;
import io.hammerhall.data.bnk.people.People;
import io.hammerhall.data.bnk.world.WorldModule;
import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.GenContext;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.io.TableSink;
import io.hammerhall.data.core.random.RandomStreams;
import io.hammerhall.data.core.random.Rng;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.time.Period;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Кредит, выданный в первый день окна клиенту восточнее UTC+10 (перевыпуск волны календаря: full падал на строке
 * {@code loans} с id 0). Камчатка — UTC+12: выдача, вытянутая на 11:58 01.10.2025 местного, — это 23:58 UTC 30.09, до
 * начала окна; движок такие события не исполняет, и пропадали и выдача, и id кредита. Клиент и зерно подобраны так,
 * что вытягивается именно такой кредит (предусловие проверяется тем же потоком случайности).
 */
class ConsumerLoansTest {
    static final Period PERIOD = Period.common(Period.MOSCOW);
    static final long SEED = 7;
    /** Клиент, которому при зерне {@link #SEED} выпадает кредит в первый день окна с выдачей в 11:58 местного. */
    static final long ID = 55_240;
    static final ZoneId KAMCHATKA = ZoneId.of("Asia/Kamchatka");

    @TempDir
    static Path out;
    static Release.Result result;

    static final class OnePerson implements Module {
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
            Client c = new Client();
            c.id = ID;
            c.bankId = 1;
            c.firstName = "Анна";
            c.lastName = "Тестова";
            c.middleName = "Ивановна";
            c.sex = "f";
            c.birthDate = LocalDate.of(1990, 1, 1);
            c.zone = KAMCHATKA.getId();
            c.channel = "app";
            c.joined = LocalDate.of(2024, 1, 10);
            c.role = "secondary";
            c.activity = 0.01;
            c.origin = "own";
            TableSink sink = ctx.streamSink("clients");
            sink.add(c.id, c.bankId, c.lastName, c.firstName, c.middleName, c.sex, c.birthDate, 0L, c.channel, c.role,
                    null, c.joined, c.left);
            ctx.close("clients");
            ctx.put(People.KEY, new People(List.of(c)));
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
                return SEED;
            }

            public Period period() {
                return PERIOD;
            }

            public Schema schema() {
                return BankSchema.build();
            }

            public List<Module> modules() {
                return List.of(new WorldModule(), new OnePerson(), new LifeModule(LifeModule.defaultBehaviors()));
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
        // мир читает входы «Мира» — те же, что у набора; без них тест пропускается (в CI — провал)
        Map<String, Path> world = new LinkedHashMap<>();
        for (Map.Entry<String, Path> in : Cli.inputPaths(new BankDataset()).entrySet()) {
            if (in.getKey().equals("cities") || in.getKey().equals("countries") || in.getKey().equals("sport_clubs")) {
                world.put(in.getKey(), in.getValue());
            }
        }
        for (Path p : world.values()) Assumptions.assumeTrue(Files.isRegularFile(p), "нет входа " + p);
        Config cfg = new Config(SEED, Profile.SMALL, PERIOD, out, world, 1, List.of(), BankSchema.VERSION, "test");
        result = Release.run(d, cfg, List.of());
    }

    /** Момент выдачи, как его вытягивает {@code ConsumerLoans.plan}: 10–17 ч местного дня выдачи. */
    static long drawnIssue(LocalDate issued) {
        Rng r = new RandomStreams(SEED).stream("bnk.credit.loan.issue").at(ID);
        LocalTime t = LocalTime.of(10 + r.nextInt(8), r.nextInt(60), r.nextInt(60));
        return LocalDateTime.of(issued, t).atZone(KAMCHATKA).toEpochSecond();
    }

    static List<Map<String, String>> rows(String table, String... cols) throws IOException {
        List<Map<String, String>> l = new ArrayList<>();
        TsvIn.read(out.resolve(table + ".tsv.gz"), r -> {
            Map<String, String> m = new LinkedHashMap<>();
            for (String c : cols) m.put(c, r.get(c));
            l.add(m);
        });
        return l;
    }

    @Test
    void releaseChecksOut() {
        String r = result.report().render();
        assertTrue(result.ok(), r);
        assertTrue(r.contains("кредиты: выдача исполнена у каждого кредита"), r);
        assertTrue(r.contains("life: id и ссылки на id в таблицах поведений заданы"), r);
    }

    @Test
    void firstDayLoanIsIssuedInsideWindow() throws IOException {
        var loans = rows("loans", "id", "account_id", "client_id", "issued_on", "principal");
        assertEquals(1, loans.size(), loans.toString());
        var loan = loans.getFirst();
        assertEquals(Long.toString(ID), loan.get("client_id"));
        LocalDate issued = LocalDate.parse(loan.get("issued_on"));
        long start = PERIOD.startEpoch();
        long drawn = drawnIssue(issued);
        // предусловие: тот самый случай — первый день окна, выдача по местному времени ещё до его начала
        assertEquals(PERIOD.from(), issued, "клиент больше не вытягивает кредит в первый день окна — подобрать заново");
        assertTrue(drawn < start, "выдача вытянута не до начала окна — подобрать клиента заново");

        assertEquals("1", loan.get("id"), "id кредита взят выдачей");
        var disbursed = rows("transfers", "id", "kind", "status", "sender_account_id", "amount", "completed_at",
                "reference").stream().filter(t -> t.get("kind").equals("loan_disbursement")).toList();
        assertEquals(1, disbursed.size(), disbursed.toString());
        var t = disbursed.getFirst();
        assertEquals("completed", t.get("status"));
        assertEquals(loan.get("account_id"), t.get("sender_account_id"));
        assertEquals("LN-" + loan.get("account_id"), t.get("reference"));
        assertEquals(loan.get("principal"), t.get("amount"));
        long at = Long.parseLong(t.get("completed_at"));
        // сдвиг — на целые часы до начала окна; местный день — тот же, день выдачи
        assertTrue(at >= start, "выдача до начала окна: " + at);
        assertEquals(0, (at - drawn) % 3_600, "сдвиг не на целые часы");
        assertTrue(at - drawn < 3_600 + (start - drawn), "сдвиг больше нужного");
        assertEquals(issued, Period.localDate(at, KAMCHATKA));

        var schedule = rows("loan_payments", "loan_id", "n", "paid_at", "transfer_id");
        assertFalse(schedule.isEmpty());
        for (var s : schedule) assertEquals("1", s.get("loan_id"), s.toString());
    }
}
