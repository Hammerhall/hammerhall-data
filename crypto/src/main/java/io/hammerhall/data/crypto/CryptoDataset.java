package io.hammerhall.data.crypto;

import io.hammerhall.data.core.gen.Cli;
import io.hammerhall.data.core.gen.Config;
import io.hammerhall.data.core.gen.Dataset;
import io.hammerhall.data.core.gen.Module;
import io.hammerhall.data.core.gen.Release;
import io.hammerhall.data.core.schema.Schema;
import io.hammerhall.data.core.schema.SchemaDot;
import io.hammerhall.data.core.schema.SchemaExport;
import io.hammerhall.data.core.time.Period;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class CryptoDataset implements Dataset {
    static final String CODE = "crypto";
    static final String VERSION = "crypto-data-v1";
    static final Period PERIOD = new Period(LocalDate.of(2027, 8, 24), LocalDate.of(2027, 8, 30),
            Instant.parse("2027-08-30T23:59:59Z"), ZoneOffset.UTC);
    private static final Input ACCOUNTS = new Input("accounts", "accounts.tsv.gz",
            "1337270f4ca58647f62989858e6bc9fa41d771df681c41cc44ce727dedece270", null);

    private List<BankAccounts.Account> accounts = List.of();

    @Override public String code() { return CODE; }
    @Override public String title() { return "Криптобиржа"; }
    @Override public String version() { return VERSION; }
    @Override public String generatorVersion() { return "crypto-gen 0.1.0"; }
    @Override public long defaultSeed() { return 20270824L; }
    @Override public Period period() { return PERIOD; }
    @Override public Schema schema() { return ExchangeSchema.build(); }
    @Override public List<Module> modules() { return List.of(new ExchangeModule(accounts), new BlockModule()); }
    @Override public List<Input> inputs() { return List.of(ACCOUNTS); }

    @Override
    public List<Map<String, Object>> readInputs(Config config, boolean strict) throws IOException {
        BankAccounts source = BankAccounts.load(config.input(ACCOUNTS.name()));
        if (!ACCOUNTS.sha256Tsv().equals(source.sha256Tsv())) {
            String message = "accounts.tsv.gz: sha256_tsv " + source.sha256Tsv() + ", ожидался " + ACCOUNTS.sha256Tsv();
            if (strict) throw new IOException(message);
            System.err.println("предупреждение: " + message);
        }
        accounts = source.accounts();
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("name", ACCOUNTS.file());
        input.put("release", "bnk-data-v1");
        input.put("sha256_tsv", source.sha256Tsv());
        return List.of(input);
    }

    @Override
    public Release.Docs docs() {
        return new Release.Docs() {
            @Override
            public String sourceMd(Schema schema, Map<String, Object> manifest) {
                return """
                        # Криптобиржа

                        Синтетические торги BTC/RUB и ETH/RUB. Идентификаторы клиентов и счетов взяты
                        из малого профиля `bnk-data-v1`. Пополнения и выводы созданы генератором биржи.
                        Цены записаны в копейках за один лот. Размер лота указан в минимальных единицах актива.

                        Профиль `%s`. Контрольные суммы, число строк и входы — в `manifest.json`.

                        ## Схема

                        """.formatted(manifest.get("profile"))
                        + SchemaDot.sourceMd(schema) + "\n## Поля\n\n" + SchemaExport.fieldsMarkdown(schema);
            }

            @Override
            public String license() {
                try {
                    return Files.readString(Cli.dataDir(CryptoDataset.this).resolve("LICENSE")).replace("\r\n", "\n");
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        };
    }
}
