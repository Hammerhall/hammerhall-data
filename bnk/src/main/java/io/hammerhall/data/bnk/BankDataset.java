package io.hammerhall.data.bnk;

import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Profile;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static io.hammerhall.data.core.gen.Cli.dataDir;

final class BankDataset implements Dataset {
    static final String VERSION = "bnk-data-v1";
    private static final Period PERIOD =
            new Period(LocalDate.of(2025, 9, 1), Period.COMMON_TO, Period.COMMON_NOW, Period.MOSCOW);

    // Контрольные суммы относятся к входам малого профиля.
    private static final List<Input> INPUTS = List.of(
            new Input("world", "cities.tsv.gz",
                    "1536ea827a88fca5692e974d3314bbe296b55a03d6ae692528e22e012e9e792f", null),
            new Input("airports", "airports.tsv.gz",
                    "97cc510bc0c24e7eb14abf0c44b9f0cae875e4bcec66cf8cf46e2d0eca89aa10", null),
            new Input("bookings", "bookings.tsv.gz",
                    "a5c7bec5f8c270ecc04ed55ebe644f5b2b7bf388e1a4b62fc798313043697585", null),
            new Input("tickets", "tickets.tsv.gz",
                    "f84d19d77f6423c60a9e59c8b59cb9f2314cba98d9ed053a8cce613528623470", null),
            new Input("store_cities", "cities.tsv.gz",
                    "d8bbfdf8b08a6df360922c55698e2789835b71f2d1da81c967c9ccd3a8931cee", null),
            new Input("store_customers", "customers.tsv.gz",
                    "9c76de516af5d9ef8494ddfd0f1bec1a51cc6f6ac56997ca248a8872f948a546", null),
            new Input("store_orders", "orders.tsv.gz",
                    "207bce6befd9d460ed36154fb88ec0ad0ed9d48f0ebbf5c3b18a7d8399ede63d", null),
            new Input("store_payments", "payments.tsv.gz",
                    "4df4d442bdeadc5836b47245def69f7186aff80dbcb95ae40b00347af1a058f1", null),
            new Input("store_codes", "activation_codes.tsv.gz",
                    "1dae4d9a753477152dca526fe6334db33459ce64090e94e1406b040695e983d3", null),
            new Input("movie_users", "users.tsv.gz",
                    "a00976e90efabddda8886d293f8e6e63e1c941b432a620041283fbfc7f2c30bb", null),
            new Input("movie_payments", "payments.tsv.gz",
                    "218b026ece6880b61b9d5ea25b911850ff5f4e9de98be809c87b053909cd8e33", null),
            new Input("movie_activations", "activations.tsv.gz",
                    "17d71e12067007b6d3b92d3e20deaaeceb42d3a891e0fc82fde36bd10667c764", null));

    @Override public String code() { return "bnk"; }
    @Override public String title() { return "Банк «Драупнир» и связанный мир"; }
    @Override public String version() { return VERSION; }
    @Override public String generatorVersion() { return "bnk-gen 0.7.0"; }
    @Override public long defaultSeed() { return 20261129L; }
    @Override public Period period() { return PERIOD; }
    @Override public Schema schema() { return BankSchema.build(); }
    @Override public List<Module> modules() { return List.of(new BankCore(), new CreditCards(), new ConsumerLoans(), new BankSavings(), new CnyAccounts(), new BankAccess(), new BankAntifraud(), new BankCashback()); }
    @Override public List<Input> inputs() { return INPUTS; }

    @Override
    public List<Map<String, Object>> readInputs(Config cfg, boolean strict) throws IOException {
        if (cfg.profile() != Profile.SMALL) throw new IllegalArgumentException("Для bnk доступен только профиль small");
        List<Map<String, Object>> info = new ArrayList<>();
        for (Input input : INPUTS) {
            Path path = cfg.input(input.name());
            String actual = digest(path);
            if (!actual.equals(input.sha256Tsv())) {
                String message = input.name() + ": не совпала контрольная сумма малого профиля (" + actual + ")";
                if (strict) throw new IOException(message);
                System.out.println("ВНИМАНИЕ: " + message);
            }
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("name", input.name());
            metadata.put("file", input.file());
            metadata.put("release", release(input.name()));
            metadata.put("sha256_tsv", actual);
            info.add(metadata);
        }
        return info;
    }

    private static String release(String name) {
        if (name.startsWith("store_")) return "sto-data-v1";
        if (name.startsWith("movie_")) return "mov-data-v1";
        if (name.equals("world")) return "wld-data-v1";
        return "air-data-v1";
    }

    private static String digest(Path path) throws IOException {
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            try (var raw = Files.newInputStream(path);
                 var data = new DigestInputStream(new GZIPInputStream(raw, 1 << 16), hash)) {
                data.transferTo(java.io.OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public Map<String, Object> format() {
        Map<String, Object> result = Dataset.super.format();
        result.put("money", "integer minor units, scale in banks; original air amount in RUB kopecks");
        return result;
    }

    @Override
    public Map<String, Object> manifestFields(io.hammerhall.data.core.gen.GenContext ctx) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("coverage", ctx.get(BankCore.COVERAGE));
        if (ctx.has(CreditCards.COVERAGE)) metadata.put("credit_coverage", ctx.get(CreditCards.COVERAGE));
        if (ctx.has(ConsumerLoans.COVERAGE)) metadata.put("loan_coverage", ctx.get(ConsumerLoans.COVERAGE));
        if (ctx.has(BankSavings.COVERAGE)) metadata.put("savings_coverage", ctx.get(BankSavings.COVERAGE));
        if (ctx.has(CnyAccounts.COVERAGE)) metadata.put("cny_coverage", ctx.get(CnyAccounts.COVERAGE));
        if (ctx.has(BankAntifraud.COVERAGE)) metadata.put("antifraud_coverage", ctx.get(BankAntifraud.COVERAGE));
        if (ctx.has(BankCashback.COVERAGE)) metadata.put("cashback_coverage", ctx.get(BankCashback.COVERAGE));
        return metadata;
    }

    @Override
    public Release.Docs docs() {
        return new Release.Docs() {
            @Override
            public String sourceMd(Schema schema, Map<String, Object> manifest) {
                try {
                    return Files.readString(dataDir(BankDataset.this).resolve("SOURCE.md"))
                            + "\n" + SchemaExport.fieldsMarkdown(schema);
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }

            @Override
            public String license() {
                try {
                    return Files.readString(dataDir(BankDataset.this).resolve("LICENSE"));
                } catch (IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            }
        };
    }
}
